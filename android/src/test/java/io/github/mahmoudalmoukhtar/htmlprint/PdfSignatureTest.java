package io.github.mahmoudalmoukhtar.htmlprint;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class PdfSignatureTest {

    private static boolean check(String head) {
        byte[] bytes = head.getBytes(StandardCharsets.ISO_8859_1);
        return PdfPrinting.hasPdfSignature(bytes, bytes.length);
    }

    @Test
    public void acceptsAPdfHeader() {
        assertTrue(check("%PDF-1.7\n"));
        assertTrue(check("%PDF"));
    }

    @Test
    public void rejectsOtherContent() {
        assertFalse(check("<!DOCTYPE html>"));
        assertFalse(check("%PD"));
        assertFalse(check(""));
        assertFalse(check(" %PDF"));
    }

    @Test
    public void onlyCountsTheBytesThatWereRead() {
        byte[] buffer = "%PDF".getBytes(StandardCharsets.ISO_8859_1);
        assertFalse(PdfPrinting.hasPdfSignature(buffer, 3));
    }
}
