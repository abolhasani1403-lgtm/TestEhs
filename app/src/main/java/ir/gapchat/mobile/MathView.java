package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Renders a LaTeX formula the way the desktop client does, by typesetting it
 * with KaTeX inside a small WebView. When the page cannot be loaded the
 * formula falls back to a readable monospace block.
 */
final class MathView {
    private static final String KATEX_VERSION = "0.16.9";
    private static final String BASE = "https://cdn.jsdelivr.net/npm/katex@" + KATEX_VERSION + "/dist/";

    private MathView() { }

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
        holder.addView(web, new LinearLayout.LayoutParams(-1, dp(context, 52)));

        final TextView fallback = fallback(context, formula, inline);
        fallback.setVisibility(View.GONE);
        holder.addView(fallback, new LinearLayout.LayoutParams(-1, -2));

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript("document.body.scrollHeight", value -> {
                    try {
                        int height = (int) Math.ceil(Double.parseDouble(String.valueOf(value)));
                        if (height > 8 && height < 1200) {
                            ViewGroup.LayoutParams params = web.getLayoutParams();
                            params.height = height;
                            web.setLayoutParams(params);
                            web.setVisibility(View.VISIBLE);
                            fallback.setVisibility(View.GONE);
                        }
                    } catch (Exception ignored) { }
                });
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    web.setVisibility(View.GONE);
                    fallback.setVisibility(View.VISIBLE);
                }
            }
        });
        web.loadDataWithBaseURL(BASE, page(formula, inline), "text/html", "utf-8", null);
        return holder;
    }

    private static TextView fallback(Context context, String formula, boolean inline) {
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
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            + "<link rel=\"stylesheet\" href=\"" + BASE + "katex.min.css\">"
            + "<script defer src=\"" + BASE + "katex.min.js\"></script>"
            + "<script defer src=\"" + BASE + "contrib/auto-render.min.js\"></script>"
            + "</head><body style=\"margin:0;background:transparent;\">"
            + "<div id=\"formula\" style=\"font-size:16px;line-height:1.6;white-space:nowrap;\">" + escaped + "</div>"
            + "<script>window.addEventListener('load',function(){"
            + "var el=document.getElementById('formula');"
            + "try{" + script + "}catch(e){}"
            + "});</script></body></html>";
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
