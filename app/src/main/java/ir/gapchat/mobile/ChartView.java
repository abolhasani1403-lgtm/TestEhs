package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Draws the desktop "gap-chart" block: a bar or line chart with the same
 * colours and axis treatment, rendered straight on the canvas.
 */
final class ChartView extends View {
    private String kind = "bar";
    private String title = "";
    private final java.util.List<String> labels = new java.util.ArrayList<>();
    private final java.util.List<Double> values = new java.util.ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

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
            kind = data.optString("type", "bar");
            title = data.optString("title", "");
            JSONArray rawLabels = data.optJSONArray("labels");
            JSONArray rawValues = data.optJSONArray("values");
            if (!("bar".equals(kind) || "line".equals(kind))) return false;
            if (rawLabels == null || rawValues == null) return false;
            if (rawLabels.length() < 2 || rawLabels.length() != rawValues.length() || rawLabels.length() > 10) return false;
            labels.clear(); values.clear();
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
        float width = getWidth();
        float height = getHeight();
        float titleHeight = dp(26);
        if (!title.isEmpty()) {
            text.setColor(Color.parseColor("#172536"));
            text.setTextSize(dp(13));
            text.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(title, width / 2, dp(16), text);
            text.setTextAlign(Paint.Align.LEFT);
        }
        float left = dp(34), right = width - dp(8), top = titleHeight + dp(4), bottom = height - dp(18);
        double magnitude = 1;
        for (double value : values) magnitude = Math.max(magnitude, Math.abs(value));
        double low = 0, high = 0;
        for (double value : values) { low = Math.min(low, value); high = Math.max(high, value); }
        if (high == low) high = low + 1;
        final double span = high - low;
        float step = (right - left) / labels.size();
        paint.setStrokeWidth(dp(1));
        for (int i = 0; i < 5; i++) {
            double value = low + span * i / 4;
            float y = (float) (bottom - (value - low) * (bottom - top) / span);
            paint.setColor(Color.parseColor("#dce6eb"));
            canvas.drawLine(left, y, right, y, paint);
            text.setColor(Color.parseColor("#253c4e"));
            text.setTextSize(dp(9));
            text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            canvas.drawText(format(value * magnitude), dp(2), y + dp(3), text);
        }
        paint.setColor(Color.parseColor("#627786"));
        float zero = (float) (bottom - (0 - low) * (bottom - top) / span);
        canvas.drawLine(left, zero, right, zero, paint);
        text.setTextSize(dp(9));
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < labels.size(); i++) {
            float x = left + (i + 0.5f) * step;
            double value = values.get(i);
            float y = (float) (bottom - (value - low) * (bottom - top) / span);
            text.setColor(Color.parseColor("#253c4e"));
            canvas.drawText(labels.get(i), x, bottom + dp(12), text);
            if ("bar".equals(kind)) {
                paint.setColor(Color.parseColor("#236b9c"));
                canvas.drawRect(x - step * 0.28f, Math.min(zero, y), x + step * 0.28f, Math.max(zero, y), paint);
            } else {
                paint.setColor(Color.parseColor("#236b9c"));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                if (i > 0) {
                    float previousX = left + (i - 0.5f) * step;
                    double previousValue = values.get(i - 1);
                    float previousY = (float) (bottom - (previousValue - low) * (bottom - top) / span);
                    canvas.drawLine(previousX, previousY, x, y, paint);
                }
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(x, y, dp(3), paint);
            }
        }
        text.setTextAlign(Paint.Align.LEFT);
    }

    private static String format(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e9) return String.valueOf((long) value);
        return String.format(java.util.Locale.ROOT, "%.3g", value);
    }
}
