package io.github.mahmoudalmoukhtar.htmlprint;

import android.content.Context;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

/** A URL that serves a PDF prints the PDF itself: the WebView cannot show it, so it is downloaded. */
final class PdfPrinting {

    private static final int NETWORK_TIMEOUT_MS = 20_000;

    private PdfPrinting() {}

    /** True when `head` (its first `length` bytes) starts with the PDF signature "%PDF". */
    static boolean hasPdfSignature(byte[] head, int length) {
        return length >= 4 && head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F';
    }

    /**
     * Downloads the PDF into the app's cache. Sends `headers`, but not the web view's cookies. The
     * app's network security config applies, as everywhere else in the app.
     */
    static File download(Context context, String address, Map<String, String> headers) throws PdfException {
        HttpURLConnection connection = null;
        File file = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(NETWORK_TIMEOUT_MS);
            connection.setReadTimeout(NETWORK_TIMEOUT_MS);
            connection.setUseCaches(false);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new PdfException("The PDF could not be downloaded: HTTP " + status);
            }
            file = File.createTempFile("html-print-", ".pdf", context.getCacheDir());
            byte[] head = new byte[4];
            int headLength = 0;
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[16 * 1024];
                for (int read; (read = in.read(buffer)) != -1; ) {
                    for (int i = 0; i < read && headLength < head.length; i++) {
                        head[headLength++] = buffer[i];
                    }
                    out.write(buffer, 0, read);
                }
            }
            if (!hasPdfSignature(head, headLength)) {
                throw new PdfException("The download is not a PDF");
            }
            return file;
        } catch (IOException | RuntimeException e) {
            if (file != null) {
                file.delete();
            }
            throw new PdfException("The PDF could not be downloaded");
        } catch (PdfException e) {
            if (file != null) {
                file.delete();
            }
            throw e;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Prints a downloaded PDF as it is, and deletes the file when the print dialog is done with it. */
    static final class FileAdapter extends PrintDocumentAdapter {

        private final File file;
        private final String name;

        FileAdapter(File file, String name) {
            this.file = file;
            this.name = name;
        }

        @Override
        public void onLayout(
            PrintAttributes oldAttributes,
            PrintAttributes newAttributes,
            CancellationSignal cancellationSignal,
            LayoutResultCallback callback,
            Bundle extras
        ) {
            if (cancellationSignal.isCanceled()) {
                callback.onLayoutCancelled();
                return;
            }
            PrintDocumentInfo info = new PrintDocumentInfo.Builder(name)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build();
            callback.onLayoutFinished(info, !newAttributes.equals(oldAttributes));
        }

        @Override
        public void onWrite(
            PageRange[] pages,
            ParcelFileDescriptor destination,
            CancellationSignal cancellationSignal,
            WriteResultCallback callback
        ) {
            try (InputStream in = new FileInputStream(file); OutputStream out = new FileOutputStream(destination.getFileDescriptor())) {
                byte[] buffer = new byte[16 * 1024];
                for (int read; (read = in.read(buffer)) != -1; ) {
                    if (cancellationSignal.isCanceled()) {
                        callback.onWriteCancelled();
                        return;
                    }
                    out.write(buffer, 0, read);
                }
                callback.onWriteFinished(new PageRange[] { PageRange.ALL_PAGES });
            } catch (IOException e) {
                callback.onWriteFailed(e.getMessage());
            }
        }

        @Override
        public void onFinish() {
            file.delete();
        }
    }

    /** The PDF could not be printed; the message goes to JavaScript with PDF_FAILED. */
    static final class PdfException extends Exception {

        PdfException(String message) {
            super(message);
        }
    }
}
