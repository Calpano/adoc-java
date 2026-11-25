package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.portabletext.AdocToPortableText.InlineHtml;
import com.calpano.adoc.portabletext.AdocToPortableText.Typography;
import com.calpano.adoc.portabletext.Degradation.Type;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The inline part of {@link Reading}. */
final class InlineReading {

    /** In every tag that stands for an inline node. It is a noncharacter, which no text has. */
    static final String MARK = "\ufdd0";

    /** Before each value in a tag. The values are in the text, since the engine restores passthroughs there. */
    private static final String VALUE = "\ufdd1";

    private static final String VALUES_END = "\ufdd2";
    private static final Pattern TAG = Pattern.compile(
            "</?" + MARK + "\\d+(?:" + VALUE + "[^" + VALUES_END + "]*" + VALUES_END + ")?/?>");

    private static final Pattern PIECE = Pattern.compile(
            "<(/?)" + MARK + "(\\d+)(?:" + VALUE + "([^" + VALUES_END + "]*)" + VALUES_END + ")?/?>"
                    + "|(&#8217;)|(&#8230;&#8203;)|(&#8201;&#8212;&#8201;)|(&#8212;&#8203;)"
                    + "|&(#(?:\\d{1,7}|x[0-9a-fA-F]{1,6})|[A-Za-z][A-Za-z0-9]{1,31});"
                    + "|(<!--.*?-->|</?[A-Za-z][^<>]*>)"
                    + "|\\n",
            Pattern.DOTALL);
    private static final Map<String, String> SOURCES = Map.of(
            "#169", "(C)", "#174", "(R)", "#8482", "(TM)",
            "#8594", "->", "#8658", "=>", "#8592", "<-", "#8656", "<=");
    private static final Map<String, String> DECORATORS = Map.of(
            "strong", "strong", "emphasis", "em", "monospaced", "code", "mark", "highlight",
            "superscript", "superscript", "subscript", "subscript");
    private static final Map<String, String> ROLES =
            Map.of("underline", "underline", "line-through", "strikeThrough", "highlight", "highlight");

    /** Children of a block, and what their marks stand for. */
    record Text(List<Node> children, List<ObjectNode> markDefs) {

        String plain() {
            StringBuilder out = new StringBuilder();
            for (Node child : children) {
                if (child instanceof Span span) {
                    out.append(span.text());
                }
            }
            return out.toString();
        }
    }

    /** What a tag stands for. */
    private sealed interface Tag {
        record Decorator(String name) implements Tag {}

        record Link() implements Tag {}

        record Carrier() implements Tag {}

        record Break() implements Tag {}

        record Literal(String text) implements Tag {}

        record Footnote() implements Tag {}

        record Image(List<String> names) implements Tag {}

        record Math(String notation) implements Tag {}
    }

    private final Reading reading;
    private final List<Tag> tags = new ArrayList<>();
    private final Set<Node> displaced = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean resolving;

    InlineReading(Reading reading) {
        this.reading = reading;
    }

    /** Whether this can only be between blocks, although it is in one. */
    boolean isDisplaced(Node node) {
        return displaced.contains(node);
    }

    String decorator(String construct) {
        Matchers.Named matcher = reading.options().matchers().decorators().get(construct);
        return matcher == null ? null : matcher.match(reading.context());
    }

    // ------------------------------------------------------------------ nodes to tags

    private String around(Tag tag, String text, String... values) {
        tags.add(tag);
        int index = tags.size() - 1;
        return "<" + MARK + index + values(values) + ">" + text + "</" + MARK + index + ">";
    }

    private String single(Tag tag, String... values) {
        tags.add(tag);
        return "<" + MARK + (tags.size() - 1) + values(values) + "/>";
    }

    /** The text without tags in the values of tags, where a link to what looks like an address would be, say. */
    private static String flat(String text) {
        if (!text.contains(VALUES_END)) {
            return text;
        }
        Deque<StringBuilder> open = new ArrayDeque<>(List.of(new StringBuilder()));
        Matcher m = Pattern.compile("<" + MARK + "\\d+" + VALUE + "|" + VALUES_END).matcher(text);
        int at = 0;
        while (m.find()) {
            open.peek().append(text, at, m.start());
            at = m.end();
            if (!m.group().equals(VALUES_END)) {
                open.push(new StringBuilder(m.group()));
            } else if (open.size() > 1) {
                String tag = open.pop().toString();
                int values = tag.indexOf(VALUE);
                open.peek().append(tag, 0, values).append(TAG.matcher(tag.substring(values)).replaceAll("")).append(VALUES_END);
            }
        }
        open.peek().append(text, at, text.length());
        return open.peekLast().toString();
    }

    private static String values(String... values) {
        if (values.length == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            out.append(VALUE).append(value == null ? "" : TAG.matcher(value).replaceAll(""));
        }
        return out.append(VALUES_END).toString();
    }

    /** The plain text of something converted. */
    private String plain(String converted) {
        return converted == null ? "" : read(converted, true).plain();
    }

    String convert(Inline node) {
        String text = node.text() == null ? "" : node.text();
        return switch (node.context()) {
            case "quoted" -> quoted(node, text);
            case "anchor" -> anchor(node, text);
            case "break" -> text + single(new Tag.Break());
            case "button" -> macro("strong", "[" + text + "]");
            case "kbd" -> macro("code", String.join("+", strings(node.attributes().get("keys"))));
            case "menu" -> {
                List<String> path = new ArrayList<>(List.of(node.attr("menu", "")));
                path.addAll(strings(node.attributes().get("submenus")));
                if (node.attr("menuitem") != null) {
                    path.add(node.attr("menuitem"));
                }
                yield macro("strong", String.join(" › ", path));
            }
            case "callout" -> single(new Tag.Literal("<" + text + ">"));
            case "footnote" -> around(new Tag.Footnote(), text);
            case "image" -> {
                if ("icon".equals(node.type())) {
                    yield macro(null, "[" + node.attr("alt", node.target()) + "]");
                }
                Map<String, Object> fields = reading.imageFields(node, node.target());
                yield single(new Tag.Image(List.copyOf(fields.keySet())),
                        fields.values().stream().map(String::valueOf).toArray(String[]::new));
            }
            case "indexterm" -> {
                if ("visible".equals(node.type())) {
                    yield text;
                }
                reading.lost(Type.INDEX_TERM_DROPPED, "Dropped a term for the index", null);
                yield "";
            }
            default -> text;
        };
    }

    private static List<String> strings(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    private String macro(String construct, String text) {
        reading.lost(Type.MACRO_TO_TEXT, "A macro became plain text", plain(text));
        String mark = construct == null ? null : decorator(construct);
        return mark == null ? text : around(new Tag.Decorator(mark), text);
    }

    private String quoted(Inline node, String given) {
        String text = given;
        String type = node.type();
        switch (type) {
            case "asciimath", "latexmath" -> {
                return single(new Tag.Math(type), text);
            }
            case "double" -> text = "“" + text + "”";
            case "single" -> text = "‘" + text + "’";
            default -> {
                // What is left has a decorator, or none.
            }
        }
        List<String> roles = node.role() == null ? List.of() : List.of(node.role().trim().split("\\s+"));
        if (type.equals("monospaced") && roles.contains(Reading.CARRIER_ROLE)) {
            return around(new Tag.Carrier(), text);
        }
        if (node.id() != null) {
            reading.lost(Type.ANCHOR_DROPPED, "Dropped the anchor `" + node.id() + "` in a text", null);
        }
        for (String role : roles) {
            String mark = ROLES.containsKey(role)
                    ? decorator(ROLES.get(role))
                    : reading.options().schema().decorators().contains(role) ? role : null;
            if (mark != null) {
                text = around(new Tag.Decorator(mark), text);
            } else if (ROLES.containsKey(role)) {
                dropped(ROLES.get(role), text);
            } else {
                reading.lost(Type.ROLE_DROPPED, "Dropped the role `" + role + "`", plain(text));
            }
        }
        String construct = DECORATORS.get(type);
        if (construct == null) {
            return text;
        }
        String mark = decorator(construct);
        if (mark == null) {
            dropped(construct, text);
            return text;
        }
        return around(new Tag.Decorator(mark), text);
    }

    private void dropped(String construct, String text) {
        reading.lost(Type.DECORATOR_DROPPED,
                "Removed " + construct + " formatting, kept the text: the schema has no such decorator", plain(text));
    }

    private String anchor(Inline node, String text) {
        switch (node.type()) {
            case "ref" -> {
                reading.lost(Type.ANCHOR_DROPPED, "Dropped the anchor `" + node.id() + "` in a text", null);
                return "";
            }
            case "bibref" -> {
                reading.lost(Type.ANCHOR_DROPPED, "Dropped the anchor of a bibliography entry", node.id());
                return "[" + (node.text() == null ? node.id() : text) + "]";
            }
            case "xref" -> {
                String shown = node.text() != null ? text : node.attr("path") != null ? node.attr("path") : reference(node);
                return around(new Tag.Link(), shown, node.target());
            }
            default -> {
                if (node.id() != null) {
                    reading.lost(Type.ANCHOR_DROPPED, "Dropped the anchor `" + node.id() + "` in a text", null);
                }
                String title = node.attr("title");
                return title == null
                        ? around(new Tag.Link(), text, node.target()) : around(new Tag.Link(), text, node.target(), title);
            }
        }
    }

    /** What a cross reference without a text says. */
    private String reference(Inline node) {
        String id = node.attr("refid", "");
        com.calpano.adoc.asciidoctor.Node target = id.isEmpty() ? null : node.document().reference(id);
        String text = null;
        if (target != null && !resolving) {
            resolving = true;
            text = target.referenceText();
            resolving = false;
        }
        return text != null ? text : id.isEmpty() ? "[^top]" : "[" + id + "]";
    }

    // ------------------------------------------------------------------ text to spans

    Text link(String href) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("href", href);
        Node definition = reading.options().matchers().link().match(reading.context(), fields, true);
        return definition instanceof ObjectNode object
                ? new Text(List.of(new Span(reading.key(), href, List.of(object.key()))), List.of(object))
                : new Text(List.of(new Span(reading.key(), href, List.of())), List.of());
    }

    /** The text without space at its ends, and with the definitions that are used. */
    Text trimmed(List<Node> children, List<ObjectNode> definitions) {
        List<Node> result = new ArrayList<>(children);
        if (result.getFirst() instanceof Span span) {
            result.set(0, span.withText(span.text().stripLeading()));
        }
        if (result.getLast() instanceof Span span) {
            result.set(result.size() - 1, span.withText(span.text().stripTrailing()));
        }
        return finished(result, definitions);
    }

    Text read(String converted, boolean keepLines) {
        return read(converted, keepLines, false);
    }

    /**
     * @param keepLines whether a line end is one, rather than a space
     * @param raw whether this is HTML to keep as it is
     */
    Text read(String converted, boolean keepLines, boolean raw) {
        return new Parse(converted, keepLines, raw).parse();
    }

    private static Text finished(List<Node> children, List<ObjectNode> definitions) {
        List<Node> kept = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Node child : children) {
            if (child instanceof Span span) {
                if (span.text().isEmpty()) {
                    continue;
                }
                used.addAll(span.marksOrNone());
            }
            kept.add(child);
        }
        return new Text(kept, definitions.stream().filter(it -> used.contains(it.key())).toList());
    }

    /** Takes a converted string apart. */
    private final class Parse {

        private final String source;
        private final boolean keepLines;
        private final boolean raw;
        private final List<Node> children = new ArrayList<>();
        private final List<ObjectNode> definitions = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private final Deque<String> marks = new ArrayDeque<>();
        private final Map<Integer, String> opened = new HashMap<>();
        private int links;

        Parse(String source, boolean keepLines, boolean raw) {
            this.source = flat(source);
            this.keepLines = keepLines;
            this.raw = raw;
        }

        Text parse() {
            Matcher m = PIECE.matcher(source);
            int at = 0;
            while (m.find(at)) {
                text.append(source, at, m.start());
                at = m.end();
                if (m.group(2) != null) {
                    List<String> values = m.group(3) == null ? List.of() : List.of(m.group(3).split(VALUE, -1));
                    at = tag(Integer.parseInt(m.group(2)), !m.group(1).isEmpty(), at,
                            values.stream().map(InlineReading::entities).toList());
                } else if (raw) {
                    text.append(m.group());
                } else if (m.group().equals("\n")) {
                    text.append(keepLines ? '\n' : ' ');
                } else if (m.group(8) != null) {
                    String name = m.group(8);
                    boolean written = reading.options().typography() == Typography.SOURCE && SOURCES.containsKey(name);
                    text.append(written ? SOURCES.get(name) : entities(m.group()));
                } else if (m.group(9) != null) {
                    html(m.group(9));
                } else {
                    boolean written = reading.options().typography() == Typography.SOURCE;
                    text.append(m.group(4) != null ? written ? "'" : "’"
                            : m.group(5) != null ? written ? "..." : "…"
                            : m.group(6) != null ? written ? " -- " : "\u2009—\u2009"
                            : written ? "--" : "—");
                }
            }
            text.append(source, at, source.length());
            flush();
            if (children.stream().noneMatch(it -> !(it instanceof Span span) || !span.text().isEmpty())) {
                return new Text(List.of(new Span(reading.key(), "", List.of())), List.of());
            }
            return finished(children, definitions);
        }

        private List<String> currentMarks() {
            List<String> current = new ArrayList<>(new LinkedHashSet<>(marks));
            Collections.reverse(current);
            return current;
        }

        private void flush() {
            if (text.isEmpty()) {
                return;
            }
            List<String> current = currentMarks();
            Node last = children.isEmpty() ? null : children.getLast();
            if (last instanceof Span span && new HashSet<>(span.marksOrNone()).equals(new HashSet<>(current))) {
                children.set(children.size() - 1, span.withText(span.text() + text));
            } else {
                children.add(new Span(reading.key(), text.toString(), current));
            }
            text.setLength(0);
        }

        private void object(Node object) {
            flush();
            children.add(object);
        }

        /** @return where to go on */
        private int tag(int index, boolean closing, int after, List<String> values) {
            switch (tags.get(index)) {
                case Tag.Decorator decorator -> {
                    flush();
                    if (closing) {
                        marks.removeFirstOccurrence(decorator.name());
                    } else {
                        marks.push(decorator.name());
                    }
                }
                case Tag.Link link -> {
                    flush();
                    if (closing) {
                        String key = opened.remove(index);
                        links -= key == null ? 0 : 1;
                        marks.removeFirstOccurrence(key == null ? "" : key);
                    } else if (links == 0) {
                        link(index, values.isEmpty() ? "" : values.getFirst(), values.size() > 1 ? values.get(1) : null);
                    }
                }
                case Tag.Carrier carrier -> {
                    String end = "</" + MARK + index + ">";
                    int to = source.indexOf(end, after);
                    if (!closing && to >= 0) {
                        String json = plain(source.substring(after, to));
                        Node carried = reading.carried(json, true);
                        if (carried != null) {
                            object(carried);
                        } else {
                            flush();
                            String code = decorator("code");
                            if (code != null) {
                                marks.push(code);
                            }
                            text.append(json);
                            flush();
                            marks.removeFirstOccurrence(code == null ? "" : code);
                        }
                        return to + end.length();
                    }
                }
                case Tag.Break end -> {
                    text.append('\n');
                    return source.startsWith("\n", after) ? after + 1 : after;
                }
                case Tag.Literal literal -> text.append(literal.text());
                case Tag.Footnote footnote -> {
                    String end = "</" + MARK + index + ">";
                    int to = source.indexOf(end, after);
                    if (!closing && to >= 0) {
                        footnote(source.substring(after, to));
                        return to + end.length();
                    }
                }
                case Tag.Image image -> {
                    Map<String, Object> fields = new LinkedHashMap<>();
                    for (int i = 0; i < java.lang.Math.min(values.size(), image.names().size()); i++) {
                        fields.put(image.names().get(i), values.get(i));
                    }
                    image(fields);
                }
                case Tag.Math math -> {
                    String formula = values.isEmpty() ? "" : values.getFirst();
                    Map<String, Object> fields = new LinkedHashMap<>();
                    fields.put("notation", math.notation());
                    fields.put("formula", formula);
                    Node object = reading.match("math", fields, true);
                    if (object != null) {
                        object(object);
                    } else {
                        reading.lost(Type.MATH_TO_TEXT, "A formula became plain text: the schema has no inline `math` object",
                                formula);
                        text.append(formula);
                    }
                }
            }
            return after;
        }

        private void link(int index, String href, String title) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("href", href);
            if (title != null) {
                fields.put("title", title);
            }
            Node matched = reading.options().matchers().link().match(reading.context(), fields, true);
            if (matched instanceof ObjectNode object) {
                var type = reading.options().schema().annotation(object.type());
                ObjectNode definition = type == null
                        ? object : new ObjectNode(object.type(), object.key(), reading.declared(object.fields(), type));
                definitions.add(definition);
                marks.push(definition.key());
                opened.put(index, definition.key());
                links++;
            } else {
                reading.lost(Type.ANNOTATION_DROPPED, "Removed a link, kept its text: the schema has no `link` annotation",
                        href);
            }
        }

        private void footnote(String converted) {
            Text inner = read(converted, false);
            Block content = new Block(Block.TYPE, reading.key(), "normal", inner.children(), inner.markDefs(), null, null, Map.of());
            Node object = reading.match("footnote", Map.of("content", List.of(content.toJson())), true);
            if (object != null) {
                object(object);
            } else {
                reading.lost(Type.FOOTNOTE_TO_TEXT, "A footnote became text in parentheses: the schema has no inline `footnote` object",
                        inner.plain());
                text.append(" (").append(inner.plain()).append(')');
            }
        }

        private void image(Map<String, Object> fields) {
            Node object = reading.match("image", fields, true);
            if (object != null) {
                object(object);
                return;
            }
            object = reading.match("image", fields, false);
            if (object != null) {
                reading.lost(Type.IMAGE_INLINE_TO_BLOCK,
                        "The image became its own block, splitting the paragraph: the schema has no inline `image`", null);
                displaced.add(object);
                object(object);
                return;
            }
            reading.imageAsText(fields);
            text.append("image:").append(fields.get("src")).append('[').append(fields.getOrDefault("alt", "")).append(']');
        }

        private void html(String tag) {
            String underline = decorator("underline");
            if (tag.matches("(?i)<br\\s*/?>")) {
                text.append('\n');
            } else if (underline != null && tag.equalsIgnoreCase("<u>")) {
                flush();
                marks.push(underline);
            } else if (underline != null && tag.equalsIgnoreCase("</u>")) {
                flush();
                marks.removeFirstOccurrence(underline);
            } else if (reading.options().inlineHtml() == InlineHtml.TEXT) {
                text.append(tag);
            } else {
                reading.lost(Type.INLINE_HTML_DROPPED, "Removed inline HTML tags: they are skipped unless asked for", tag);
            }
        }
    }

    // ------------------------------------------------------------------ characters

    private static final Pattern ENTITY =
            Pattern.compile("&(?:#(\\d{1,7})|#x([0-9a-fA-F]{1,6})|([A-Za-z][A-Za-z0-9]{1,31}));");
    private static final Map<String, String> NAMED = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", "\u00a0"), Map.entry("copy", "©"), Map.entry("reg", "®"),
            Map.entry("trade", "™"), Map.entry("hellip", "…"), Map.entry("mdash", "—"), Map.entry("ndash", "–"),
            Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"), Map.entry("ldquo", "“"), Map.entry("rdquo", "”"),
            Map.entry("laquo", "«"), Map.entry("raquo", "»"), Map.entry("larr", "←"), Map.entry("rarr", "→"),
            Map.entry("uarr", "↑"), Map.entry("darr", "↓"), Map.entry("harr", "↔"), Map.entry("rArr", "⇒"),
            Map.entry("lArr", "⇐"), Map.entry("times", "×"), Map.entry("divide", "÷"), Map.entry("plusmn", "±"),
            Map.entry("deg", "°"), Map.entry("euro", "€"), Map.entry("pound", "£"), Map.entry("sect", "§"),
            Map.entry("para", "¶"), Map.entry("middot", "·"), Map.entry("bull", "•"), Map.entry("thinsp", "\u2009"),
            Map.entry("ensp", "\u2002"), Map.entry("emsp", "\u2003"), Map.entry("zwsp", "\u200b"),
            Map.entry("zwj", "\u200d"), Map.entry("shy", "\u00ad"), Map.entry("infin", "∞"), Map.entry("ne", "≠"),
            Map.entry("le", "≤"), Map.entry("ge", "≥"), Map.entry("micro", "µ"), Map.entry("frac12", "½"),
            Map.entry("frac14", "¼"), Map.entry("check", "✓"), Map.entry("dagger", "†"));

    /** The text with character references replaced by what they stand for. */
    static String entities(String text) {
        Matcher m = ENTITY.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String character = m.group(3) != null ? NAMED.getOrDefault(m.group(3), m.group()) : code(m);
            m.appendReplacement(out, Matcher.quoteReplacement(character));
        }
        return m.appendTail(out).toString();
    }

    private static String code(Matcher m) {
        int code = m.group(1) != null ? Integer.parseInt(m.group(1)) : Integer.parseInt(m.group(2), 16);
        boolean valid = Character.isValidCodePoint(code) && (code >= 0x20 || code == 9 || code == 10 || code == 13)
                && !(code >= 0xd800 && code < 0xe000);
        return valid ? Character.toString(code) : m.group();
    }
}
