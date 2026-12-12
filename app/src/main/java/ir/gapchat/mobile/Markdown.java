package ir.gapchat.mobile;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small Markdown to HTML converter for transcript bubbles: headings, bold,
 * italics, inline and fenced code, quotes, clickable links (Markdown & bare URLs), and images.
 */
final class Markdown {
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})[ \\t]+(.{1,140}?)\\s*#*\\s*$");
    private static final Pattern FENCE = Pattern.compile("(?m)^[\\t ]*```([a-zA-Z0-9_-]*)[ \\t]*\\n([\\s\\S]*?)^[\\t ]*```[ \\t]*$");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`\\n]*)`");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*\\n]+)\\*\\*");
    private static final Pattern ITALIC = Pattern.compile("(?<![*\\w])\\*([^*\\n]+)\\*");
    private static final Pattern IMAGE = Pattern.compile("!\\[[^\\]\\n]*\\]\\((<?(?:https?://|data:image/)[^\\s)>]+>?(?:\\s+\"[^\"\\n]*\")?)\\)");
    private static final Pattern LINK = Pattern.compile("(?<!!)\\[([^\\]\\n]+)\\]\\((https?://[^\\s)]+)\\)");
    private static final Pattern BARE_URL = Pattern.compile("(?<!href=\")(?<!src=\")(https?://[^\\s<>\")\\]]+)");

    static String toHtml(String source) {
        if (source == null || source.isEmpty()) return "";
        String text = source.replace("\r\n", "\n");
        StringBuilder out = new StringBuilder();
        Matcher fence = FENCE.matcher(text);
        int cursor = 0;
        while (fence.find()) {
            out.append(inline(text.substring(cursor, fence.start())));
            out.append("<pre><code style=\"background:#f4f6f5;border:1px solid #e6eae8;border-radius:8px;padding:8px;direction:ltr;text-align:left;display:block;font-family:monospace;font-size:12px\">")
               .append(escape(fence.group(2))).append("</code></pre>");
            cursor = fence.end();
        }
        out.append(inline(text.substring(cursor)));
        return out.toString();
    }

    private static String inline(String block) {
        StringBuilder out = new StringBuilder();
        for (String line : block.split("\\n", -1)) {
            if (out.length() > 0) out.append("<br>");
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                int level = Math.min(6, heading.group(1).length() + 2);
                out.append("<h").append(level).append(" style=\"font-weight:bold;color:#20382c\">")
                   .append(escape(heading.group(2))).append("</h").append(level).append(">");
                continue;
            }
            String trimmed = line.trim();
            if (trimmed.startsWith("> ")) {
                out.append("<blockquote style=\"border-inline-start:3px solid #d9e9df;padding-inline-start:8px;color:#465f59\">")
                   .append(escape(trimmed.substring(2))).append("</blockquote>");
                continue;
            }
            out.append(escape(line));
        }
        String html = out.toString();
        html = IMAGE.matcher(html).replaceAll("<img src=\"$1\" style=\"max-width:100%;border-radius:8px\" />");
        html = LINK.matcher(html).replaceAll("<a href=\"$2\" style=\"color:#1f5c48\">$1</a>");
        html = BARE_URL.matcher(html).replaceAll("<a href=\"$1\" style=\"color:#1f5c48\">$1</a>");
        html = BOLD.matcher(html).replaceAll("<b>$1</b>");
        html = ITALIC.matcher(html).replaceAll("<i>$1</i>");
        html = INLINE_CODE.matcher(html).replaceAll("<code style=\"background:#f1f3f2;padding:1px 4px;border-radius:4px\">$1</code>");
        return html;
    }

    static String escape(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String plain(String source) {
        if (source == null) return "";
        return source.replaceAll("(?s)```.*?```", "").replaceAll("[*#>]", "").trim();
    }
}
