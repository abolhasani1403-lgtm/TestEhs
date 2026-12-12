package ir.gapchat.mobile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

/**
 * Lightweight client-side web search via DuckDuckGo HTML so any text model
 * can answer with up-to-date web results without extra API keys.
 */
final class WebSearch {
    private static final Pattern RESULT_LINK = Pattern.compile(
        "(?is)<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>");
    private static final Pattern RESULT_SNIPPET = Pattern.compile(
        "(?is)<(?:a|div)[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|div)>");
    private static final Pattern TAGS = Pattern.compile("<[^>]+>");

    private WebSearch() { }

    static String search(String query) {
        if (query == null || query.trim().isEmpty()) return "";
        HttpsURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(query.trim(), "UTF-8");
            URL url = new URL("https://html.duckduckgo.com/html/?q=" + encoded);
            conn = (HttpsURLConnection) url.openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(12_000);
            conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept-Language", "fa,en;q=0.9");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return "";
            String html;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1 && out.size() < 512 * 1024) {
                    out.write(buf, 0, n);
                }
                html = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            List<String> links = new ArrayList<>();
            List<String> titles = new ArrayList<>();
            Matcher mLink = RESULT_LINK.matcher(html);
            while (mLink.find() && links.size() < 5) {
                links.add(unwrapUrl(clean(mLink.group(1))));
                titles.add(clean(mLink.group(2)));
            }
            if (links.isEmpty()) return "";
            List<String> snippets = new ArrayList<>();
            Matcher mSnip = RESULT_SNIPPET.matcher(html);
            while (mSnip.find() && snippets.size() < links.size()) {
                snippets.add(clean(mSnip.group(1)));
            }
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            StringBuilder sb = new StringBuilder();
            sb.append("Live Web Search Results (Date: ").append(today).append("):\n");
            sb.append("Use these results to answer accurately and cite relevant URLs as Markdown links.\n\n");
            for (int i = 0; i < links.size(); i++) {
                sb.append(i + 1).append(". ").append(titles.get(i)).append("\n");
                sb.append("URL: ").append(links.get(i)).append("\n");
                if (i < snippets.size() && !snippets.get(i).isEmpty()) {
                    sb.append("Snippet: ").append(snippets.get(i)).append("\n");
                }
                sb.append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String unwrapUrl(String raw) {
        try {
            int idx = raw.indexOf("uddg=");
            if (idx >= 0) {
                int end = raw.indexOf('&', idx + 5);
                String part = end > 0 ? raw.substring(idx + 5, end) : raw.substring(idx + 5);
                return URLDecoder.decode(part, "UTF-8");
            }
        } catch (Exception ignored) { }
        return raw;
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String s = TAGS.matcher(raw).replaceAll(" ");
        s = s.replace("&amp;", "&")
             .replace("&lt;", "<")
             .replace("&gt;", ">")
             .replace("&quot;", "\"")
             .replace("&#39;", "'")
             .replace("&nbsp;", " ");
        return s.replaceAll("\\s+", " ").trim();
    }
}
