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
import android.widget.ImageView;
import android.widget.TableLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Generates compact, styled multi-page A4 PDF documents from rendered chat replies:
 * text blocks render as crisp 10.2pt vector text across full A4 width (1-2 pages),
 * while charts, tables, images, and LaTeX MathView formulas render as balanced bitmaps.
 */
final class PdfExporter {
    private static final int PAGE_W = 595;  // A4 width in pt
    private static final int PAGE_H = 842;  // A4 height in pt
    private static final int MARGIN = 36;
    private static final int TEAL = 0xff1f5c48;
    private static final int MUTED = 0xff5e7167;
    private static final int LINE = 0xffd2ddd7;

    static final class PdfItem {
        final String text;
        final boolean heading;
        final Bitmap bitmap;
        final float maxWidthFraction;
        final float maxPtPerDp;

        PdfItem(String text, boolean heading) {
            this.text = text;
            this.heading = heading;
            this.bitmap = null;
            this.maxWidthFraction = 1f;
            this.maxPtPerDp = 1f;
        }

        PdfItem(Bitmap bitmap, float maxWidthFraction, float maxPtPerDp) {
            this.text = null;
            this.heading = false;
            this.bitmap = bitmap;
            this.maxWidthFraction = maxWidthFraction;
            this.maxPtPerDp = maxPtPerDp;
        }
    }

    private PdfExporter() { }

    /** Must be called on UI thread to extract text blocks and snapshot visual blocks (MathView, ChartView, TableLayout). */
    static List<PdfItem> captureItems(View bodyView, float density) {
        List<PdfItem> items = new ArrayList<>();
        if (bodyView == null) return items;
        collectItems(bodyView, density, items);
        return items;
    }

    private static void collectItems(View v, float density, List<PdfItem> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof android.webkit.WebView) {
            Bitmap bmp = snapshotView(v);
            if (bmp != null) out.add(new PdfItem(bmp, 0.72f, 0.75f / Math.max(1f, density)));
            return;
        }
        if (v instanceof ChartView || v instanceof TableLayout || v instanceof ImageView) {
            Bitmap bmp = snapshotView(v);
            if (bmp != null) out.add(new PdfItem(bmp, 0.94f, 0.95f / Math.max(1f, density)));
            return;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            String txt = cs == null ? "" : cs.toString().trim();
            if (!txt.isEmpty()) {
                boolean isHeading = ((TextView) v).getTextSize() >= 16f * density;
                out.add(new PdfItem(txt, isHeading));
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            // If a container has nested visual widgets, recurse so text stays vector & visuals stay crisp
            if (containsVisual(g)) {
                for (int i = 0; i < g.getChildCount(); i++) {
                    collectItems(g.getChildAt(i), density, out);
                }
            } else {
                for (int i = 0; i < g.getChildCount(); i++) {
                    collectItems(g.getChildAt(i), density, out);
                }
            }
        }
    }

    private static boolean containsVisual(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof android.webkit.WebView || c instanceof ChartView || c instanceof TableLayout || c instanceof ImageView) return true;
            if (c instanceof ViewGroup && containsVisual((ViewGroup) c)) return true;
        }
        return false;
    }

    private static Bitmap snapshotView(View v) {
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) return null;
        float scale = w <= 900 ? 2f : 1.5f;
        int bw = Math.max(1, Math.round(w * scale));
        int bh = Math.max(1, Math.round(h * scale));
        if (bh > 5000) {
            scale = 5000f / h;
            bw = Math.max(1, Math.round(w * scale));
            bh = 5000;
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

    /** Builds a compact, styled multi-page A4 PDF from captured items (safe on background thread). */
    static File exportItems(File folder, String title, List<PdfItem> items, Typeface font) throws Exception {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IllegalStateException("Cannot create output directory");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(folder, "EAD-" + stamp + ".pdf");
        String dateLabel = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(new Date());

        TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        headerPaint.setTypeface(font != null ? Typeface.create(font, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        headerPaint.setTextSize(12f);
        headerPaint.setColor(TEAL);

        TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(font != null ? font : Typeface.DEFAULT);
        subPaint.setTextSize(9f);
        subPaint.setColor(MUTED);

        TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyPaint.setTypeface(font != null ? font : Typeface.DEFAULT);
        bodyPaint.setTextSize(10.2f);
        bodyPaint.setColor(0xff1b2420);

        TextPaint hPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        hPaint.setTypeface(font != null ? Typeface.create(font, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
        hPaint.setTextSize(12.0f);
        hPaint.setColor(0xff143d30);

        Paint accentPaint = new Paint();
        accentPaint.setColor(TEAL);

        Paint linePaint = new Paint();
        linePaint.setColor(LINE);
        linePaint.setStrokeWidth(0.9f);

        Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        int usableW = PAGE_W - MARGIN * 2;
        float contentTop = MARGIN + 30f;
        float contentBottom = PAGE_H - MARGIN - 20f;
        float maxBlockH = contentBottom - contentTop;

        PdfDocument doc = new PdfDocument();
        int pageNum = 1;
        PdfDocument.Page page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
        Canvas canvas = page.getCanvas();
        float y = contentTop;

        try {
            for (PdfItem item : items) {
                if (item.text != null) {
                    TextPaint tp = item.heading ? hPaint : bodyPaint;
                    StaticLayout layout = StaticLayout.Builder
                        .obtain(item.text, 0, item.text.length(), tp, usableW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(2.5f, 1.15f)
                        .setIncludePad(false)
                        .build();
                    for (int line = 0; line < layout.getLineCount(); line++) {
                        int top = layout.getLineTop(line);
                        int bot = layout.getLineBottom(line);
                        int lh = bot - top;
                        if (y + lh > contentBottom && y > contentTop + 2f) {
                            finishStyledPage(doc, page, pageNum, linePaint, subPaint);
                            pageNum++;
                            page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
                            canvas = page.getCanvas();
                            y = contentTop;
                        }
                        canvas.save();
                        canvas.translate(MARGIN, y - top);
                        canvas.clipRect(0, top, usableW, bot);
                        layout.draw(canvas);
                        canvas.restore();
                        y += lh;
                    }
                    y += item.heading ? 6f : 5f;
                } else if (item.bitmap != null && !item.bitmap.isRecycled()) {
                    Bitmap bmp = item.bitmap;
                    float maxW = usableW * item.maxWidthFraction;
                    // Scale down from captured bitmap (~2x screen px) to realistic A4 point size
                    float naturalW = bmp.getWidth() * 0.5f * item.maxPtPerDp;
                    float targetW = Math.min(maxW, Math.max(usableW * 0.45f, naturalW));
                    float scaleToPdf = targetW / bmp.getWidth();
                    float pdfH = bmp.getHeight() * scaleToPdf;
                    float left = MARGIN + (usableW - targetW) / 2f;

                    if (pdfH <= maxBlockH) {
                        if (y + pdfH > contentBottom && y > contentTop + 2f) {
                            finishStyledPage(doc, page, pageNum, linePaint, subPaint);
                            pageNum++;
                            page = startStyledPage(doc, pageNum, title, dateLabel, accentPaint, linePaint, headerPaint, subPaint);
                            canvas = page.getCanvas();
                            y = contentTop;
                        }
                        Rect src = new Rect(0, 0, bmp.getWidth(), bmp.getHeight());
                        RectF dst = new RectF(left, y, left + targetW, y + pdfH);
                        canvas.drawBitmap(bmp, src, dst, bmpPaint);
                        y += pdfH + 7f;
                    } else {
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
                            RectF dst = new RectF(left, y, left + targetW, y + slicePdfH);
                            canvas.drawBitmap(bmp, src, dst, bmpPaint);
                            srcY += sliceSrcH;
                            y += slicePdfH + 5f;
                        }
                    }
                }
            }
            finishStyledPage(doc, page, pageNum, linePaint, subPaint);

            try (FileOutputStream fos = new FileOutputStream(out)) {
                doc.writeTo(fos);
            }
        } finally {
            doc.close();
            for (PdfItem it : items) {
                if (it.bitmap != null && !it.bitmap.isRecycled()) it.bitmap.recycle();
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
        c.drawRect(0, 0, PAGE_W, 4f, accentPaint);
        String hdr = (title == null || title.isEmpty()) ? "خروجی گفت‌وگو" : title;
        c.drawText(dateLabel, MARGIN, MARGIN + 10f, subPaint);
        float tw = headerPaint.measureText(hdr);
        c.drawText(hdr, Math.max(MARGIN, PAGE_W - MARGIN - tw), MARGIN + 11f, headerPaint);
        c.drawLine(MARGIN, MARGIN + 19f, PAGE_W - MARGIN, MARGIN + 19f, linePaint);
        return page;
    }

    private static void finishStyledPage(PdfDocument doc, PdfDocument.Page page, int pageNum, Paint linePaint, TextPaint subPaint) {
        Canvas c = page.getCanvas();
        float fy = PAGE_H - MARGIN;
        c.drawLine(MARGIN, fy - 13f, PAGE_W - MARGIN, fy - 13f, linePaint);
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
        titlePaint.setTextSize(13f);
        titlePaint.setColor(TEAL);

        TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyPaint.setTypeface(font != null ? font : Typeface.DEFAULT);
        bodyPaint.setTextSize(10.2f);
        bodyPaint.setColor(0xff1b2420);

        String cleanBody = Markdown.plain(content == null ? "" : content);
        StaticLayout layout = StaticLayout.Builder
            .obtain(cleanBody, 0, cleanBody.length(), bodyPaint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2.5f, 1.15f)
            .setIncludePad(false)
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
                canvas.drawText(title, MARGIN, y + 12, titlePaint);
                y += 24;
                Paint lp = new Paint();
                lp.setColor(LINE);
                lp.setStrokeWidth(1f);
                canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, lp);
                y += 12;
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
