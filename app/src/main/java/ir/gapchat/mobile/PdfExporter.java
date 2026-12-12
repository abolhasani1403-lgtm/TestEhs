package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Generates clean multi-page A4 PDF documents from chat replies using Android's
 * built-in PdfDocument + StaticLayout (full Persian/RTL support).
 */
final class PdfExporter {
    private PdfExporter() { }

    static File exportReply(Context context, File folder, String title, String content, Typeface font) throws Exception {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IllegalStateException("Cannot create output directory");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(folder, "EAD-" + stamp + ".pdf");

        int pageWidth = 595;  // A4 pt
        int pageHeight = 842;
        int margin = 42;
        int usableWidth = pageWidth - margin * 2;

        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setTypeface(font != null ? Typeface.create(font, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        titlePaint.setTextSize(15f);
        titlePaint.setColor(0xff1f5c48);

        TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyPaint.setTypeface(font != null ? font : Typeface.DEFAULT);
        bodyPaint.setTextSize(11.5f);
        bodyPaint.setColor(0xff1b2420);

        String cleanBody = Markdown.plain(content == null ? "" : content);
        StaticLayout layout = StaticLayout.Builder
            .obtain(cleanBody, 0, cleanBody.length(), bodyPaint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.2f)
            .setIncludePad(true)
            .build();

        PdfDocument doc = new PdfDocument();
        int totalLines = layout.getLineCount();
        int line = 0;
        int pageNum = 1;

        while (line < totalLines || pageNum == 1) {
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create();
            PdfDocument.Page page = doc.startPage(info);
            Canvas canvas = page.getCanvas();
            canvas.drawColor(0xffffffff);

            float y = margin;
            if (pageNum == 1 && title != null && !title.isEmpty()) {
                canvas.drawText(title, margin, y + 14, titlePaint);
                y += 28;
                Paint linePaint = new Paint();
                linePaint.setColor(0xffd2ddd7);
                linePaint.setStrokeWidth(1f);
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint);
                y += 14;
            }

            float maxY = pageHeight - margin;
            while (line < totalLines) {
                int lineTop = layout.getLineTop(line);
                int lineBottom = layout.getLineBottom(line);
                int lineHeight = lineBottom - lineTop;
                if (y + lineHeight > maxY && line > 0) break;
                canvas.save();
                canvas.translate(margin, y - lineTop);
                canvas.clipRect(0, lineTop, usableWidth, lineBottom);
                layout.draw(canvas);
                canvas.restore();
                y += lineHeight;
                line++;
            }

            doc.finishPage(page);
            if (line >= totalLines) break;
            pageNum++;
        }

        try (FileOutputStream fos = new FileOutputStream(out)) {
            doc.writeTo(fos);
        } finally {
            doc.close();
        }
        return out;
    }
}
