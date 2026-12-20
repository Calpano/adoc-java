package com.calpano.adoc.asciidoctor;

import com.calpano.portabletext.highlight.Highlighter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** {@code syntax_highlighter/rouge.rb} and {@code rouge_ext.rb}: the HTML of highlighted source, whoever finds its tokens. */
final class CodeFormat {

    private static final String DEFAULT_STYLE = "github";
    private static final String CODE_CELL = "<td class=\"code\">";
    private static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^}]*)\\}");
    private static final Pattern CLASS = Pattern.compile("^pre\\.rouge \\.([a-z0-9]+)$");

    private final Highlighter highlighter;
    private final String name;
    private boolean needsStylesheet;
    private Map<String, String> inlineStyles;

    /** @param name what the document calls it, and so what its attributes start with */
    CodeFormat(Highlighter highlighter, String name) {
        this.highlighter = highlighter;
        this.name = name;
    }

    private String style(Document document) {
        String style = document.attr(name + "-style");
        return style != null && highlighter.stylesheet(style) != null ? style : DEFAULT_STYLE;
    }

    private boolean usesClasses(Document document) {
        return document.attr(name + "-css", "class").equals("class");
    }

    // ------------------------------------------------------------------ the source

    /** Highlighted source, and where its first line starts in it. */
    record Highlighted(String html, int start) {}

    Highlighted highlight(Block node, String source, boolean hasCallouts) {
        Document document = node.document;
        boolean classes = usesClasses(document);
        needsStylesheet |= classes;
        int first = 1;
        String numbers = node.option("linenums") || document.v20 && node.hasAttr("linenums")
                ? document.attr(name + "-linenums-mode", "table") : null;
        if (numbers != null) {
            first = Math.max(1, Str.toInt(node.attr("start", "1")));
        }
        Set<Integer> marked = node.hasAttr("highlight") ? marked(source, node.attr("highlight", ""), first) : null;
        List<String> lines = new ArrayList<>();
        for (List<Highlighter.Token> line : highlighter.tokens(source, node.attr("language"))) {
            lines.add(whole(line).stream().map(token -> span(token, classes, document)).collect(Collectors.joining()));
        }
        if (numbers == null && marked == null) {
            return new Highlighted(String.join("\n", lines), 0);
        }
        // From here on every line has its end in it, and an empty one at the end is none, as with the line
        // formatters of Rouge.
        String plain = String.join("\n", lines);
        if (lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i) + "\n";
            lines.set(i, marked != null && marked.contains(i + 1) ? "<span class=\"hll\">" + line + "</span>" : line);
        }
        if (numbers == null) {
            return new Highlighted(String.join("", lines), 0);
        }
        StringBuilder out = new StringBuilder();
        if (document.v20) {
            String code = marked == null ? plain : String.join("", lines);
            if (!code.endsWith("\n") && !code.endsWith("\n</span>")) {
                code += "\n";
            }
            int last = first + Str.count(code, '\n') - 1;
            out.append("<table class=\"linenotable\"><tbody><tr><td class=\"linenos gl\"><pre class=\"lineno\">");
            for (int i = first; i <= last; i++) {
                out.append(Str.rjust(String.valueOf(i), String.valueOf(last).length())).append('\n');
            }
            out.append("</pre></td>").append(CODE_CELL).append("<pre>").append(code)
                    .append("</pre></td></tr></tbody></table>");
        } else if (numbers.equals("table")) {
            int last = lines.size() - 1;
            for (int i = 0; i <= last; i++) {
                out.append(i == 0 ? "<table class=\"linenotable\"><tbody>" : "")
                        .append("<tr><td class=\"linenos\"><pre>").append(i + first).append("</pre></td>")
                        .append(CODE_CELL).append("<pre>").append(lines.get(i)).append("</pre></td></tr>")
                        .append(i == last && i > 0 ? "</tbody></table>" : "");
            }
        } else {
            int width = String.valueOf(first + lines.size() - 1).length();
            for (int i = 0; i < lines.size(); i++) {
                out.append("<span class=\"linenos\">").append(Str.rjust(String.valueOf(first + i), width))
                        .append("</span>").append(lines.get(i));
            }
        }
        int cell = hasCallouts ? out.indexOf(CODE_CELL) : -1;
        return new Highlighted(out.toString(), cell < 0 ? 0 : cell + CODE_CELL.length());
    }

    /** The numbers of the lines to mark, of those that the source has. */
    private static Set<Integer> marked(String source, String given, int first) {
        Set<Integer> lines = new TreeSet<>();
        String spec = given.replace(" ", "");
        for (String part : Str.split(spec, spec.contains(",") ? "," : ";")) {
            boolean not = part.startsWith("!");
            String entry = not ? part.substring(1) : part;
            String delimiter = entry.contains("..") ? ".." : entry.contains("-") ? "-" : null;
            Collection<Integer> range = new ArrayList<>();
            if (delimiter == null) {
                range.add(Str.toInt(entry));
            } else {
                int at = entry.indexOf(delimiter);
                String end = entry.substring(at + delimiter.length());
                int to = end.isEmpty() || Str.toInt(end) < 0 ? Str.count(source, '\n') + 1 : Str.toInt(end);
                for (int i = Str.toInt(entry.substring(0, at)); i <= to; i++) {
                    range.add(i);
                }
            }
            if (not) {
                lines.removeAll(range);
            } else {
                lines.addAll(range);
            }
        }
        return lines.stream().map(line -> line - first + 1).collect(Collectors.toCollection(TreeSet::new));
    }

    /** The tokens of a line, none of which ends inside the placeholder of a passthrough. */
    private static List<Highlighter.Token> whole(List<Highlighter.Token> tokens) {
        String line = tokens.stream().map(Highlighter.Token::text).collect(Collectors.joining());
        Matcher slot = Node.PASS_SLOT.matcher(line);
        if (!slot.find()) {
            return tokens;
        }
        List<Highlighter.Token> result = new ArrayList<>();
        int start = 0;
        int done = 0;
        boolean more = true;
        for (Highlighter.Token token : tokens) {
            int end = start + token.text().length();
            while (more && slot.end() <= start) {
                more = slot.find();
            }
            // Where the end is inside a placeholder, the token takes all of it, and the next one starts behind it.
            int to = end;
            while (more && slot.end() <= end) {
                more = slot.find();
            }
            if (more && slot.start() < end) {
                to = slot.end();
            }
            if (to > done) {
                result.add(new Highlighter.Token(token.kind(), line.substring(done, to)));
                done = to;
            }
            start = end;
        }
        return result;
    }

    private String span(Highlighter.Token token, boolean classes, Document document) {
        String text = Node.subSpecialchars(token.text());
        if (token.kind() == null) {
            return text;
        }
        if (classes) {
            return "<span class=\"" + token.kind() + "\">" + text + "</span>";
        }
        String style = inlineStyles(document).get(token.kind());
        return style == null ? text : "<span style=\"" + style + "\">" + text + "</span>";
    }

    /** What the stylesheet says about each kind of token, and under the empty name about the whole. */
    private Map<String, String> inlineStyles(Document document) {
        if (inlineStyles == null) {
            inlineStyles = new LinkedHashMap<>();
            Matcher rule = RULE.matcher(highlighter.stylesheet(style(document)));
            while (rule.find()) {
                String declarations = rule.group(2).strip().replaceAll("\\s*;\\s*", ";").replaceAll(";$", "");
                for (String selector : rule.group(1).split(",")) {
                    Matcher kind = CLASS.matcher(selector.strip());
                    if (kind.find()) {
                        inlineStyles.merge(kind.group(1), declarations, (a, b) -> a + ";" + b);
                    } else if (selector.strip().equals("pre.rouge")) {
                        inlineStyles.merge("", declarations, (a, b) -> a + ";" + b);
                    }
                }
            }
        }
        return inlineStyles;
    }

    // ------------------------------------------------------------------ around it

    String format(Block node, String lang, boolean nowrap) {
        String language = lang != null && lang.contains("?") ? lang.substring(0, lang.indexOf('?')) : lang;
        String base = usesClasses(node.document) ? null : inlineStyles(node.document).get("");
        // Highlighting comes first, because it says whether there is a need for the stylesheet.
        String content = node.content();
        return "<pre class=\"rouge highlight" + (nowrap ? " nowrap" : "") + "\""
                + (base == null ? "" : " style=\"" + base + "\"") + "><code"
                + (language == null ? "" : " data-lang=\"" + language + "\"") + ">" + content + "</code></pre>";
    }

    /** What the head of a page needs, or {@code null}. */
    String docinfo(Document document, boolean link, String slash) {
        if (!needsStylesheet) {
            return null;
        }
        String style = style(document);
        return link
                ? "<link rel=\"stylesheet\" href=\""
                        + document.normalizeWebPath("rouge-" + style + ".css", document.attr("stylesdir", document.v20 ? "" : null), false) + "\"" + slash + ">"
                : "<style>\n" + Str.rstrip(highlighter.stylesheet(style)) + "\n</style>";
    }
}
