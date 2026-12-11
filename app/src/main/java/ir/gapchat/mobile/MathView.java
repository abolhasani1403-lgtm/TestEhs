package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Renders a LaTeX formula the way the desktop client does, by typesetting it
 * with KaTeX inside a small WebView. The page reports its real height through
 * a JavaScript bridge once the formula is typeset, so the view is never
 * clipped. When the page cannot be loaded the formula falls back to a
 * readable monospace block.
 */
final class MathView {
    private static final String KATEX_VERSION = "0.16.9";
    private static final String BASE = "https://cdn.jsdelivr.net/npm/katex@" + KATEX_VERSION + "/dist/";

    private MathView() { }

    /** Bridges the KaTeX page back to Java so the view can follow the formula height. */
    private static final class Bridge {
        private final WebView web;
        private final float density;
        Bridge(WebView web, float density) { this.web = web; this.density = density; }

        @JavascriptInterface
        public void report(String value) {
            float height;
            try { height = Float.parseFloat(value); }
            catch (Exception e) { return; }
            if (height <= 4 || height > 3000) return;
            int pixels = Math.round(height * density) + Math.round(6 * density);
            web.post(() -> {
                ViewGroup.LayoutParams params = web.getLayoutParams();
                if (params != null && params.height != pixels) {
                    params.height = pixels;
                    web.setLayoutParams(params);
                }
            });
        }
    }

    static View create(Context context, String formula, boolean inline) {
        LinearLayout holder = new LinearLayout(context);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setGravity(Gravity.CENTER);
        holder.setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6));

        final WebView web = new WebView(context);
        web.getSettings().setJavaScriptEnabled(true);
        web.setBackgroundColor(0x00000000);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(true);
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setLoadWithOverviewMode(false);
        web.getSettings().setTextZoom(100);
        holder.addView(web, new LinearLayout.LayoutParams(-1, Math.round(dp(context, 26))));

        final TextView fallback = fallback(context, formula);
        fallback.setVisibility(View.GONE);
        holder.addView(fallback, new LinearLayout.LayoutParams(-1, -2));

        web.addJavascriptInterface(new Bridge(web, context.getResources().getDisplayMetrics().density), "EadMath");

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                // The KaTeX scripts run after load, so the height is polled a few times.
                for (int attempt = 0; attempt < 12; attempt++) {
                    view.postDelayed(() -> view.evaluateJavascript(
                        "(function(){var h=document.body?document.body.scrollHeight:0;"
                        + "var e=document.getElementById('formula');"
                        + "if(e){h=Math.max(h,e.getBoundingClientRect().height+8);}"
                        + "return String(h);})()", value -> {
                            try { new Bridge(view, context.getResources().getDisplayMetrics().density).report(String.valueOf(value)); }
                            catch (Exception ignored) { }
                        }), 120L * attempt);
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    view.setVisibility(View.GONE);
                    fallback.setVisibility(View.VISIBLE);
                }
            }
        });
        web.loadDataWithBaseURL(BASE, page(formula, inline), "text/html", "utf-8", null);
        return holder;
    }

    private static TextView fallback(Context context, String formula) {
        TextView view = new TextView(context);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(12);
        view.setTextColor(0xff4a3b28);
        view.setGravity(Gravity.CENTER);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setText(formula);
        return view;
    }

    private static String page(String formula, boolean inline) {
        String escaped = formula.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String script = inline
            ? "katex.render(el.textContent,el,{displayMode:false,throwOnError:false});"
            : "renderMathInElement(el,{delimiters:[{left:'$$',right:'$$',display:true},{left:'\\[',right:'\\]',display:true}],throwOnError:false});";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            + "<link rel=\"stylesheet\" href=\"" + BASE + "katex.min.css\">"
            + "<script defer src=\"" + BASE + "katex.min.js\"></script>"
            + "<script defer src=\"" + BASE + "contrib/auto-render.min.js\"></script>"
            + "</head><body style=\"margin:0;padding:0;background:transparent;overflow-x:auto;\">"
            + "<div id=\"formula\" style=\"font-size:16px;line-height:1.7;white-space:nowrap;\">" + escaped + "</div>"
            + "<script>window.addEventListener('load',function(){"
            + "var el=document.getElementById('formula');"
            + "try{" + script + "}catch(e){}"
            + "setTimeout(function(){"
            + "var h=document.body?document.body.scrollHeight:0;"
            + "var box=el.getBoundingClientRect();"
            + "if(box&&box.height>h-2){h=box.height+6;}"
            + "if(window.EadMath){EadMath.report(String(h));}"
            + "},80);"
            + "});</script></body></html>";
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
