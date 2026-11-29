import Foundation

/// An option that is missing or invalid; its message goes to JavaScript with INVALID_ARGUMENT.
struct InvalidOptionError: Error, Equatable {
    let message: String
}

/// The validated options of one print. Every rule and message here has a twin in
/// PrintSettings.java; test/contract.test.mjs checks that the messages match.
struct PrintSettings {
    enum Paper: Equatable {
        case a4
        case letter
    }

    /// Red, green, blue and alpha, each from 0 to 1.
    struct Color: Equatable {
        let red: Double
        let green: Double
        let blue: Double
        let alpha: Double
    }

    static let defaultTimeoutMs = 30_000
    static let defaultImageTimeoutMs = 10_000
    /// Longer timeouts are capped here: JavaScript's setTimeout overflows above it, about 24.8 days.
    /// Capping first also keeps Int(_:) from trapping on a huge value.
    static let maxTimeoutMs = Int(Int32.max)
    static let defaultLoaderSize = 96.0
    /// #0000004D: black at 30%.
    static let defaultBackdropColor = Color(red: 0, green: 0, blue: 0, alpha: 0x4D / 255.0)

    let jobName: String?
    let paper: Paper?
    let timeoutMs: Int
    let showLoader: Bool
    /// A path inside the web assets, without a leading slash, or nil for the spinner.
    let loaderImage: String?
    let loaderSize: Double
    let backdropColor: Color
    let prepareScript: String?
    let upgradeInsecureImages: Bool
    let imageTimeoutMs: Int
    let rejectEmptyPage: Bool

    /// Reads the options both methods share.
    static func parse(_ options: [String: Any]) throws -> PrintSettings {
        var jobName = try string(options, "jobName")
        if let name = jobName, name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            jobName = nil
        }

        var paper: Paper?
        if let paperName = try string(options, "paper") {
            switch paperName {
            case "a4":
                paper = .a4
            case "letter":
                paper = .letter
            default:
                throw InvalidOptionError(message: "paper must be 'a4' or 'letter'")
            }
        }

        let timeout = try number(options, "timeout")
        if let timeout = timeout, !(timeout > 0) {
            throw InvalidOptionError(message: "timeout must be a positive number")
        }
        let imageTimeout = try number(options, "imageTimeout")
        if let imageTimeout = imageTimeout, !(imageTimeout >= 0) {
            throw InvalidOptionError(message: "imageTimeout must be zero or a positive number")
        }

        var showLoader = true
        var loaderImage: String?
        var loaderSize = defaultLoaderSize
        var backdropColor = defaultBackdropColor
        let loader = value(options, "loader")
        if let flag = loader.flatMap(boolean) {
            showLoader = flag
        } else if let loaderOptions = loader as? [String: Any] {
            if let image = try string(loaderOptions, "image", label: "loader.image") {
                loaderImage = try assetPath(image)
            }
            if let size = try number(loaderOptions, "size", label: "loader.size") {
                guard size > 0 else {
                    throw InvalidOptionError(message: "loader.size must be a positive number")
                }
                loaderSize = size.rounded()
            }
            if let color = try string(loaderOptions, "backdropColor", label: "loader.backdropColor") {
                backdropColor = try parseColor(color)
            }
        } else if loader != nil {
            throw InvalidOptionError(message: "loader must be false or an object")
        }

        let prepareScript = try string(options, "prepareScript")
        let upgradeInsecureImages = try bool(options, "upgradeInsecureImages", fallback: false)
        let rejectEmptyPage = try bool(options, "rejectEmptyPage", fallback: true)

        return PrintSettings(
            jobName: jobName,
            paper: paper,
            timeoutMs: timeout.map { Int(min($0, Double(maxTimeoutMs)).rounded()) } ?? defaultTimeoutMs,
            showLoader: showLoader,
            loaderImage: loaderImage,
            loaderSize: loaderSize,
            backdropColor: backdropColor,
            prepareScript: prepareScript,
            upgradeInsecureImages: upgradeInsecureImages,
            imageTimeoutMs: imageTimeout.map { Int(min($0, Double(maxTimeoutMs)).rounded()) } ?? defaultImageTimeoutMs,
            rejectEmptyPage: rejectEmptyPage
        )
    }

    /// printHtml's document.
    static func html(_ options: [String: Any]) throws -> String {
        guard let html = value(options, "html") as? String, !html.isEmpty else {
            throw InvalidOptionError(message: "html must be a non-empty string")
        }
        return html
    }

    /// printUrl's address.
    static func url(_ options: [String: Any]) throws -> URL {
        guard let url = httpUrl(value(options, "url")) else {
            throw InvalidOptionError(message: "url must be an http or https URL")
        }
        return url
    }

    /// printHtml's optional base URL.
    static func baseUrl(_ options: [String: Any]) throws -> URL? {
        guard let raw = value(options, "baseUrl") else {
            return nil
        }
        guard let url = httpUrl(raw) else {
            throw InvalidOptionError(message: "baseUrl must be an http or https URL")
        }
        return url
    }

    /// printUrl's optional request headers.
    static func headers(_ options: [String: Any]) throws -> [String: String] {
        guard let raw = value(options, "headers") else {
            return [:]
        }
        guard let source = raw as? [String: Any] else {
            throw InvalidOptionError(message: "headers must be an object of strings")
        }
        var headers: [String: String] = [:]
        for (name, header) in source {
            guard let header = header as? String else {
                throw InvalidOptionError(message: "headers must be an object of strings")
            }
            headers[name] = header
        }
        return headers
    }

    /// Parses #RRGGBB or #RRGGBBAA (CSS order).
    static func parseColor(_ value: String) throws -> Color {
        let hex = value.dropFirst()
        guard value.hasPrefix("#"), hex.count == 6 || hex.count == 8,
              hex.allSatisfy({ $0.isASCII && $0.isHexDigit }), let bits = UInt64(hex, radix: 16) else {
            throw InvalidOptionError(message: "loader.backdropColor must be #RRGGBB or #RRGGBBAA")
        }
        let rgba = hex.count == 6 ? (bits << 8) | 0xFF : bits
        return Color(
            red: Double((rgba >> 24) & 0xFF) / 255,
            green: Double((rgba >> 16) & 0xFF) / 255,
            blue: Double((rgba >> 8) & 0xFF) / 255,
            alpha: Double(rgba & 0xFF) / 255
        )
    }

    /// A loader image path relative to the web root, with leading "/" and "./" removed. Nil for an
    /// empty path; a path that climbs out of the web assets or names a URL is rejected.
    static func assetPath(_ image: String) throws -> String? {
        var path = image.trimmingCharacters(in: .whitespacesAndNewlines)
        while path.hasPrefix("./") || path.hasPrefix("/") {
            path.removeFirst(path.hasPrefix("/") ? 1 : 2)
        }
        if path.isEmpty {
            return nil
        }
        if path.contains("..") || path.contains(":") || path.contains("\\") {
            throw InvalidOptionError(message: "loader.image must be a path inside the web assets")
        }
        return path
    }

    /// True when both URLs have the same scheme, host and port (default ports filled in). A PDF
    /// download gets the call's headers only from the origin of `url`, so a redirect to another host
    /// (such as a signed storage link) never receives an Authorization header.
    static func sameOrigin(_ first: URL?, _ second: URL?) -> Bool {
        guard let first = first, let second = second,
              let scheme = first.scheme?.lowercased(), scheme == second.scheme?.lowercased(),
              let host = first.host?.lowercased(), host == second.host?.lowercased() else {
            return false
        }
        let defaultPort = scheme == "https" ? 443 : 80
        return (first.port ?? defaultPort) == (second.port ?? defaultPort)
    }

    private static func value(_ options: [String: Any], _ key: String) -> Any? {
        guard let value = options[key], !(value is NSNull) else {
            return nil
        }
        return value
    }

    private static func httpUrl(_ value: Any?) -> URL? {
        guard let string = value as? String, let components = URLComponents(string: string),
              let scheme = components.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = components.host, !host.isEmpty else {
            return nil
        }
        return URL(string: string)
    }

    /// A JSON boolean. NSNumber also stands for numbers, so only a CFBoolean counts.
    private static func boolean(_ value: Any) -> Bool? {
        guard let number = value as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID() else {
            return nil
        }
        return number.boolValue
    }

    /// `label` names the option in the message, such as "loader.image" for a nested key.
    private static func string(_ options: [String: Any], _ key: String, label: String? = nil) throws -> String? {
        guard let raw = value(options, key) else {
            return nil
        }
        guard let string = raw as? String else {
            throw InvalidOptionError(message: "\(label ?? key) must be a string")
        }
        return string
    }

    private static func number(_ options: [String: Any], _ key: String, label: String? = nil) throws -> Double? {
        guard let raw = value(options, key) else {
            return nil
        }
        guard let number = raw as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID() else {
            throw InvalidOptionError(message: "\(label ?? key) must be a number")
        }
        return number.doubleValue
    }

    private static func bool(_ options: [String: Any], _ key: String, fallback: Bool) throws -> Bool {
        guard let raw = value(options, key) else {
            return fallback
        }
        guard let flag = boolean(raw) else {
            throw InvalidOptionError(message: "\(key) must be a boolean")
        }
        return flag
    }
}
