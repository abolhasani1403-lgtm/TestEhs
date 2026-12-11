package ir.gapchat.mobile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Extracts the readable text of an attachment, mirroring the desktop app:
 * PDF pages, Word paragraphs and plain text, with the same 36 KB budget.
 */
final class Documents {
    static final int MAX_TEXT_BYTES = 36000;

    static final class Extracted {
        final String text;
        final boolean truncated;
        Extracted(String text, boolean truncated) { this.text = text; this.truncated = truncated; }
    }

    static void init(android.content.Context context) {
        try { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context); } catch (Throwable ignored) { }
    }

    static Extracted extract(byte[] data, String name) throws Exception {
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".pdf")) return pdf(data);
        if (lower.endsWith(".docx")) return docx(data);
        return plain(data);
    }

    private static Extracted pdf(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        try (com.tom_roush.pdfbox.pdmodel.PDDocument document = com.tom_roush.pdfbox.pdmodel.PDDocument.load(data)) {
            com.tom_roush.pdfbox.text.PDFTextStripper stripper = new com.tom_roush.pdfbox.text.PDFTextStripper();
            int pages = document.getNumberOfPages();
            for (int number = 1; number <= pages; number++) {
                stripper.setStartPage(number);
                stripper.setEndPage(number);
                String page = stripper.getText(document).trim();
                if (page.isEmpty()) continue;
                if (out.length() > 0) out.append("\n\n");
                out.append("[Page ").append(number).append("]\n").append(page);
                if (out.length() > MAX_TEXT_BYTES) break;
            }
        }
        if (out.length() == 0) throw new IllegalStateException("no_pdf_text");
        return cut(out.toString());
    }

    private static Extracted docx(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            boolean found = false;
            while ((entry = zip.getNextEntry()) != null) {
                if (!"word/document.xml".equals(entry.getName())) continue;
                found = true;
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = zip.read(chunk)) > 0) buffer.write(chunk, 0, read);
                out.append(flatten(new String(buffer.toByteArray(), StandardCharsets.UTF_8)));
                break;
            }
            if (!found) throw new IllegalStateException("no_text");
        }
        if (out.length() == 0) throw new IllegalStateException("no_text");
        return cut(out.toString());
    }

    /** Turns the WordprocessingML into plain paragraphs and tab separated cells. */
    private static String flatten(String xml) {
        StringBuilder out = new StringBuilder();
        StringBuilder cell = new StringBuilder();
        boolean inCell = false;
        int i = 0;
        while (i < xml.length()) {
            int open = xml.indexOf('<', i);
            if (open < 0) break;
            if (open > i) {
                String chunk = xml.substring(i, open);
                cell.append(decode(chunk));
            }
            int close = xml.indexOf('>', open);
            if (close < 0) break;
            String tag = xml.substring(open + 1, close).trim();
            String name = tag.startsWith("/") ? tag.substring(1).split(" ")[0] : tag.split(" ")[0];
            if ("w:t".equals(name)) {
                // handled below by reading text nodes
            } else if ("w:tab".equals(name)) {
                cell.append("\t");
            } else if ("w:br".equals(name) || "w:cr".equals(name)) {
                cell.append("\n");
            } else if ("w:tc".equals(name)) {
                if (!tag.startsWith("/")) {
                    inCell = true;
                } else {
                    out.append(cell.toString().trim()).append("\t");
                    cell.setLength(0);
                    inCell = false;
                }
            } else if ("w:p".equals(name) && tag.startsWith("/")) {
                out.append(cell.toString().trim()).append("\n");
                cell.setLength(0);
            }
            i = close + 1;
        }
        out.append(cell.toString().trim()).append("\n");
        return out.toString();
    }

    private static String decode(String value) {
        return value.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                   .replace("&quot;", "\"").replace("&apos;", "'");
    }

    private static Extracted plain(byte[] data) throws Exception {
        String text;
        if (data.length > 1 && ((data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xfe || (data[0] & 0xff) == 0xfe && (data[1] & 0xff) == 0xff)) {
            text = new String(data, StandardCharsets.UTF_16);
        } else {
            text = new String(data, StandardCharsets.UTF_8);
        }
        if (text.indexOf('\0') >= 0) throw new IllegalStateException("encoding");
        if (text.trim().isEmpty()) throw new IllegalStateException("no_text");
        return cut(text);
    }

    private static Extracted cut(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= MAX_TEXT_BYTES) return new Extracted(value, false);
        String trimmed = new String(bytes, 0, MAX_TEXT_BYTES, StandardCharsets.UTF_8);
        return new Extracted(trimmed + "\n\n[Attachment truncated: only the beginning of the extracted text was sent.]", true);
    }

    static boolean isImage(String mime, String name) {
        if (mime != null && mime.matches("image/(png|jpeg|webp|gif|bmp)")) return true;
        if (name == null) return false;
        return name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(png|jpe?g|webp|gif|bmp|avif)$");
    }

    static boolean isText(String mime, String name) {
        if (mime != null && (mime.startsWith("text/") || mime.equals("application/json") || mime.equals("application/xml"))) return true;
        if (name == null) return false;
        return name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(txt|md|markdown|csv|tsv|json|jsonl|xml|yaml|yml|log|py|html|css|java|js)$");
    }

    static boolean isDocument(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".pdf") || lower.endsWith(".docx");
    }
}
