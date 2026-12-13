package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Generates styled multi-page A4 PDF documents from rendered chat replies,
 * preserving charts, tables, images, and LaTeX math formulas at high quality.
 */
final class PdfExporter {
    private static final int PAGE_W = 595;  // A4 width in pt
    private static final int PAGE_H = 842;  // A4 height in pt
    private static final int MARGIN = 36;
    private static final int TEAL = 0xff1f5c48;
    private static final int MUTED = 0xff5e7167;
    private static final int LINE = 0xffd2ddd7;

    private PdfExporter() { }

    /** Must be called on UI thread to snapshot each child block (including WebView/MathView & ChartView). */
    static List<Bitmap> captureBlocks(View bodyView) {
        List<Bitmap> blocks = new ArrayList<>();
        if (bodyView == null) return blocks;
        if (bodyView instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) bodyView;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                Bitmap bmp = snapshotView(child);
                if (bmp != null) blocks.add(bmp);
            }
        }
        if (blocks.isEmpty()) {
            Bitmap whole = snapshotView(bodyView);
            if (whole != null) blocks.add(whole);
        }
        return blocks;
    }

    private static Bitmap snapshotView(View v) {
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) return null;
        float scale = w <= 900 ? 2f : 1.5f;
        int bw = Math.max(1, Math.round(w * scale));
        int bh = Math.max(1, Math.round(h * scale));
        // Cap single bitmap height to avoid OOM on huge responses
        if (bh > 6000) {
            scale = 6000f / h;
            bw = Math.max(1, Math.round(w * scale));
            bh = 6000;
        }
        try {
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            c.drawColor(0xffffffff);
            c.scale(scale, scale);
            v.draw(c);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Builds a styled multi-page A4 PDF from captured block bitmaps (safe to run on background thread). */
    static File exportBlocks(File folder, String title, List<Bitmap> blocks, Typeface font) throws Exception {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IllegalStateException("Cannot create output directory");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(folder, "EAD-" + stamp + ".pdf");
        String dateLabel = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(new Date());

        TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        headerPaint.setTypeface(font != null ? Typeface.create(font, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        headerPaint.setTextSize(12.5f);
        headerPaint.setColor(TEAL);

        TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(font != null ? font : Typeface.DEFAULT);
        subPaint.setTextSize(9.5f);
        subPaint.setColor(MUTED);

        Paint accentPaint = new Paint();
        accentPaint.setColor(TEAL);

        Paint linePaint = new Paint();
        linePaint.setColor(LINE);
        linePaint.setStrokeWidth(0.9f);

        Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        int usableW = PAGE_W - MARGIN * 2;
        float contentTop = MARGIN + 34f;
        float contentBottom = PAGE_H - MARGIN - 22f;
        float maxBlockH = contentBottom - contentTop;

        PdfDocument doc = new PdfDocument();
        int pageNum = 1;
        PdfDocument.Page page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
        Canvas canvas = page.getCanvas();
        float y = contentTop;

        try {
            for (Bitmap bmp : blocks) {
                if (bmp == null || bmp.isRecycled()) continue;
                float scaleToPdf = (float) usableW / bmp.getWidth();
                float pdfH = bmp.getHeight() * scaleToPdf;

                if (pdfH <= maxBlockH) {
                    if (y + pdfH > contentBottom && y > contentTop + 2f) {
                        finishStyledPage(doc, page, pageNum, linePaint, subPaint);
                        pageNum++;
                        page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
                        canvas = page.getCanvas();
                        y = contentTop;
                    }
                    Rect src = new Rect(0, 0, bmp.getWidth(), bmp.getHeight());
                    RectF dst = new RectF(MARGIN, y, MARGIN + usableW, y + pdfH);
                    canvas.drawBitmap(bmp, src, dst, bmpPaint);
                    y += pdfH + 8f;
                } else {
                    // Slice oversized block across pages cleanly
                    int srcY = 0;
                    while (srcY < bmp.getHeight()) {
                        float availPdfH = contentBottom - y;
                        if (availPdfH < 40f) {
                            finishStyledPage(doc, page, pageNum, linePaint, subPaint);
                            pageNum++;
                            page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
                            canvas = page.getCanvas();
                            y = contentTop;
                            availPdfH = contentBottom - y;
                        }
                        int sliceSrcH = Math.min(bmp.getHeight() - srcY, Math.max(1, (int) Math.floor(availPdfH / scaleToPdf)));
                        float slicePdfH = sliceSrcH * scaleToPdf;
                        Rect src = new Rect(0, srcY, bmp.getWidth(), srcY + sliceSrcH);
                        RectF dst = new RectF(MARGIN, y, MARGIN + usableW, y + slicePdfH);
                        canvas.drawBitmap(bmp, src, dst, bmpPaint);
                        srcY += sliceSrcH;
                        y += slicePdfH + 6f;
                    }
                }
            }
            finishStyledPage(doc, page, pageNum, linePaint, subPaint);

            try (FileOutputStream fos = new FileOutputStream(out)) {
                doc.writeTo(fos);
            }
        } finally {
            doc.close();
            for (Bitmap b : blocks) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
        }
        return out;
    }

    private static PdfDocument.Page startStyledPage(
        PdfDocument doc, int pageNum, String title, String dateLabel,
        Paint accentPaint, Paint linePaint, TextPaint headerPaint, TextPaint subPaint
    ) {
        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create();
        PdfDocument.Page page = doc.startPage(info);
        Canvas c = page.getCanvas();
        c.drawColor(0xffffffff);
        c.drawRect(0, 0, PAGE_W, 5f, accentPaint);
        String hdr = (title == null || title.isEmpty()) ? "خروجی گفت‌وگو" : title;
        c.drawText(dateLabel, MARGIN, MARGIN + 12f, subPaint);
        float tw = headerPaint.measureText(hdr);
        c.drawText(hdr, Math.max(MARGIN, PAGE_W - MARGIN - tw), MARGIN + 13f, headerPaint);
        c.drawLine(MARGIN, MARGIN + 22f, PAGE_W - MARGIN, MARGIN + 22f, linePaint);
        return page;
    }

    private static void finishStyledPage(PdfDocument doc, PdfDocument.Page page, int pageNum, Paint linePaint, TextPaint subPaint) {
        Canvas c = page.getCanvas();
        float fy = PAGE_H - MARGIN;
        c.drawLine(MARGIN, fy - 14f, PAGE_W - MARGIN, fy - 14f, linePaint);
        String footer = "صفحه " + pageNum;
        float fw = subPaint.measureText(footer);
        c.drawText(footer, (PAGE_W - fw) / 2f, fy - 2f, subPaint);
        doc.finishPage(page);
    }

    static File exportReply(Context context, File folder, String title, String content, Typeface font) throws Exception {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IllegalStateException("Cannot create output directory");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(folder, "EAD-" + stamp + ".pdf");

        int usableWidth = PAGE_W - MARGIN * 2;
        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setTypeface(font != null ? Typeface.create(font, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        titlePaint.setTextSize(14f);
        titlePaint.setColor(TEAL);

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
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create();
            PdfDocument.Page page = doc.startPage(info);
            Canvas canvas = page.getCanvas();
            canvas.drawColor(0xffffffff);

            float y = MARGIN;
            if (pageNum == 1 && title != null && !title.isEmpty()) {
                canvas.drawText(title, MARGIN, y + 14, titlePaint);
                y += 28;
                Paint lp = new Paint();
                lp.setColor(LINE);
                lp.setStrokeWidth(1f);
                canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, lp);
                y += 14;
            }

            float maxY = PAGE_H - MARGIN;
            while (line < totalLines) {
                int lineTop = layout.getLineTop(line);
                int lineBottom = layout.getLineBottom(line);
                int lineHeight = lineBottom - lineTop;
                if (y + lineHeight > maxY && line > 0) break;
                canvas.save();
                canvas.translate(MARGIN, y - lineTop);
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
