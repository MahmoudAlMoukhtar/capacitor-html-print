package io.github.mahmoudalmoukhtar.htmlprint;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintJob;
import android.print.PrintJobInfo;
import android.print.PrintManager;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Prints HTML and web pages through Android's print dialog without leaving the app.
 *
 * The content loads into an offscreen WebView kept in the view hierarchy (so Chromium runs its
 * timers and image loads as for a visible page). Once it has loaded, the shared prepare step
 * (pipeline/prepare.js) runs in the page, then the WebView's print adapter goes to the print
 * dialog. A URL that serves a PDF is downloaded and printed as it is. The call settles when the
 * dialog closes.
 */
@CapacitorPlugin(name = "HtmlPrint")
public class HtmlPrintPlugin extends Plugin {

    /** Longest wait for the print dialog to start once it was asked for. */
    private static final long DIALOG_TIMEOUT_MS = 15_000;
    /** How long the app may be back in front, the dialog gone, before a print the system never closed is settled. */
    private static final long RESUMED_SETTLE_MS = 3_000;
    private static final long POLL_MS = 150;
    /** One more moment for Chromium to lay out what the prepare step changed. */
    private static final long LAYOUT_SETTLE_MS = 300;
    /** A4 at 96 dpi, the size the content is laid out at; the iOS engine uses the same. */
    private static final int PAGE_WIDTH_DP = 794;
    private static final int PAGE_HEIGHT_DP = 1123;

    private enum Phase {
        IDLE,
        /** From the call until the print dialog is asked for. Back, leaving the app and the timeout apply only here. */
        LOADING,
        /** The print dialog is open or opening; it decides when the print ends. */
        DIALOG
    }

    private interface Loader {
        void load(WebView webView);
    }

    /** Timeouts, polling and other per-print work; end() cancels all of it at once. */
    private final Handler timers = new Handler(Looper.getMainLooper());
    /** Clean-up that has to outlive end(), such as destroying a WebView outside its own callbacks. */
    private final Handler cleanup = new Handler(Looper.getMainLooper());

    private Phase phase = Phase.IDLE;
    /** Bumped on every start and end, so a callback left over from an earlier print does nothing. */
    private int generation;
    private boolean dialogStarted;

    @Nullable
    private PluginCall pendingCall;

    @Nullable
    private PrintSettings settings;

    /** printUrl's address and headers; a PDF download gets the headers only from this origin. */
    @Nullable
    private String requestUrl;

    private Map<String, String> requestHeaders = Collections.emptyMap();

    @Nullable
    private WebView printWebView;

    @Nullable
    private PrintOverlay overlay;

    @Nullable
    private OnBackPressedCallback backCallback;

    @Nullable
    private PrintJob printJob;

    @PluginMethod
    public void printHtml(PluginCall call) {
        OptionSource options = new JsonOptionSource(call.getData());
        String html;
        String baseUrl;
        PrintSettings parsed;
        try {
            html = PrintSettings.html(options);
            baseUrl = PrintSettings.baseUrl(options);
            parsed = PrintSettings.parse(options);
        } catch (PrintSettings.InvalidOptionException e) {
            reject(call, ErrorCode.INVALID_ARGUMENT, e.getMessage());
            return;
        }
        start(call, parsed, null, Collections.emptyMap(), (webView) ->
            webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
        );
    }

    @PluginMethod
    public void printUrl(PluginCall call) {
        OptionSource options = new JsonOptionSource(call.getData());
        String url;
        Map<String, String> headers;
        PrintSettings parsed;
        try {
            url = PrintSettings.url(options);
            headers = PrintSettings.headers(options);
            parsed = PrintSettings.parse(options);
        } catch (PrintSettings.InvalidOptionException e) {
            reject(call, ErrorCode.INVALID_ARGUMENT, e.getMessage());
            return;
        }
        start(call, parsed, url, headers, (webView) -> webView.loadUrl(url, headers));
    }

    /** Loads into a new offscreen WebView; the print dialog opens once it is prepared, and the call settles when it closes. */
    private void start(PluginCall call, PrintSettings parsed, @Nullable String url, Map<String, String> headers, Loader loader) {
        getBridge().executeOnMainThread(() -> {
            if (pendingCall != null) {
                reject(call, ErrorCode.BUSY, "Another print is in progress");
                return;
            }
            AppCompatActivity activity = getActivity();
            ViewGroup host = activity == null ? null : activity.findViewById(android.R.id.content);
            if (host == null || activity.isFinishing()) {
                reject(call, ErrorCode.UNAVAILABLE, "There is no app view to print from");
                return;
            }

            int current = ++generation;
            pendingCall = call;
            settings = parsed;
            requestUrl = url;
            requestHeaders = headers;
            phase = Phase.LOADING;
            dialogStarted = false;

            WebView webView = createWebView(activity, current);
            host.addView(webView, new FrameLayout.LayoutParams(dp(activity, PAGE_WIDTH_DP), dp(activity, PAGE_HEIGHT_DP)));
            printWebView = webView;
            if (parsed.showLoader) {
                overlay = PrintOverlay.show(activity, host, parsed);
            }
            listenForBack(activity, current);

            // The overlay blocks the whole app, so it must never outlive content that does not load.
            timers.postDelayed(() -> {
                if (current == generation && phase == Phase.LOADING) {
                    fail(ErrorCode.TIMEOUT, "The content was not ready to print within " + parsed.timeoutMs + " ms");
                }
            }, parsed.timeoutMs);
            loader.load(webView);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private WebView createWebView(AppCompatActivity activity, int current) {
        WebView webView = new WebView(activity);
        WebSettings webSettings = webView.getSettings();
        // Pages may build their printable content with script, and the prepare step runs in the page.
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        // Print the content as it is now, never a cached copy.
        webSettings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // The print goes on paper: never darken it for a dark system theme.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            webSettings.setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            webSettings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }
        // In the view hierarchy, so Chromium treats the page as visible, but far off screen and
        // closed to touch and accessibility services.
        webView.setTranslationX(-100_000f);
        webView.setFocusable(false);
        webView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        webView.setWebViewClient(new PrintClient(current));
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> onDownload(current, url, mimeType));
        return webView;
    }

    private final class PrintClient extends WebViewClient {

        private final int current;
        private boolean prepared;

        PrintClient(int current) {
            this.current = current;
        }

        private boolean isCurrent(WebView view) {
            return current == generation && phase == Phase.LOADING && view == printWebView;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            // The page may move to another web page; nothing else, such as an app link, opens from here.
            if (!request.isForMainFrame()) {
                return false;
            }
            String scheme = request.getUrl().getScheme();
            return !("https".equals(scheme) || "http".equals(scheme) || "about".equals(scheme) || "data".equals(scheme));
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (!isCurrent(view) || prepared) {
                return;
            }
            prepared = true;
            prepare(view, current);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame() && isCurrent(view)) {
                fail(ErrorCode.LOAD_FAILED, "The page could not be loaded: " + error.getDescription());
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
            if (request.isForMainFrame() && isCurrent(view)) {
                fail(ErrorCode.HTTP_ERROR, "The page answered HTTP " + response.getStatusCode());
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // Returning true keeps the app alive when this page's renderer dies, on the condition that
            // this WebView is never used again: it is taken out of the print and destroyed.
            if (view == printWebView) {
                if (current == generation) {
                    fail(ErrorCode.LOAD_FAILED, "The page's web content process stopped");
                } else {
                    discardWebView();
                }
            }
            return true;
        }
    }

    /**
     * Runs the shared prepare step in the page. Its state lives under a random key. The app's script
     * is defined in its own evaluation, so a script that does not parse leaves it undefined and the
     * step reports PREPARE_FAILED instead of never finishing.
     */
    private void prepare(WebView webView, int current) {
        PrintSettings parsed = settings;
        if (parsed == null) {
            return;
        }
        String state = "window[" + JSONObject.quote("__htmlPrint" + UUID.randomUUID().toString().replace("-", "")) + "]";
        boolean hasScript = parsed.prepareScript != null;
        String options;
        try {
            options = new JSONObject()
                .put("upgradeInsecureImages", parsed.upgradeInsecureImages)
                .put("imageTimeout", parsed.imageTimeoutMs)
                .put("rejectEmptyPage", parsed.rejectEmptyPage)
                .toString();
        } catch (JSONException e) {
            fail(ErrorCode.PREPARE_FAILED, "The prepare step could not start");
            return;
        }

        webView.evaluateJavascript(state + " = { done: false };", null);
        if (hasScript) {
            webView.evaluateJavascript(state + ".script = async function () {\n" + parsed.prepareScript + "\n};", null);
        }
        String run =
            "(function () {\n" +
            "  var state = " +
            state +
            ";\n" +
            "  (" +
            PreparePipeline.SOURCE +
            ")(" +
            options +
            ", state.script, " +
            hasScript +
            ").then(\n" +
            "    function (result) { state.result = result; state.done = true; },\n" +
            "    function (error) { state.result = { error: 'PREPARE_FAILED', message: String(error) }; state.done = true; });\n" +
            "})();";
        webView.evaluateJavascript(run, null);
        poll(webView, current, state);
    }

    /** evaluateJavascript cannot wait for a promise, so the prepare step's result is read back until it is there. */
    private void poll(WebView webView, int current, String state) {
        if (current != generation || phase != Phase.LOADING || webView != printWebView) {
            return;
        }
        webView.evaluateJavascript("(function () { var s = " + state + "; return s && s.done ? s.result : null; })();", (value) -> {
            if (current != generation || phase != Phase.LOADING || webView != printWebView) {
                return;
            }
            JSONObject result = parse(value);
            if (result == null) {
                timers.postDelayed(() -> poll(webView, current, state), POLL_MS);
                return;
            }
            onPrepared(webView, current, result);
        });
    }

    private void onPrepared(WebView webView, int current, JSONObject result) {
        String error = result.optString("error", "");
        if (!error.isEmpty()) {
            ErrorCode code = ErrorCode.EMPTY_PAGE.name().equals(error) ? ErrorCode.EMPTY_PAGE : ErrorCode.PREPARE_FAILED;
            fail(code, result.optString("message", "The page could not be prepared for print"));
            return;
        }
        timers.postDelayed(() -> {
            if (current == generation && phase == Phase.LOADING && webView == printWebView) {
                startPrintJob(webView.createPrintDocumentAdapter(jobName()), current);
            }
        }, LAYOUT_SETTLE_MS);
    }

    /** The WebView cannot show a PDF and hands it here as a download; print the file itself. */
    private void onDownload(int current, String url, String mimeType) {
        if (current != generation || phase != Phase.LOADING) {
            return;
        }
        if (!"application/pdf".equalsIgnoreCase(mimeType)) {
            fail(ErrorCode.UNSUPPORTED_CONTENT, "The URL served a file that is neither a web page nor a PDF");
            return;
        }
        discardWebView();
        Context context = getContext().getApplicationContext();
        // After a redirect to another origin (a signed storage link, say), the headers stay behind.
        Map<String, String> headers = PrintSettings.sameOrigin(requestUrl, url) ? requestHeaders : Collections.emptyMap();
        new Thread(() -> {
            File file = null;
            String error = null;
            try {
                file = PdfPrinting.download(context, url, headers);
            } catch (PdfPrinting.PdfException e) {
                error = e.getMessage();
            }
            File downloaded = file;
            String failure = error;
            timers.post(() -> {
                if (current != generation || phase != Phase.LOADING) {
                    if (downloaded != null) {
                        downloaded.delete();
                    }
                    return;
                }
                if (downloaded == null) {
                    fail(ErrorCode.PDF_FAILED, failure);
                    return;
                }
                startPrintJob(new PdfPrinting.FileAdapter(downloaded, jobName()), current);
            });
        }, "HtmlPrintPdf").start();
    }

    /** Opens the print dialog for `document`. From here the dialog decides when the print ends. */
    private void startPrintJob(PrintDocumentAdapter document, int current) {
        AppCompatActivity activity = getActivity();
        PrintSettings parsed = settings;
        if (activity == null || parsed == null) {
            fail(ErrorCode.UNAVAILABLE, "There is no app view to print from");
            return;
        }
        phase = Phase.DIALOG;
        stopListeningForBack();

        PrintAttributes attributes = null;
        if (parsed.paper != null) {
            PrintAttributes.MediaSize size =
                parsed.paper == PrintSettings.Paper.LETTER ? PrintAttributes.MediaSize.NA_LETTER : PrintAttributes.MediaSize.ISO_A4;
            attributes = new PrintAttributes.Builder().setMediaSize(size).build();
        }
        try {
            PrintManager printManager = (PrintManager) activity.getSystemService(Context.PRINT_SERVICE);
            printJob = printManager.print(jobName(), new SettlingAdapter(document, current), attributes);
        } catch (RuntimeException e) {
            fail(ErrorCode.DIALOG_FAILED, "The print dialog did not open");
            return;
        }

        timers.postDelayed(() -> {
            if (current == generation && phase == Phase.DIALOG && !dialogStarted) {
                PrintJob job = printJob;
                if (job != null) {
                    job.cancel();
                }
                fail(ErrorCode.DIALOG_FAILED, "The print dialog did not open");
            }
        }, DIALOG_TIMEOUT_MS);
    }

    /** Passes everything to the real document and reports when the dialog opens and closes. */
    private final class SettlingAdapter extends PrintDocumentAdapter {

        private final PrintDocumentAdapter document;
        private final int current;

        SettlingAdapter(PrintDocumentAdapter document, int current) {
            this.document = document;
            this.current = current;
        }

        @Override
        public void onStart() {
            document.onStart();
            // The overlay stays: the dialog is not on screen yet. It goes in handleOnResume or end().
            if (current == generation) {
                dialogStarted = true;
            }
        }

        @Override
        public void onLayout(
            PrintAttributes oldAttributes,
            PrintAttributes newAttributes,
            CancellationSignal cancellationSignal,
            LayoutResultCallback callback,
            Bundle extras
        ) {
            document.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras);
        }

        @Override
        public void onWrite(
            PageRange[] pages,
            ParcelFileDescriptor destination,
            CancellationSignal cancellationSignal,
            WriteResultCallback callback
        ) {
            document.onWrite(pages, destination, cancellationSignal, callback);
        }

        @Override
        public void onFinish() {
            document.onFinish();
            if (current == generation) {
                finish(jobWasSent());
            }
        }
    }

    /** The print was sent rather than cancelled: the system has queued, started, held or completed its job. */
    private boolean jobWasSent() {
        PrintJob job = printJob;
        return job != null && (job.isQueued() || job.isStarted() || job.isBlocked() || job.isCompleted());
    }

    private String jobName() {
        PrintSettings parsed = settings;
        if (parsed != null && parsed.jobName != null) {
            return parsed.jobName;
        }
        CharSequence label = getContext().getApplicationInfo().loadLabel(getContext().getPackageManager());
        return label == null || label.toString().trim().isEmpty() ? "Document" : label.toString();
    }

    /** Pressing Back while the content loads cancels the print instead of leaving the app behind the overlay. */
    private void listenForBack(AppCompatActivity activity, int current) {
        OnBackPressedCallback callback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (current == generation && phase == Phase.LOADING) {
                    finish(false);
                }
            }
        };
        // Added after Capacitor's own callbacks, so it is asked first.
        activity.getOnBackPressedDispatcher().addCallback(callback);
        backCallback = callback;
    }

    private void stopListeningForBack() {
        OnBackPressedCallback callback = backCallback;
        backCallback = null;
        if (callback != null) {
            callback.remove();
        }
    }

    private void hideOverlay() {
        PrintOverlay shown = overlay;
        overlay = null;
        if (shown != null) {
            shown.hide();
        }
    }

    /** Takes the print WebView out of the app and destroys it, never from inside one of its own callbacks. */
    private void discardWebView() {
        WebView webView = printWebView;
        printWebView = null;
        if (webView == null) {
            return;
        }
        webView.setWebViewClient(new WebViewClient());
        webView.setDownloadListener(null);
        ViewGroup parent = (ViewGroup) webView.getParent();
        if (parent != null) {
            parent.removeView(webView);
        }
        cleanup.post(webView::destroy);
    }

    /** Ends the current print with a result. */
    private void finish(boolean completed) {
        PluginCall call = end();
        if (call != null) {
            JSObject result = new JSObject();
            result.put("completed", completed);
            call.resolve(result);
        }
    }

    /** Ends the current print with an error. */
    private void fail(ErrorCode code, String message) {
        PluginCall call = end();
        if (call != null) {
            reject(call, code, message);
        }
    }

    /** Takes down everything the current print put on screen or scheduled, and returns its call once. */
    @Nullable
    private PluginCall end() {
        PluginCall call = pendingCall;
        if (call == null) {
            return null;
        }
        pendingCall = null;
        settings = null;
        requestUrl = null;
        requestHeaders = Collections.emptyMap();
        phase = Phase.IDLE;
        generation++;
        dialogStarted = false;
        printJob = null;
        timers.removeCallbacksAndMessages(null);
        hideOverlay();
        stopListeningForBack();
        discardWebView();
        return call;
    }

    private static void reject(PluginCall call, ErrorCode code, String message) {
        call.reject(message, code.name());
    }

    /** Android will not open the print dialog for an app in the background, so a print still loading is cancelled. */
    @Override
    protected void handleOnPause() {
        if (phase == Phase.LOADING) {
            finish(false);
        }
    }

    /**
     * Back in front after the dialog: the overlay that stayed under it goes, and the system normally
     * finishes the job a moment later. If it never does (its print process died), settle the call
     * once the job has left the dialog, so the app can print again. A job still being set up is left
     * alone: in split screen the dialog can stay open beside the app.
     */
    @Override
    protected void handleOnResume() {
        if (phase != Phase.DIALOG) {
            return;
        }
        hideOverlay();
        if (!dialogStarted) {
            return;
        }
        int current = generation;
        timers.postDelayed(() -> {
            PrintJob job = printJob;
            boolean settled = job == null || job.getInfo().getState() != PrintJobInfo.STATE_CREATED;
            if (current == generation && phase == Phase.DIALOG && settled) {
                finish(jobWasSent());
            }
        }, RESUMED_SETTLE_MS);
    }

    @Override
    protected void handleOnDestroy() {
        fail(ErrorCode.UNAVAILABLE, "The app closed during the print");
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    @Nullable
    private static JSONObject parse(@Nullable String value) {
        if (value == null || "null".equals(value)) {
            return null;
        }
        try {
            return new JSONObject(value);
        } catch (JSONException e) {
            return null;
        }
    }
}
