package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Draws "gap-chart" blocks on a crisp white background:
 * - "bar": rounded-top bar chart with value labels
 * - "line": smooth Catmull-Rom spline curve (supports up to 200 points)
 * - "curve" / "function": continuous mathematical curve y = f(x) sampled at 120 points
 */
final class ChartView extends View {
    private String kind = "bar";
    private String title = "";
    private final java.util.List<String> labels = new java.util.ArrayList<>();
    private final java.util.List<Double> values = new java.util.ArrayList<>();
    private final java.util.List<Double> xs = new java.util.ArrayList<>();
    private boolean continuousX = false;
    private double xMin = 0, xMax = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final Path curvePath = new Path();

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

    boolean load(String source) {
        try {
            if (source == null || source.length() > 16384) return false;
            JSONObject data = new JSONObject(source);
            kind = data.optString("type", "bar").trim().toLowerCase(java.util.Locale.ROOT);
            title = data.optString("title", "");
            labels.clear();
            values.clear();
            xs.clear();
            continuousX = false;

            if ("curve".equals(kind) || "function".equals(kind)) {
                String expr = data.optString("expr", "").trim();
                if (!expr.isEmpty()) {
                    double min = data.optDouble("xmin", -5);
                    double max = data.optDouble("xmax", 5);
                    if (Double.isNaN(min) || Double.isNaN(max) || max <= min) return false;
                    xMin = min;
                    xMax = max;
                    continuousX = true;
                    int samples = 120;
                    for (int i = 0; i <= samples; i++) {
                        double x = min + (max - min) * i / (double) samples;
                        double y = evalExpr(expr, x);
                        xs.add(x);
                        values.add(y);
                    }
                    boolean anyFinite = false;
                    for (double v : values) if (!Double.isNaN(v) && !Double.isInfinite(v)) { anyFinite = true; break; }
                    if (!anyFinite) return false;
                    setContentDescription(title);
                    invalidate();
                    return true;
                }
                kind = "line";
            }

            if (!("bar".equals(kind) || "line".equals(kind))) return false;
            JSONArray rawLabels = data.optJSONArray("labels");
            JSONArray rawValues = data.optJSONArray("values");
            if (rawLabels == null || rawValues == null) return false;
            if (rawLabels.length() < 2 || rawLabels.length() != rawValues.length() || rawLabels.length() > 200) return false;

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
        if (values.isEmpty()) return;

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

        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (double value : values) {
            if (Double.isNaN(value) || Double.isInfinite(value)) continue;
            low = Math.min(low, value);
            high = Math.max(high, value);
        }
        if (low == Double.POSITIVE_INFINITY) return;
        if (!continuousX) {
            low = Math.min(low, 0);
            high = Math.max(high, 0);
        }
        if (high == low) { low -= 1; high += 1; }
        final double span = high - low;

        text.setTextSize(dp(9.5f));
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        float maxYLabelWidth = dp(24);
        for (int i = 0; i < 5; i++) {
            double v = low + span * i / 4.0;
            maxYLabelWidth = Math.max(maxYLabelWidth, text.measureText(format(v)));
        }

        float left = maxYLabelWidth + dp(10);
        float right = width - dp(12);
        float top = titleHeight + dp(14);
        float bottom = height - dp(22);
        if (right <= left || bottom <= top) return;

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

        if (low <= 0 && high >= 0) {
            paint.setColor(Color.parseColor("#8fa3b0"));
            float zeroY = (float) (bottom - (0 - low) * (bottom - top) / span);
            canvas.drawLine(left, zeroY, right, zeroY, paint);
        }

        if (continuousX) {
            drawContinuousCurve(canvas, left, right, top, bottom, low, span);
            text.setTextAlign(Paint.Align.LEFT);
            return;
        }

        int n = labels.size();
        float step = (right - left) / n;
        int labelStride = n <= 8 ? 1 : (int) Math.ceil(n / 6.0);

        if ("bar".equals(kind)) {
            float zero = (float) (bottom - (0 - low) * (bottom - top) / span);
            text.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                float x = left + (i + 0.5f) * step;
                double value = values.get(i);
                float y = (float) (bottom - (value - low) * (bottom - top) / span);
                if (i % labelStride == 0) {
                    text.setColor(Color.parseColor("#253c4e"));
                    text.setTextSize(dp(9.5f));
                    canvas.drawText(labels.get(i), x, bottom + dp(14), text);
                }
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(BAR_COLORS[i % BAR_COLORS.length]);
                float halfW = Math.min(step * 0.30f, dp(20));
                float rTop = Math.min(zero, y);
                float rBottom = Math.max(zero, y);
                barRect.set(x - halfW, rTop, x + halfW, rBottom);
                canvas.drawRoundRect(barRect, dp(4), dp(4), paint);

                if (n <= 10) {
                    text.setColor(Color.parseColor("#172536"));
                    text.setTextSize(dp(9));
                    float labelY = value >= 0 ? Math.max(dp(10), rTop - dp(4)) : Math.min(bottom - dp(2), rBottom + dp(10));
                    canvas.drawText(format(value), x, labelY, text);
                }
            }
        } else {
            float[] px = new float[n];
            float[] py = new float[n];
            for (int i = 0; i < n; i++) {
                px[i] = left + (n == 1 ? (right - left) / 2f : i * (right - left) / (n - 1f));
                py[i] = (float) (bottom - (values.get(i) - low) * (bottom - top) / span);
            }
            drawSmoothSpline(canvas, px, py, n, top, bottom);

            text.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                if (i % labelStride == 0 || i == n - 1) {
                    text.setColor(Color.parseColor("#253c4e"));
                    text.setTextSize(dp(9.5f));
                    canvas.drawText(labels.get(i), px[i], bottom + dp(14), text);
                }
                if (n <= 12) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.parseColor("#236b9c"));
                    canvas.drawCircle(px[i], py[i], dp(3.5f), paint);
                    if (n <= 8) {
                        text.setColor(Color.parseColor("#172536"));
                        text.setTextSize(dp(9));
                        canvas.drawText(format(values.get(i)), px[i], Math.max(dp(10), py[i] - dp(6)), text);
                    }
                }
            }
        }
        text.setTextAlign(Paint.Align.LEFT);
    }

    private void drawSmoothSpline(Canvas canvas, float[] px, float[] py, int n, float top, float bottom) {
        curvePath.reset();
        curvePath.moveTo(px[0], py[0]);
        if (n == 2) {
            curvePath.lineTo(px[1], py[1]);
        } else {
            for (int i = 0; i < n - 1; i++) {
                float x0 = px[Math.max(0, i - 1)], y0 = py[Math.max(0, i - 1)];
                float x1 = px[i], y1 = py[i];
                float x2 = px[i + 1], y2 = py[i + 1];
                float x3 = px[Math.min(n - 1, i + 2)], y3 = py[Math.min(n - 1, i + 2)];
                float c1x = x1 + (x2 - x0) / 6f;
                float c1y = clamp(y1 + (y2 - y0) / 6f, top - dp(6), bottom + dp(6));
                float c2x = x2 - (x3 - x1) / 6f;
                float c2y = clamp(y2 - (y3 - y1) / 6f, top - dp(6), bottom + dp(6));
                curvePath.cubicTo(c1x, c1y, c2x, c2y, x2, y2);
            }
        }
        paint.setColor(Color.parseColor("#236b9c"));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(curvePath, paint);
    }

    private void drawContinuousCurve(Canvas canvas, float left, float right, float top, float bottom, double low, double span) {
        if (xMin <= 0 && xMax >= 0) {
            float zeroX = (float) (left + (0 - xMin) * (right - left) / (xMax - xMin));
            paint.setColor(Color.parseColor("#8fa3b0"));
            paint.setStrokeWidth(dp(1));
            canvas.drawLine(zeroX, top, zeroX, bottom, paint);
        }

        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(Color.parseColor("#253c4e"));
        text.setTextSize(dp(9.5f));
        for (int i = 0; i <= 4; i++) {
            double xv = xMin + (xMax - xMin) * i / 4.0;
            float x = left + (right - left) * i / 4f;
            canvas.drawText(format(xv), x, bottom + dp(14), text);
        }

        curvePath.reset();
        boolean started = false;
        for (int i = 0; i < xs.size(); i++) {
            double v = values.get(i);
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                started = false;
                continue;
            }
            float x = (float) (left + (xs.get(i) - xMin) * (right - left) / (xMax - xMin));
            float y = (float) (bottom - (v - low) * (bottom - top) / span);
            if (!started) {
                curvePath.moveTo(x, y);
                started = true;
            } else {
                curvePath.lineTo(x, y);
            }
        }
        paint.setColor(Color.parseColor("#236b9c"));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(curvePath, paint);
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private static String format(double value) {
        if (Math.abs(value) < 1e-9) return "0";
        if (value == Math.rint(value) && Math.abs(value) < 1e9) return String.valueOf((long) value);
        return String.format(java.util.Locale.ROOT, "%.3g", value);
    }

    // --------------------------------------------------------- math expr eval

    private static double evalExpr(String raw, double xVal) {
        String s = preprocess(raw);
        Parser p = new Parser(s, xVal);
        double res = p.parseExpression();
        return p.pos < p.s.length() ? Double.NaN : res;
    }

    private static String preprocess(String raw) {
        String s = raw.replaceAll("\\s+", "")
            .replace("²", "^2").replace("³", "^3")
            .replace("×", "*").replace("÷", "/").replace("−", "-");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (i > 0) {
                char prev = s.charAt(i - 1);
                boolean prevVal = Character.isDigit(prev) || prev == ')' || prev == 'x' || prev == 'X';
                boolean currStart = c == '(' || c == 'x' || c == 'X' || Character.isLetter(c);
                if (prevVal && currStart && !(Character.isLetter(prev) && Character.isLetter(c))) {
                    out.append('*');
                } else if (prev == ')' && Character.isDigit(c)) {
                    out.append('*');
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static final class Parser {
        final String s;
        final double x;
        int pos;
        Parser(String s, double x) { this.s = s; this.x = x; }

        double parseExpression() {
            double v = parseTerm();
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == '+') { pos++; v += parseTerm(); }
                else if (c == '-') { pos++; v -= parseTerm(); }
                else break;
            }
            return v;
        }

        double parseTerm() {
            double v = parseUnary();
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == '*') { pos++; v *= parseUnary(); }
                else if (c == '/') { pos++; double d = parseUnary(); v = d == 0 ? Double.NaN : v / d; }
                else break;
            }
            return v;
        }

        double parseUnary() {
            if (pos < s.length() && s.charAt(pos) == '+') { pos++; return parseUnary(); }
            if (pos < s.length() && s.charAt(pos) == '-') { pos++; return -parseUnary(); }
            return parsePower();
        }

        double parsePower() {
            double v = parsePrimary();
            if (pos < s.length() && s.charAt(pos) == '^') {
                pos++;
                v = Math.pow(v, parseUnary());
            }
            return v;
        }

        double parsePrimary() {
            if (pos >= s.length()) return Double.NaN;
            char c = s.charAt(pos);
            if (c == '(') {
                pos++;
                double v = parseExpression();
                if (pos < s.length() && s.charAt(pos) == ')') pos++;
                return v;
            }
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
                return Double.parseDouble(s.substring(start, pos));
            }
            if (Character.isLetter(c)) {
                int start = pos;
                while (pos < s.length() && Character.isLetter(s.charAt(pos))) pos++;
                String name = s.substring(start, pos).toLowerCase(java.util.Locale.ROOT);
                if ("x".equals(name)) return x;
                if ("pi".equals(name)) return Math.PI;
                if ("e".equals(name)) return Math.E;
                if (pos < s.length() && s.charAt(pos) == '(') {
                    pos++;
                    double arg = parseExpression();
                    if (pos < s.length() && s.charAt(pos) == ')') pos++;
                    switch (name) {
                        case "sin": return Math.sin(arg);
                        case "cos": return Math.cos(arg);
                        case "tan": return Math.tan(arg);
                        case "sqrt": return Math.sqrt(arg);
                        case "abs": return Math.abs(arg);
                        case "ln": return Math.log(arg);
                        case "log": return Math.log10(arg);
                        case "exp": return Math.exp(arg);
                        default: return Double.NaN;
                    }
                }
            }
            return Double.NaN;
        }
    }
}
