import Capacitor
import Foundation
import UIKit
import WebKit

/// Prints HTML and web pages through the system print sheet without leaving the app.
///
/// The content loads into an offscreen WKWebView. Once it has loaded, the shared prepare step
/// (pipeline/prepare.js) runs in the page, the view is made as tall as the page, and its print
/// formatter goes to the print sheet. A URL that serves a PDF is downloaded and printed as it is.
/// The call settles when the sheet closes.
@objc(HtmlPrintPlugin)
public class HtmlPrintPlugin: CAPPlugin, CAPBridgedPlugin, WKNavigationDelegate {
    public let identifier = "HtmlPrintPlugin"
    public let jsName = "HtmlPrint"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "printHtml", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "printUrl", returnType: CAPPluginReturnPromise)
    ]

    /// A4 at 96 dpi, the size the content is laid out at; the Android engine uses the same.
    private static let layoutSize = CGSize(width: 794, height: 1123)
    /// The tallest the view grows to fit a long page.
    private static let maxLayoutHeight: CGFloat = 30_000
    private static let networkTimeout: TimeInterval = 20
    /// One more moment for WebKit to lay out and draw what the prepare step changed.
    private static let layoutSettle: TimeInterval = 0.3
    private static let pollInterval: TimeInterval = 0.15
    private static let a4 = CGSize(width: 595.28, height: 841.89)
    private static let letter = CGSize(width: 612, height: 792)

    /// Not `webView`: CAPPlugin already has that, the app's own web view.
    private var printWebView: WKWebView?
    private var pendingCall: CAPPluginCall?
    private var settings: PrintSettings?
    /// printUrl's address and headers; a PDF download gets the headers only from this origin.
    private var requestUrl: URL?
    private var requestHeaders: [String: String] = [:]
    private var overlay: PrintOverlay?
    /// True from the call until the print sheet is asked for; the timeout applies only then.
    private var loading = false
    private var prepared = false
    /// The print sheet's delegate for the current print; the controller holds its delegate weakly.
    private var sheetObserver: SheetObserver?

    @objc func printHtml(_ call: CAPPluginCall) {
        let options = call.options as? [String: Any] ?? [:]
        let html: String
        let baseUrl: URL?
        let parsed: PrintSettings
        do {
            html = try PrintSettings.html(options)
            baseUrl = try PrintSettings.baseUrl(options)
            parsed = try PrintSettings.parse(options)
        } catch {
            reject(call, .invalidArgument, (error as? InvalidOptionError)?.message ?? "\(error)")
            return
        }
        start(call, parsed, url: nil, headers: [:]) { webView in
            webView.loadHTMLString(html, baseURL: baseUrl)
        }
    }

    @objc func printUrl(_ call: CAPPluginCall) {
        let options = call.options as? [String: Any] ?? [:]
        let url: URL
        let headers: [String: String]
        let parsed: PrintSettings
        do {
            url = try PrintSettings.url(options)
            headers = try PrintSettings.headers(options)
            parsed = try PrintSettings.parse(options)
        } catch {
            reject(call, .invalidArgument, (error as? InvalidOptionError)?.message ?? "\(error)")
            return
        }
        start(call, parsed, url: url, headers: headers) { webView in
            webView.load(Self.request(url, headers: headers))
        }
    }

    /// Loads into a new offscreen web view; the print sheet opens once it is prepared, and the call
    /// settles when the sheet closes.
    private func start(_ call: CAPPluginCall, _ parsed: PrintSettings, url: URL?, headers: [String: String],
                       load: @escaping (WKWebView) -> Void) {
        DispatchQueue.main.async {
            if self.pendingCall != nil {
                self.reject(call, .busy, "Another print is in progress")
                return
            }
            guard let host = self.bridge?.viewController?.view else {
                self.reject(call, .unavailable, "There is no app view to print from")
                return
            }

            // Pages that call window.print() themselves would otherwise open their own print UI;
            // this plugin opens the sheet. (Android's WebView ignores window.print() already.)
            let configuration = WKWebViewConfiguration()
            configuration.userContentController.addUserScript(
                WKUserScript(source: "window.print = function () {};", injectionTime: .atDocumentStart, forMainFrameOnly: false))

            // In the view hierarchy, so WebKit lays it out, but off screen and closed to touch and VoiceOver.
            let webView = WKWebView(frame: CGRect(origin: CGPoint(x: -10_000, y: 0), size: Self.layoutSize),
                                    configuration: configuration)
            webView.isUserInteractionEnabled = false
            webView.accessibilityElementsHidden = true
            webView.navigationDelegate = self
            host.addSubview(webView)

            self.printWebView = webView
            self.pendingCall = call
            self.settings = parsed
            self.requestUrl = url
            self.requestHeaders = headers
            self.loading = true
            self.prepared = false
            if parsed.showLoader {
                self.overlay = PrintOverlay.show(in: host, settings: parsed)
            }
            load(webView)

            // The overlay blocks the whole app, so it must never outlive content that does not load.
            DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(parsed.timeoutMs)) { [weak self] in
                guard let self = self, self.pendingCall === call, self.loading else {
                    return
                }
                self.fail(.timeout, "The content was not ready to print within \(parsed.timeoutMs) ms")
            }
        }
    }

    // MARK: - Navigation

    public func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        // The page may move to another web page; nothing else, such as an app link, opens from here.
        guard webView === printWebView, navigationAction.targetFrame?.isMainFrame == true,
              let scheme = navigationAction.request.url?.scheme?.lowercased() else {
            decisionHandler(.allow)
            return
        }
        decisionHandler(["http", "https", "about", "data"].contains(scheme) ? .allow : .cancel)
    }

    public func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                        decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        guard webView === printWebView, navigationResponse.isForMainFrame, let parsed = settings else {
            decisionHandler(.allow)
            return
        }
        let response = navigationResponse.response
        let status = (response as? HTTPURLResponse)?.statusCode ?? 200

        // Each branch below cancels the navigation on purpose; the delegate goes first, so no
        // didFail callback reports it as a load failure.
        func cancel(_ then: @escaping () -> Void) {
            webView.navigationDelegate = nil
            decisionHandler(.cancel)
            DispatchQueue.main.async(execute: then)
        }

        if status >= 400 {
            cancel { self.fail(.httpError, "The page answered HTTP \(status)") }
        } else if response.mimeType == "application/pdf", let url = response.url {
            cancel {
                self.discardWebView()
                self.downloadPdf(from: url)
            }
        } else if status == 204 {
            if parsed.rejectEmptyPage {
                // Android reaches the same result through the prepare step's empty-page check.
                cancel { self.fail(.emptyPage, "The page has nothing to print") }
            } else {
                // WebKit would stop on the empty response; print a blank page instead, as Android does.
                // The cancelled navigation's failure (WebKit error 102) is ignored in loadFailed.
                decisionHandler(.cancel)
                DispatchQueue.main.async { webView.loadHTMLString("", baseURL: nil) }
            }
        } else if !navigationResponse.canShowMIMEType {
            cancel { self.fail(.unsupportedContent, "The URL served a file that is neither a web page nor a PDF") }
        } else {
            decisionHandler(.allow)
        }
    }

    public func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard webView === printWebView, loading, !prepared, let parsed = settings else {
            return
        }
        prepared = true
        prepare(webView, parsed)
    }

    public func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        loadFailed(webView, error)
    }

    public func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        loadFailed(webView, error)
    }

    public func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        guard webView === printWebView else {
            return
        }
        fail(.loadFailed, "The page's web content process stopped")
    }

    private func loadFailed(_ webView: WKWebView, _ error: Error) {
        guard webView === printWebView, loading else {
            return
        }
        // A navigation replaced by another (a redirect by script, a meta refresh) is cancelled, not
        // failed, and so is one this plugin cancels to load a blank page. The timeout still covers a
        // page that never finishes.
        let nsError = error as NSError
        let replaced = nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled
        let interruptedByPolicy = nsError.domain == "WebKitErrorDomain" && nsError.code == 102
        if replaced || interruptedByPolicy {
            return
        }
        fail(.loadFailed, "The page could not be loaded: \(error.localizedDescription)")
    }

    // MARK: - Prepare and print

    /// Runs the shared prepare step in the page, the same way Android does: its state lives under a
    /// random key, the app's script is defined in its own evaluation (so a script that does not parse
    /// leaves it undefined and the step reports PREPARE_FAILED), and the result is read back.
    ///
    /// Only the Objective-C evaluateJavaScript is used, never the Swift-only callAsyncJavaScript:
    /// that one lives in WebKit's Swift overlay (libswiftWebKit), which the iOS 18.4/18.5
    /// simulators fail to load (WebKit bug 293831), taking down any app that links it.
    private func prepare(_ webView: WKWebView, _ parsed: PrintSettings) {
        let key = "__htmlPrint" + UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let state = "window[\"\(key)\"]"
        let options: [String: Any] = [
            "upgradeInsecureImages": parsed.upgradeInsecureImages,
            "imageTimeout": parsed.imageTimeoutMs,
            "rejectEmptyPage": parsed.rejectEmptyPage
        ]
        let optionsJson = (try? JSONSerialization.data(withJSONObject: options))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        let hasScript = parsed.prepareScript != nil

        webView.evaluateJavaScript("\(state) = { done: false };", completionHandler: nil)
        if let script = parsed.prepareScript {
            webView.evaluateJavaScript("\(state).script = async function () {\n\(script)\n};", completionHandler: nil)
        }
        let run = """
            (function () {
              var state = \(state);
              (\(PreparePipeline.source))(\(optionsJson), state.script, \(hasScript)).then(
                function (result) { state.result = result; state.done = true; },
                function (error) { state.result = { error: 'PREPARE_FAILED', message: String(error) }; state.done = true; });
            })();
            """
        webView.evaluateJavaScript(run, completionHandler: nil)
        poll(webView, state)
    }

    /// evaluateJavaScript cannot wait for a promise, so the prepare step's result is read back until
    /// it is there. A page that never finishes is ended by the timeout.
    private func poll(_ webView: WKWebView, _ state: String) {
        guard webView === printWebView, loading else {
            return
        }
        let read = "(function () { var s = \(state); return s && s.done ? s.result : null; })();"
        webView.evaluateJavaScript(read) { [weak self] value, _ in
            guard let self = self, webView === self.printWebView, self.loading else {
                return
            }
            guard let report = value as? [String: Any] else {
                DispatchQueue.main.asyncAfter(deadline: .now() + Self.pollInterval) { self.poll(webView, state) }
                return
            }
            self.onPrepared(webView, report)
        }
    }

    private func onPrepared(_ webView: WKWebView, _ report: [String: Any]) {
        if let error = report["error"] as? String {
            let code: ErrorCode = error == ErrorCode.emptyPage.rawValue ? .emptyPage : .prepareFailed
            fail(code, report["message"] as? String ?? "The page could not be prepared for print")
            return
        }
        // On a device, content far below the view's height printed blank or cut off, so the view is
        // made as tall as the page before the sheet draws it.
        if let height = (report["height"] as? NSNumber).map({ CGFloat($0.doubleValue) }), height > webView.frame.height {
            webView.frame.size.height = min(height, Self.maxLayoutHeight)
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.layoutSettle) {
            guard webView === self.printWebView, self.loading else {
                return
            }
            self.present { $0.printFormatter = webView.viewPrintFormatter() }
        }
    }

    /// Downloads a PDF the URL served and prints it as it is. Sends the call's headers, but only to the
    /// origin of `url`: after a redirect to another origin (a signed storage link, say) they stay behind.
    private func downloadPdf(from url: URL) {
        guard let call = pendingCall else {
            return
        }
        let headers = PrintSettings.sameOrigin(requestUrl, url) ? requestHeaders : [:]
        URLSession.shared.dataTask(with: Self.request(url, headers: headers)) { data, response, error in
            DispatchQueue.main.async {
                // The timeout may have ended this print, and another may have started since.
                guard self.pendingCall === call, self.loading else {
                    return
                }
                if let status = (response as? HTTPURLResponse)?.statusCode, !(200..<300).contains(status) {
                    self.fail(.pdfFailed, "The PDF could not be downloaded: HTTP \(status)")
                    return
                }
                guard error == nil, let data = data else {
                    self.fail(.pdfFailed, "The PDF could not be downloaded")
                    return
                }
                guard data.starts(with: [0x25, 0x50, 0x44, 0x46]), UIPrintInteractionController.canPrint(data) else {
                    self.fail(.pdfFailed, "The download is not a PDF")
                    return
                }
                self.present { $0.printingItem = data }
            }
        }.resume()
    }

    /// Opens the print sheet with what `configure` gives it to print.
    private func present(_ configure: (UIPrintInteractionController) -> Void) {
        guard let parsed = settings, let host = bridge?.viewController?.view else {
            fail(.unavailable, "There is no app view to print from")
            return
        }
        // The overlay stays until the sheet is fully up (SheetObserver) or the print ends.
        loading = false

        let printInfo = UIPrintInfo(dictionary: nil)
        printInfo.outputType = .general
        printInfo.jobName = parsed.jobName ?? Self.appName

        let controller = UIPrintInteractionController.shared
        controller.printInfo = printInfo
        // The controller is shared with other print code, so the delegate is this print's own and
        // end() takes it off again.
        let presented: () -> Void = { [weak self] in self?.hideOverlay() }
        let observer: SheetObserver
        switch parsed.paper {
        case .a4?:
            observer = PaperSheetObserver(pageSize: Self.a4, presented: presented)
        case .letter?:
            observer = PaperSheetObserver(pageSize: Self.letter, presented: presented)
        case nil:
            observer = SheetObserver(presented: presented)
        }
        sheetObserver = observer
        controller.delegate = observer
        // The shared controller keeps the last print's content; only what configure sets may remain.
        controller.printingItem = nil
        controller.printingItems = nil
        controller.printFormatter = nil
        controller.printPageRenderer = nil
        configure(controller)

        let completion: UIPrintInteractionController.CompletionHandler = { [weak self] _, completed, error in
            if let error = error {
                self?.fail(.dialogFailed, "The print failed: \(error.localizedDescription)")
            } else {
                self?.finish(completed: completed)
            }
        }
        let shown: Bool
        if UIDevice.current.userInterfaceIdiom == .pad {
            // On iPad the sheet is a popover; anchor it at the middle of the app.
            let anchor = CGRect(x: host.bounds.midX, y: host.bounds.midY, width: 1, height: 1)
            shown = controller.present(from: anchor, in: host, animated: true, completionHandler: completion)
        } else {
            shown = controller.present(animated: true, completionHandler: completion)
        }
        if !shown {
            fail(.dialogFailed, "The print dialog did not open")
        }
    }

    // MARK: - Ending a print

    private func finish(completed: Bool) {
        if let call = end() {
            call.resolve(["completed": completed])
        }
    }

    private func fail(_ code: ErrorCode, _ message: String) {
        if let call = end() {
            reject(call, code, message)
        }
    }

    /// Takes down everything the current print put on screen, and returns its call once.
    private func end() -> CAPPluginCall? {
        guard let call = pendingCall else {
            return nil
        }
        pendingCall = nil
        settings = nil
        requestUrl = nil
        requestHeaders = [:]
        loading = false
        prepared = false
        hideOverlay()
        discardWebView()
        let controller = UIPrintInteractionController.shared
        if let observer = sheetObserver, controller.delegate === observer {
            controller.delegate = nil
            // Let go of this print's content (its web view or PDF) instead of keeping it alive in the
            // shared controller until the next print.
            controller.printFormatter = nil
            controller.printingItem = nil
            controller.printingItems = nil
        }
        sheetObserver = nil
        return call
    }

    private func reject(_ call: CAPPluginCall, _ code: ErrorCode, _ message: String) {
        call.reject(message, code.rawValue)
    }

    private func hideOverlay() {
        overlay?.hide()
        overlay = nil
    }

    private func discardWebView() {
        printWebView?.navigationDelegate = nil
        printWebView?.stopLoading()
        printWebView?.removeFromSuperview()
        printWebView = nil
    }

    // MARK: - Helpers

    private static func request(_ url: URL, headers: [String: String]) -> URLRequest {
        // Print the content as it is now, never a cached copy.
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: networkTimeout)
        for (name, value) in headers {
            request.setValue(value, forHTTPHeaderField: name)
        }
        return request
    }

    private static var appName: String {
        let info = Bundle.main.infoDictionary ?? [:]
        let name = (info["CFBundleDisplayName"] as? String) ?? (info["CFBundleName"] as? String) ?? ""
        return name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Document" : name
    }
}
