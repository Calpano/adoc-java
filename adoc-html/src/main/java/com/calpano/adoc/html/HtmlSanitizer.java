package com.calpano.adoc.html;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Makes HTML from a document safe to show: no script runs, whatever the input.
 * <p>
 * It is an allowlist, not a blocklist. Every tag is parsed and written out again from what was parsed, so the
 * browser parses the output the same way this class parsed the input:
 * <ul>
 *   <li>Allowed elements (formatting, lists, tables, links, images, media) keep their tag. Any other element loses
 *       its tag but keeps its text. Elements whose content is code or raw text ({@code script}, {@code style},
 *       {@code iframe}, {@code noscript}, {@code textarea}, {@code title}, {@code xmp}, {@code noembed},
 *       {@code noframes}, {@code plaintext}) are dropped with their content.</li>
 *   <li>Allowed attributes are kept; any other attribute is dropped, so no {@code on*} event handler survives.
 *       URL attributes keep only {@code http}, {@code https}, {@code mailto}, {@code tel},
 *       {@code ftp}, {@code irc} and relative URLs, and for
 *       {@code src} also raster {@code data:image/...}. A {@code style} with an expression, a script URL, a binding,
 *       an import or a CSS escape is dropped.</li>
 *   <li>Attribute values are decoded and written out escaped, so entity tricks like {@code javascript&colon;}
 *       cannot hide a scheme. Comments, doctypes and processing instructions are dropped. A {@code <} that does not
 *       start a tag is written as {@code &lt;}.</li>
 * </ul>
 * Runs in linear time. Depends on nothing outside the JDK.
 * <p>
 * Copied from ddotit-core ({@code it.ddot.core.html.HtmlSanitizer}, MIT, same author), which is too much to depend on for
 * one class; {@code ftp} and {@code irc} are added because AsciiDoc links them. A fix in one belongs in the other.
 */
public final class HtmlSanitizer {

    private static final Set<String> ALLOWED_ELEMENTS = Set.of(
            "a", "abbr", "address", "article", "aside", "audio", "b", "bdi", "bdo", "blockquote", "br", "caption",
            "center", "cite", "code", "col", "colgroup", "data", "dd", "del", "details", "dfn", "div", "dl", "dt",
            "em", "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "i", "img",
            "ins", "kbd", "li", "main", "mark", "nav", "ol", "p", "picture", "pre", "q", "rp", "rt", "ruby", "s",
            "samp", "section", "small", "source", "span", "strong", "sub", "summary", "sup", "table", "tbody", "td",
            "tfoot", "th", "thead", "time", "tr", "track", "u", "ul", "var", "video", "wbr");

    /** Elements whose content the browser does not parse as HTML: dropped together with that content. */
    private static final Set<String> DROPPED_WITH_CONTENT = Set.of(
            "script", "style", "iframe", "noscript", "textarea", "title", "xmp", "noembed", "noframes", "plaintext");

    private static final Set<String> ALLOWED_ATTRIBUTES = Set.of(
            "abbr", "align", "alt", "border", "cellpadding", "cellspacing", "cite", "class", "colspan", "controls",
            "datetime", "default", "dir", "headers", "height", "href", "id", "kind", "label", "lang", "loop", "muted",
            "name", "nowrap", "open", "poster", "preload", "rel", "reversed", "role", "rowspan", "scope", "span",
            "src", "srclang", "start", "style", "target", "title", "type", "valign", "value", "width");

    private static final Set<String> URL_ATTRIBUTES = Set.of("href", "src", "cite", "poster");

    private static final Set<String> SAFE_SCHEMES = 
            Set.of("http", "https", "mailto", "tel", "ftp", "irc");

    private static final Set<String> SAFE_DATA_IMAGES = Set.of(
            "data:image/png", "data:image/gif", "data:image/jpeg", "data:image/jpg", "data:image/webp",
            "data:image/avif", "data:image/bmp");

    private HtmlSanitizer() {}

    public static String sanitize(String html) {
        return new HtmlSanitizer.Run(html).run();
    }

    private static final class Run {

        private final String s;
        private final int n;
        private final StringBuilder out;
        private int i;

        Run(String s) {
            this.s = s;
            this.n = s.length();
            this.out = new StringBuilder(n);
        }

        String run() {
            while (i < n) {
                int lt = s.indexOf('<', i);
                if (lt < 0) {
                    out.append(s, i, n);
                    break;
                }
                out.append(s, i, lt);
                i = lt;
                markup();
            }
            return out.toString();
        }

        /** At a {@code <}: a tag, a comment, a declaration, or just a less-than sign. */
        private void markup() {
            if (s.startsWith("<!--", i)) {
                int end = s.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
            } else if (s.startsWith("<!", i) || s.startsWith("<?", i)) {
                int end = s.indexOf('>', i + 2);
                i = end < 0 ? n : end + 1;
            } else if (i + 1 < n && isAsciiLetter(s.charAt(i + 1))) {
                tag(false);
            } else if (i + 2 < n && s.charAt(i + 1) == '/' && isAsciiLetter(s.charAt(i + 2))) {
                tag(true);
            } else {
                out.append("&lt;");
                i++;
            }
        }

        /** A start or end tag, as the HTML tokenizer reads it: name, attributes, up to the {@code >}. */
        private void tag(boolean end) {
            i += end ? 2 : 1;
            int nameStart = i;
            while (i < n && !isHtmlSpace(s.charAt(i)) && s.charAt(i) != '/' && s.charAt(i) != '>') i++;
            String name = s.substring(nameStart, i).toLowerCase(Locale.ROOT);
            StringBuilder attrs = new StringBuilder();
            Set<String> seen = new HashSet<>();
            while (true) {
                while (i < n && (isHtmlSpace(s.charAt(i)) || s.charAt(i) == '/')) i++;
                if (i >= n) return; // a tag cut off by the end of the input is no tag
                if (s.charAt(i) == '>') {
                    i++;
                    break;
                }
                int attrStart = i++;
                while (i < n && !isHtmlSpace(s.charAt(i)) && "/>=".indexOf(s.charAt(i)) < 0) i++;
                String attrName = s.substring(attrStart, i).toLowerCase(Locale.ROOT);
                String value = "";
                int afterName = i;
                while (i < n && isHtmlSpace(s.charAt(i))) i++;
                if (i < n && s.charAt(i) == '=') {
                    i++;
                    while (i < n && isHtmlSpace(s.charAt(i))) i++;
                    if (i < n && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
                        char quote = s.charAt(i);
                        int close = s.indexOf(quote, i + 1);
                        if (close < 0) { // the input ends inside the value: no tag
                            i = n;
                            return;
                        }
                        value = s.substring(i + 1, close);
                        i = close + 1;
                    } else {
                        int valueStart = i;
                        while (i < n && !isHtmlSpace(s.charAt(i)) && s.charAt(i) != '>') i++;
                        value = s.substring(valueStart, i);
                    }
                } else {
                    i = afterName;
                }
                if (!end && seen.add(attrName)) {
                    String kept = keptAttribute(attrName, decodeEntities(value));
                    if (kept != null) {
                        attrs.append(' ').append(attrName).append("=\"").append(escapeAttribute(kept)).append('"');
                    }
                }
            }
            if (!end && DROPPED_WITH_CONTENT.contains(name)) {
                skipRawText(name);
            } else if (ALLOWED_ELEMENTS.contains(name)) {
                out.append(end ? "</" : "<").append(name);
                if (!end) out.append(attrs);
                out.append('>');
            }
        }

        /** Skips raw text up to and including the matching end tag, or to the end of the input. */
        private void skipRawText(String name) {
            if (name.equals("plaintext")) {
                i = n;
                return;
            }
            while (true) {
                int lt = s.indexOf("</", i);
                if (lt < 0) {
                    i = n;
                    return;
                }
                int after = lt + 2 + name.length();
                if (s.regionMatches(true, lt + 2, name, 0, name.length())
                        && (after >= n || isHtmlSpace(s.charAt(after)) || s.charAt(after) == '/' || s.charAt(after) == '>')) {
                    int close = s.indexOf('>', after);
                    i = close < 0 ? n : close + 1;
                    return;
                }
                i = lt + 2;
            }
        }
    }

    /** The value to keep for this attribute, or null to drop it. */
    private static String keptAttribute(String name, String value) {
        boolean allowed = ALLOWED_ATTRIBUTES.contains(name)
                || ((name.startsWith("data-") || name.startsWith("aria-")) && name.length() > 5 && isPlainName(name));
        if (!allowed) return null;
        if (URL_ATTRIBUTES.contains(name)) return isSafeUrl(value, name.equals("src")) ? value : null;
        if (name.equals("style")) return isSafeStyle(value) ? value : null;
        return value;
    }

    static boolean isSafeUrl(String url, boolean allowDataImage) {
        // Browsers ignore leading/trailing spaces and controls, and tabs and newlines anywhere in a URL.
        StringBuilder b = new StringBuilder(url.length());
        for (int k = 0; k < url.length(); k++) {
            char c = url.charAt(k);
            if (c > ' ' && c != '\u007F') b.append(c);
        }
        String u = b.toString();
        int colon = u.indexOf(':');
        if (colon < 0) return true;
        for (int k = 0; k < colon; k++) {
            char c = u.charAt(k);
            if (c == '/' || c == '?' || c == '#') return true; // the colon is not in the scheme part: relative URL
        }
        String scheme = u.substring(0, colon).toLowerCase(Locale.ROOT);
        if (SAFE_SCHEMES.contains(scheme)) return true;
        if (allowDataImage && scheme.equals("data")) {
            String lower = u.toLowerCase(Locale.ROOT);
            int end = lower.indexOf(';');
            int comma = lower.indexOf(',');
            if (end < 0 || (comma >= 0 && comma < end)) end = comma;
            return end > 0 && SAFE_DATA_IMAGES.contains(lower.substring(0, end));
        }
        return false;
    }

    static boolean isSafeStyle(String style) {
        String lower = style.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(lower.length());
        for (int k = 0; k < lower.length(); k++) {
            char c = lower.charAt(k);
            if (c > ' ') b.append(c);
        }
        String compact = b.toString();
        return compact.indexOf('\\') < 0 && !compact.contains("/*") && !compact.contains("expression")
                && !compact.contains("javascript:") && !compact.contains("vbscript:") && !compact.contains("-moz-binding")
                && !compact.contains("behavior") && !compact.contains("@import") && !compact.contains("<");
    }

    /** Decodes numeric character references and the named ones that matter for checking URLs and styles. */
    static String decodeEntities(String v) {
        int amp = v.indexOf('&');
        if (amp < 0) return v;
        StringBuilder b = new StringBuilder(v.length());
        b.append(v, 0, amp);
        int k = amp;
        while (k < v.length()) {
            char c = v.charAt(k);
            if (c != '&') {
                b.append(c);
                k++;
                continue;
            }
            int j = k + 1;
            if (j < v.length() && v.charAt(j) == '#') {
                j++;
                boolean hex = j < v.length() && (v.charAt(j) == 'x' || v.charAt(j) == 'X');
                if (hex) j++;
                int digitsStart = j;
                long cp = 0;
                while (j < v.length() && Character.digit(v.charAt(j), hex ? 16 : 10) >= 0) {
                    if (cp <= 0x10FFFF) cp = cp * (hex ? 16 : 10) + Character.digit(v.charAt(j), hex ? 16 : 10);
                    j++;
                }
                if (j == digitsStart) {
                    b.append(c);
                    k++;
                    continue;
                }
                if (j < v.length() && v.charAt(j) == ';') j++;
                b.appendCodePoint(cp == 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF) ? 0xFFFD : (int) cp);
                k = j;
                continue;
            }
            while (j < v.length() && isAsciiLetter(v.charAt(j))) j++;
            String named = v.substring(k + 1, j).toLowerCase(Locale.ROOT);
            String decoded = switch (named) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                case "colon" -> ":";
                case "tab" -> "\t";
                case "newline" -> "\n";
                case "sol" -> "/";
                case "lpar" -> "(";
                case "rpar" -> ")";
                case "bsol" -> "\\";
                case "nbsp" -> " ";
                default -> null;
            };
            if (decoded == null) {
                b.append(c);
                k++;
                continue;
            }
            if (j < v.length() && v.charAt(j) == ';') j++;
            b.append(decoded);
            k = j;
        }
        return b.toString();
    }

    private static String escapeAttribute(String v) {
        StringBuilder b = new StringBuilder(v.length() + 8);
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '"' -> b.append("&quot;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    private static boolean isPlainName(String name) {
        for (int k = 0; k < name.length(); k++) {
            char c = name.charAt(k);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.')) return false;
        }
        return true;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    /** Whitespace as the HTML tokenizer sees it. */
    private static boolean isHtmlSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r';
    }
}
