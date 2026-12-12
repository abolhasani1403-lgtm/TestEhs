package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Draws the "gap-chart" block on a clean white background: bar or line chart
 * with accurate Y-axis scaling, value labels, and crisp gridlines.
 */
final class ChartView extends View {
    private String kind = "bar";
    private String title = "";
    private final java.util.List<String> labels = new java.util.ArrayList<>();
    private final java.util.List<Double> values = new java.util.ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private static final int[] BAR_COLORS = {
        0xff236b9c, 0xff245944, 0xff2b7a78, 0xff3a86a8, 0xff1f5673,
        0xff2e7d5b, 0xff457b9d, 0xff2a6f97, 0xff386641, 0xff1d3557
    };

    ChartView(Context context) { super(context); prepare(); }
    ChartView(Context context, AttributeSet attrs) { super(context, attrs); prepare(); }

    private void prepare() {
        text.setColor(Color.parseColor("#627786"));
        text.setTextSize(dp(10));
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }

    /** Parses the chart specification; returns false when the block is not a valid chart. */
    boolean load(String source) {
        try {
            if (source == null || source.length() > 4096) return false;
            JSONObject data = new JSONObject(source);
            kind = data.optString("type", "bar").trim().toLowerCase(java.util.Locale.ROOT);
            title = data.optString("title", "");
            JSONArray rawLabels = data.optJSONArray("labels");
            JSONArray rawValues = data.optJSONArray("values");
            if (!("bar".equals(kind) || "line".equals(kind))) return false;
            if (rawLabels == null || rawValues == null) return false;
            if (rawLabels.length() < 2 || rawLabels.length() != rawValues.length() || rawLabels.length() > 10) return false;
            labels.clear();
            values.clear();
            for (int i = 0; i < rawLabels.length(); i++) {
                String label = rawLabels.optString(i, "");
                if (label.isEmpty() || label.length() > 32) return false;
                double value = rawValues.optDouble(i, Double.NaN);
                if (Double.isNaN(value) || Double.isInfinite(value) || Math.abs(value) > 1e100) return false;
                labels.add(label);
                values.add(value);
            }
            setContentDescription(title);
            invalidate();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.WHITE);
        if (labels.isEmpty() || values.isEmpty()) return;

        float width = getWidth();
        float height = getHeight();
        float titleHeight = title.isEmpty() ? dp(6) : dp(28);
        if (!title.isEmpty()) {
            text.setColor(Color.parseColor("#172536"));
            text.setTextSize(dp(13));
            text.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(title, width / 2f, dp(18), text);
            text.setTextAlign(Paint.Align.LEFT);
        }

        double low = 0, high = 0;
        for (double value : values) {
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        if (high == low) high = low + 1;
        final double span = high - low;

        text.setTextSize(dp(9.5f));
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        float maxYLabelWidth = dp(24);
        for (int i = 0; i < 5; i++) {
            double v = low + span * i / 4.0;
            maxYLabelWidth = Math.max(maxYLabelWidth, text.measureText(format(v)));
        }

        float left = maxYLabelWidth + dp(10);
        float right = width - dp(10);
        float top = titleHeight + dp(14);
        float bottom = height - dp(22);
        if (right <= left || bottom <= top) return;

        float step = (right - left) / labels.size();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));

        for (int i = 0; i < 5; i++) {
            double value = low + span * i / 4.0;
            float y = (float) (bottom - (value - low) * (bottom - top) / span);
            paint.setColor(Color.parseColor("#e3ecef"));
            canvas.drawLine(left, y, right, y, paint);
            text.setColor(Color.parseColor("#4a6070"));
            text.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(format(value), left - dp(5), y + dp(3), text);
        }

        paint.setColor(Color.parseColor("#8fa3b0"));
        float zero = (float) (bottom - (0 - low) * (bottom - top) / span);
        canvas.drawLine(left, zero, right, zero, paint);

        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < labels.size(); i++) {
            float x = left + (i + 0.5f) * step;
            double value = values.get(i);
            float y = (float) (bottom - (value - low) * (bottom - top) / span);

            text.setColor(Color.parseColor("#253c4e"));
            text.setTextSize(dp(9.5f));
            canvas.drawText(labels.get(i), x, bottom + dp(14), text);

            if ("bar".equals(kind)) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(BAR_COLORS[i % BAR_COLORS.length]);
                float halfW = Math.min(step * 0.30f, dp(20));
                float rTop = Math.min(zero, y);
                float rBottom = Math.max(zero, y);
                barRect.set(x - halfW, rTop, x + halfW, rBottom);
                canvas.drawRoundRect(barRect, dp(4), dp(4), paint);

                text.setColor(Color.parseColor("#172536"));
                text.setTextSize(dp(9));
                float labelY = value >= 0 ? Math.max(dp(10), rTop - dp(4)) : Math.min(bottom - dp(2), rBottom + dp(10));
                canvas.drawText(format(value), x, labelY, text);
            } else {
                paint.setColor(Color.parseColor("#236b9c"));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.2f));
                if (i > 0) {
                    float previousX = left + (i - 0.5f) * step;
                    double previousValue = values.get(i - 1);
                    float previousY = (float) (bottom - (previousValue - low) * (bottom - top) / span);
                    canvas.drawLine(previousX, previousY, x, y, paint);
                }
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(x, y, dp(3.5f), paint);

                text.setColor(Color.parseColor("#172536"));
                text.setTextSize(dp(9));
                canvas.drawText(format(value), x, Math.max(dp(10), y - dp(6)), text);
            }
        }
        text.setTextAlign(Paint.Align.LEFT);
    }

    private static String format(double value) {
        if (Math.abs(value) < 1e-9) return "0";
        if (value == Math.rint(value) && Math.abs(value) < 1e9) return String.valueOf((long) value);
        return String.format(java.util.Locale.ROOT, "%.3g", value);
    }
}
