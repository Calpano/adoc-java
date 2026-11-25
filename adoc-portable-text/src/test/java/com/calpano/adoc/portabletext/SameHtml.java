package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTML as a browser shows it, to tell whether two documents say the same. */
final class SameHtml {

    private static final Pattern PART = Pattern.compile(
            "(?s)(<pre\\b.*?</pre>|<script\\b.*?</script>)|<!--/?pt:.*?-->|(<[/!a-zA-Z][^>]*>)|([^<]+|<)");
    private static final Pattern REFERENCE = Pattern.compile("&(?:#(\\d{1,7})|#x([0-9a-fA-F]{1,6})|([A-Za-z]+));");
    private static final Map<String, Integer> NAMES = Map.of("nbsp", 160, "quot", 34, "copy", 169, "reg", 174, "hellip", 8230,
            "mdash", 8212, "rsquo", 8217, "shy", 173, "trade", 8482, "apos", 39);
    private static final Pattern TAG = Pattern.compile("(?s)<!--.*?-->|<(/?)([A-Za-z][A-Za-z0-9]*)([^>]*)>");
    private static final Set<String> INLINE = Set.of("strong", "em", "code", "mark", "sup", "sub", "span", "a", "u", "del");

    private SameHtml() {}

    static String of(String adoc) {
        return withMarks(plain(Asciidoctor.convert(adoc, Asciidoctor.Options.defaults().withStandalone(true)
                .withAttributes(Map.of("linkcss", "", "reproducible", "")).withNow(Instant.EPOCH))));
    }

    /** With references as characters, and space as one space outside of what is preformatted. */
    private static String plain(String html) {
        StringBuilder out = new StringBuilder();
        Matcher m = PART.matcher(html);
        while (m.find()) {
            if (m.group(1) != null) {
                out.append(characters(m.group(1)));
            } else if (m.group(2) != null) {
                out.append(characters(m.group(2).replaceAll("\\s+", " ")));
            } else if (m.group(3) != null) {
                String text = m.group(3).equals("<") ? "&lt;" : characters(m.group(3)).replace(">", "&gt;");
                out.append(text.replaceAll("[ \\t\\r\\n]+", " "));
            }
        }
        return out.toString().replaceAll("\\s*(</?(?:div|p|ul|ol|li|table|tr|td|th|tbody|thead|tfoot|colgroup|col|dl|dt|dd|h\\d|"
                + "blockquote|br|hr|caption|section)\\b[^>]*>)\\s*", "$1\n");
    }

    private static String characters(String text) {
        Matcher m = REFERENCE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Integer code = m.group(1) != null ? Integer.valueOf(m.group(1))
                    : m.group(2) != null ? Integer.valueOf(m.group(2), 16) : NAMES.get(m.group(3));
            String by = code == null || code == 0 || !Character.isValidCodePoint(code) ? m.group()
                    : code == '<' ? "&lt;" : code == '>' ? "&gt;" : code == '&' ? "&amp;" : Character.toString(code);
            m.appendReplacement(out, Matcher.quoteReplacement(by));
        }
        return m.appendTail(out).toString().replaceAll("&(?!(?:#\\d+|#x[0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);)", "&amp;");
    }

    /** With the formatting as the set that each text has: in a browser, overlapping elements are the same as nested ones. */
    private static String withMarks(String html) {
        StringBuilder out = new StringBuilder();
        List<String> open = new ArrayList<>();
        String[] last = {""};
        int at = 0;
        Matcher m = TAG.matcher(html);
        while (m.find()) {
            text(out, open, html.substring(at, m.start()), last);
            at = m.end();
            String name = m.group(2);
            boolean anchor = "a".equals(name) && m.group(3).contains("id=") && !m.group(3).contains("href");
            if (name == null || !INLINE.contains(name) || anchor) {
                if (name != null && !anchor && !Set.of("br", "img").contains(name)) {
                    open.clear();
                }
                out.append(m.group());
                last[0] = "";
            } else if (m.group(1).isEmpty()) {
                open.add(name + m.group(3));
            } else {
                for (int i = open.size() - 1; i >= 0; i--) {
                    if (open.get(i).equals(name) || open.get(i).startsWith(name + " ")) {
                        open.remove(i);
                        break;
                    }
                }
            }
        }
        text(out, open, html.substring(at), last);
        return out.toString().replaceAll("[ \n]+", " ");
    }

    private static void text(StringBuilder out, List<String> open, String text, String[] last) {
        String marks = new TreeSet<>(open).toString();
        int start = 0;
        while (start < text.length() && " \n".indexOf(text.charAt(start)) >= 0) {
            out.append(text.charAt(start++));
        }
        if (start < text.length()) {
            out.append(marks.equals(last[0]) ? "" : marks).append(text.substring(start));
            last[0] = marks;
        }
    }
}
