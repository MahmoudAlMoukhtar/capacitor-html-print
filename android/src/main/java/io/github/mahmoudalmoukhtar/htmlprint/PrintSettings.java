package io.github.mahmoudalmoukhtar.htmlprint;

import androidx.annotation.Nullable;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The validated options of one print. Every rule and message here has a twin in
 * PrintSettings.swift; test/contract.test.mjs checks that the messages match.
 */
final class PrintSettings {

    enum Paper {
        A4,
        LETTER
    }

    static final long DEFAULT_TIMEOUT_MS = 30_000;
    static final long DEFAULT_IMAGE_TIMEOUT_MS = 10_000;
    /** Longer timeouts are capped here: JavaScript's setTimeout overflows above it, about 24.8 days. */
    static final long MAX_TIMEOUT_MS = Integer.MAX_VALUE;
    static final int DEFAULT_LOADER_SIZE = 96;
    /** #0000004D: black at 30%. */
    static final int DEFAULT_BACKDROP_COLOR = 0x4D000000;

    private static final Pattern HEX_COLOR = Pattern.compile("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})");

    @Nullable
    final String jobName;

    @Nullable
    final Paper paper;

    final long timeoutMs;
    final boolean showLoader;

    /** A path inside the web assets, without a leading slash, or null for the spinner. */
    @Nullable
    final String loaderImage;

    final int loaderSize;
    /** ARGB. */
    final int backdropColor;

    @Nullable
    final String prepareScript;

    final boolean upgradeInsecureImages;
    final long imageTimeoutMs;
    final boolean rejectEmptyPage;

    private PrintSettings(
        @Nullable String jobName,
        @Nullable Paper paper,
        long timeoutMs,
        boolean showLoader,
        @Nullable String loaderImage,
        int loaderSize,
        int backdropColor,
        @Nullable String prepareScript,
        boolean upgradeInsecureImages,
        long imageTimeoutMs,
        boolean rejectEmptyPage
    ) {
        this.jobName = jobName;
        this.paper = paper;
        this.timeoutMs = timeoutMs;
        this.showLoader = showLoader;
        this.loaderImage = loaderImage;
        this.loaderSize = loaderSize;
        this.backdropColor = backdropColor;
        this.prepareScript = prepareScript;
        this.upgradeInsecureImages = upgradeInsecureImages;
        this.imageTimeoutMs = imageTimeoutMs;
        this.rejectEmptyPage = rejectEmptyPage;
    }

    /** Reads the options both methods share. */
    static PrintSettings parse(OptionSource options) throws InvalidOptionException {
        String jobName = string(options, "jobName");
        if (jobName != null && jobName.trim().isEmpty()) {
            jobName = null;
        }

        Paper paper = null;
        String paperName = string(options, "paper");
        if (paperName != null) {
            if ("a4".equals(paperName)) {
                paper = Paper.A4;
            } else if ("letter".equals(paperName)) {
                paper = Paper.LETTER;
            } else {
                throw new InvalidOptionException("paper must be 'a4' or 'letter'");
            }
        }

        Double timeout = number(options, "timeout");
        if (timeout != null && !(timeout > 0)) {
            throw new InvalidOptionException("timeout must be a positive number");
        }
        Double imageTimeout = number(options, "imageTimeout");
        if (imageTimeout != null && !(imageTimeout >= 0)) {
            throw new InvalidOptionException("imageTimeout must be zero or a positive number");
        }

        boolean showLoader = true;
        String loaderImage = null;
        int loaderSize = DEFAULT_LOADER_SIZE;
        int backdropColor = DEFAULT_BACKDROP_COLOR;
        Object loader = options.get("loader");
        if (Boolean.FALSE.equals(loader)) {
            showLoader = false;
        } else if (loader instanceof OptionSource) {
            OptionSource loaderOptions = (OptionSource) loader;
            String image = string(loaderOptions, "image", "loader.image");
            if (image != null) {
                loaderImage = assetPath(image);
            }
            Double size = number(loaderOptions, "size", "loader.size");
            if (size != null) {
                if (!(size > 0)) {
                    throw new InvalidOptionException("loader.size must be a positive number");
                }
                loaderSize = (int) Math.round(size);
            }
            String color = string(loaderOptions, "backdropColor", "loader.backdropColor");
            if (color != null) {
                backdropColor = parseColor(color);
            }
        } else if (loader != null && !Boolean.TRUE.equals(loader)) {
            throw new InvalidOptionException("loader must be false or an object");
        }

        return new PrintSettings(
            jobName,
            paper,
            timeout == null ? DEFAULT_TIMEOUT_MS : Math.min(Math.round(timeout), MAX_TIMEOUT_MS),
            showLoader,
            loaderImage,
            loaderSize,
            backdropColor,
            string(options, "prepareScript"),
            bool(options, "upgradeInsecureImages", false),
            imageTimeout == null ? DEFAULT_IMAGE_TIMEOUT_MS : Math.min(Math.round(imageTimeout), MAX_TIMEOUT_MS),
            bool(options, "rejectEmptyPage", true)
        );
    }

    /** printHtml's document. */
    static String html(OptionSource options) throws InvalidOptionException {
        Object value = options.get("html");
        if (!(value instanceof String) || ((String) value).isEmpty()) {
            throw new InvalidOptionException("html must be a non-empty string");
        }
        return (String) value;
    }

    /** printUrl's address. */
    static String url(OptionSource options) throws InvalidOptionException {
        String url = httpUrl(options.get("url"));
        if (url == null) {
            throw new InvalidOptionException("url must be an http or https URL");
        }
        return url;
    }

    /** printHtml's optional base URL. */
    @Nullable
    static String baseUrl(OptionSource options) throws InvalidOptionException {
        Object value = options.get("baseUrl");
        if (value == null) {
            return null;
        }
        String url = httpUrl(value);
        if (url == null) {
            throw new InvalidOptionException("baseUrl must be an http or https URL");
        }
        return url;
    }

    /** printUrl's optional request headers. */
    static Map<String, String> headers(OptionSource options) throws InvalidOptionException {
        Map<String, String> headers = new LinkedHashMap<>();
        Object value = options.get("headers");
        if (value == null) {
            return headers;
        }
        if (!(value instanceof OptionSource)) {
            throw new InvalidOptionException("headers must be an object of strings");
        }
        OptionSource source = (OptionSource) value;
        for (String name : source.keys()) {
            Object header = source.get(name);
            if (!(header instanceof String)) {
                throw new InvalidOptionException("headers must be an object of strings");
            }
            headers.put(name, (String) header);
        }
        return headers;
    }

    /** Parses #RRGGBB or #RRGGBBAA (CSS order) into ARGB. */
    static int parseColor(String value) throws InvalidOptionException {
        if (!HEX_COLOR.matcher(value).matches()) {
            throw new InvalidOptionException("loader.backdropColor must be #RRGGBB or #RRGGBBAA");
        }
        int red = Integer.parseInt(value.substring(1, 3), 16);
        int green = Integer.parseInt(value.substring(3, 5), 16);
        int blue = Integer.parseInt(value.substring(5, 7), 16);
        int alpha = value.length() == 9 ? Integer.parseInt(value.substring(7, 9), 16) : 0xFF;
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    /**
     * A loader image path relative to the web root, with leading "/" and "./" removed. Null for an
     * empty path; a path that climbs out of the web assets or names a URL is rejected.
     */
    @Nullable
    static String assetPath(String image) throws InvalidOptionException {
        String path = image.trim().replaceFirst("^(\\./|/)+", "");
        if (path.isEmpty()) {
            return null;
        }
        if (path.contains("..") || path.contains(":") || path.contains("\\")) {
            throw new InvalidOptionException("loader.image must be a path inside the web assets");
        }
        return path;
    }

    /**
     * True when both URLs have the same scheme, host and port (default ports filled in). A PDF
     * download gets the call's headers only from the origin of `url`, so a redirect to another host
     * (such as a signed storage link) never receives an Authorization header.
     */
    static boolean sameOrigin(@Nullable String first, @Nullable String second) {
        if (first == null || second == null) {
            return false;
        }
        try {
            URI a = new URI(first);
            URI b = new URI(second);
            return (
                a.getScheme() != null &&
                a.getScheme().equalsIgnoreCase(b.getScheme()) &&
                a.getHost() != null &&
                a.getHost().equalsIgnoreCase(b.getHost()) &&
                port(a) == port(b)
            );
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    @Nullable
    private static String httpUrl(@Nullable Object value) {
        if (!(value instanceof String)) {
            return null;
        }
        try {
            URI uri = new URI((String) value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return ("http".equals(scheme) || "https".equals(scheme)) && uri.getHost() != null ? (String) value : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    @Nullable
    private static String string(OptionSource options, String key) throws InvalidOptionException {
        return string(options, key, key);
    }

    /** `label` names the option in the message, such as "loader.image" for a nested key. */
    @Nullable
    private static String string(OptionSource options, String key, String label) throws InvalidOptionException {
        Object value = options.get(key);
        if (value != null && !(value instanceof String)) {
            throw new InvalidOptionException(label + " must be a string");
        }
        return (String) value;
    }

    @Nullable
    private static Double number(OptionSource options, String key) throws InvalidOptionException {
        return number(options, key, key);
    }

    @Nullable
    private static Double number(OptionSource options, String key, String label) throws InvalidOptionException {
        Object value = options.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number)) {
            throw new InvalidOptionException(label + " must be a number");
        }
        return ((Number) value).doubleValue();
    }

    private static boolean bool(OptionSource options, String key, boolean fallback) throws InvalidOptionException {
        Object value = options.get(key);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Boolean)) {
            throw new InvalidOptionException(key + " must be a boolean");
        }
        return (Boolean) value;
    }

    /** An option that is missing or invalid; its message goes to JavaScript with INVALID_ARGUMENT. */
    static final class InvalidOptionException extends Exception {

        InvalidOptionException(String message) {
            super(message);
        }
    }
}
