package io.github.mahmoudalmoukhtar.htmlprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import org.junit.Test;

public class PrintSettingsTest {

    private static String rejection(OptionSource options) {
        return assertThrows(PrintSettings.InvalidOptionException.class, () -> PrintSettings.parse(options)).getMessage();
    }

    @Test
    public void defaultsApplyWhenNothingIsPassed() throws Exception {
        PrintSettings settings = PrintSettings.parse(MapOptionSource.of());
        assertNull(settings.jobName);
        assertNull(settings.paper);
        assertEquals(30_000, settings.timeoutMs);
        assertTrue(settings.showLoader);
        assertNull(settings.loaderImage);
        assertEquals(96, settings.loaderSize);
        assertEquals(0x4D000000, settings.backdropColor);
        assertNull(settings.prepareScript);
        assertFalse(settings.upgradeInsecureImages);
        assertEquals(10_000, settings.imageTimeoutMs);
        assertTrue(settings.rejectEmptyPage);
    }

    @Test
    public void readsEveryOption() throws Exception {
        PrintSettings settings = PrintSettings.parse(
            MapOptionSource.of(
                "jobName",
                "Receipt 42",
                "paper",
                "letter",
                "timeout",
                12_500,
                "loader",
                MapOptionSource.of("image", "/assets/spin.gif", "size", 48.4, "backdropColor", "#FFFFFF80"),
                "prepareScript",
                "await ready;",
                "upgradeInsecureImages",
                true,
                "imageTimeout",
                0,
                "rejectEmptyPage",
                false
            )
        );
        assertEquals("Receipt 42", settings.jobName);
        assertEquals(PrintSettings.Paper.LETTER, settings.paper);
        assertEquals(12_500, settings.timeoutMs);
        assertEquals("assets/spin.gif", settings.loaderImage);
        assertEquals(48, settings.loaderSize);
        assertEquals(0x80FFFFFF, settings.backdropColor);
        assertEquals("await ready;", settings.prepareScript);
        assertTrue(settings.upgradeInsecureImages);
        assertEquals(0, settings.imageTimeoutMs);
        assertFalse(settings.rejectEmptyPage);
    }

    @Test
    public void blankJobNameFallsBackToTheDefault() throws Exception {
        assertNull(PrintSettings.parse(MapOptionSource.of("jobName", "   ")).jobName);
    }

    @Test
    public void loaderFalseHidesTheOverlayAndTrueKeepsTheDefault() throws Exception {
        assertFalse(PrintSettings.parse(MapOptionSource.of("loader", false)).showLoader);
        assertTrue(PrintSettings.parse(MapOptionSource.of("loader", true)).showLoader);
    }

    @Test
    public void paperIsCaseSensitive() {
        assertEquals("paper must be 'a4' or 'letter'", rejection(MapOptionSource.of("paper", "A4")));
        assertEquals("paper must be 'a4' or 'letter'", rejection(MapOptionSource.of("paper", "legal")));
    }

    @Test
    public void timeoutsMustBeInRange() {
        assertEquals("timeout must be a positive number", rejection(MapOptionSource.of("timeout", 0)));
        assertEquals("timeout must be a positive number", rejection(MapOptionSource.of("timeout", -5)));
        assertEquals("imageTimeout must be zero or a positive number", rejection(MapOptionSource.of("imageTimeout", -1)));
    }

    @Test
    public void wrongTypesNameTheOption() {
        assertEquals("jobName must be a string", rejection(MapOptionSource.of("jobName", 7)));
        assertEquals("timeout must be a number", rejection(MapOptionSource.of("timeout", "30s")));
        assertEquals("rejectEmptyPage must be a boolean", rejection(MapOptionSource.of("rejectEmptyPage", "no")));
        assertEquals("loader must be false or an object", rejection(MapOptionSource.of("loader", "spinner")));
        assertEquals("loader.size must be a number", rejection(MapOptionSource.of("loader", MapOptionSource.of("size", "big"))));
        assertEquals("loader.size must be a positive number", rejection(MapOptionSource.of("loader", MapOptionSource.of("size", 0))));
        assertEquals("loader.image must be a string", rejection(MapOptionSource.of("loader", MapOptionSource.of("image", 3))));
    }

    @Test
    public void parsesCssOrderColors() throws Exception {
        assertEquals(0xFF336699, PrintSettings.parseColor("#336699"));
        assertEquals(0x0000FF00, PrintSettings.parseColor("#00FF0000"));
        assertEquals(0x4Dabcdef, PrintSettings.parseColor("#ABCDEF4D"));
    }

    @Test
    public void rejectsMalformedColors() {
        for (String color : new String[] { "336699", "#36A", "#3366999", "#33669G", "rgb(0,0,0)" }) {
            assertEquals(
                color,
                "loader.backdropColor must be #RRGGBB or #RRGGBBAA",
                rejection(MapOptionSource.of("loader", MapOptionSource.of("backdropColor", color)))
            );
        }
    }

    @Test
    public void loaderImageStaysInsideTheWebAssets() throws Exception {
        assertEquals("img/a.png", PrintSettings.assetPath("./img/a.png"));
        assertEquals("img/a.png", PrintSettings.assetPath("//img/a.png"));
        assertNull(PrintSettings.assetPath("   "));
        for (String path : new String[] { "../secret.png", "img/../../x.png", "https://example.com/a.png", "img\\a.png" }) {
            assertThrows(path, PrintSettings.InvalidOptionException.class, () -> PrintSettings.assetPath(path));
        }
    }

    @Test
    public void urlMustBeHttpOrHttps() throws Exception {
        assertEquals("https://example.com/r?id=1", PrintSettings.url(MapOptionSource.of("url", "https://example.com/r?id=1")));
        assertEquals("http://localhost:8080/", PrintSettings.url(MapOptionSource.of("url", "http://localhost:8080/")));
        for (Object url : new Object[] { null, "", "file:///sdcard/a.html", "javascript:alert(1)", "example.com", "https://", 42 }) {
            String message = assertThrows(String.valueOf(url), PrintSettings.InvalidOptionException.class, () ->
                PrintSettings.url(MapOptionSource.of("url", url))
            ).getMessage();
            assertEquals("url must be an http or https URL", message);
        }
    }

    @Test
    public void baseUrlIsOptionalButMustBeHttp() throws Exception {
        assertNull(PrintSettings.baseUrl(MapOptionSource.of()));
        assertEquals("https://cdn.example.com/", PrintSettings.baseUrl(MapOptionSource.of("baseUrl", "https://cdn.example.com/")));
        assertThrows(PrintSettings.InvalidOptionException.class, () -> PrintSettings.baseUrl(MapOptionSource.of("baseUrl", "file:///a/")));
    }

    @Test
    public void htmlMustBeANonEmptyString() throws Exception {
        assertEquals("<p>Hi</p>", PrintSettings.html(MapOptionSource.of("html", "<p>Hi</p>")));
        for (Object html : new Object[] { null, "", 5 }) {
            assertThrows(PrintSettings.InvalidOptionException.class, () -> PrintSettings.html(MapOptionSource.of("html", html)));
        }
    }

    @Test
    public void headersKeepTheirOrderAndMustBeStrings() throws Exception {
        Map<String, String> headers = PrintSettings.headers(
            MapOptionSource.of("headers", MapOptionSource.of("Authorization", "Bearer t", "Accept-Language", "ar"))
        );
        assertEquals("{Authorization=Bearer t, Accept-Language=ar}", headers.toString());
        assertTrue(PrintSettings.headers(MapOptionSource.of()).isEmpty());
        assertThrows(PrintSettings.InvalidOptionException.class, () ->
            PrintSettings.headers(MapOptionSource.of("headers", MapOptionSource.of("X-Count", 3)))
        );
        assertThrows(PrintSettings.InvalidOptionException.class, () -> PrintSettings.headers(MapOptionSource.of("headers", "a=b")));
    }

    @Test
    public void hugeTimeoutsAreCappedInsteadOfOverflowing() throws Exception {
        PrintSettings settings = PrintSettings.parse(MapOptionSource.of("timeout", 1e20, "imageTimeout", 5e12));
        assertEquals(Integer.MAX_VALUE, settings.timeoutMs);
        assertEquals(Integer.MAX_VALUE, settings.imageTimeoutMs);
        assertEquals(2_147_483_647L, PrintSettings.parse(MapOptionSource.of("timeout", 2_147_483_647)).timeoutMs);
    }

    @Test
    public void sameOriginComparesSchemeHostAndPort() {
        assertTrue(PrintSettings.sameOrigin("https://api.example.com/a", "https://API.example.com:443/b.pdf?x=1"));
        assertTrue(PrintSettings.sameOrigin("http://example.com/a", "http://example.com:80/b"));
        assertFalse(PrintSettings.sameOrigin("https://api.example.com/a", "https://files.example.com/a.pdf"));
        assertFalse(PrintSettings.sameOrigin("https://example.com/a", "http://example.com/a"));
        assertFalse(PrintSettings.sameOrigin("https://example.com/a", "https://example.com:8443/a"));
        assertFalse(PrintSettings.sameOrigin(null, "https://example.com/a"));
        assertFalse(PrintSettings.sameOrigin("https://example.com/a", "not a url"));
    }
}
