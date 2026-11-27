package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.portabletext.AdocToPortableText.InlineHtml;
import com.calpano.adoc.portabletext.AdocToPortableText.Typography;
import com.calpano.adoc.portabletext.Degradation.Type;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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

    private static final Pattern INDEX_AT = Pattern.compile(
            "</?" + MARK + "(\\d+)(?:" + VALUE + "[^" + VALUES_END + "]*" + VALUES_END + ")?/?>");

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
    /** What AsciiDoc replaces. */
    private static final Pattern BREAK = Pattern.compile("<[bB][rR]\\s*/?>");
    static final Pattern REPLACEABLE = Pattern.compile("\\((?:C|R|TM)\\)|(?:(?<=[ \n])|(?<![^ \n]))--(?=[ \n]|$)|(?<=\\w)--(?=\\w)"
            + "|\\.\\.\\.|(?<=[\\p{L}\\p{N}])'(?=\\p{L})|->|=>|<-|<=");
    private static final Map<String, String> DECORATORS = Map.of(
            "strong", "strong", "emphasis", "em", "monospaced", "code", "mark", "highlight",
            "superscript", "superscript", "subscript", "subscript");
    private static final Map<String, String> ROLES =
            Map.of("underline", "underline", "line-through", "strikeThrough", "highlight", "highlight");
    /** Starts a comment, within the HTML that AsciiDoc may hold, with what there is no AsciiDoc for. */
    static final String NOTE = "<!--pt:block ";
    static final String NOTE_MARK = "<!--pt:mark ";
    static final String NOTE_MARK_END = "<!--/pt:mark-->";

    /**
     * Children of a block, and what their marks stand for.
     *
     * @param note what a note in the text says about the block, or {@code null}
     */
    record Text(List<Node> children, List<ObjectNode> markDefs, Map<String, Object> note) {

        Text(List<Node> children, List<ObjectNode> markDefs) {
            this(children, markDefs, null);
        }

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

        /** @param names of the fields that the values of the tag are; those of attributes start with an at sign */
        record Link(List<String> names) implements Tag {}

        record Annotation(String construct, List<String> names) implements Tag {}

        record Carrier() implements Tag {}

        record Break() implements Tag {}

        record Literal(String text) implements Tag {}

        record Footnote(List<String> names) implements Tag {}

        record Image(List<String> names) implements Tag {}

        /** In it is what takes its place when the schema has nothing for it. */
        record Other(String construct, List<String> names) implements Tag {}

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
    private String flat(String text) {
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
                open.peek().append(tag, 0, values).append(withSigns(tag.substring(values))).append(VALUES_END);
            }
        }
        open.peek().append(text, at, text.length());
        return open.peekLast().toString();
    }

    /** The text with the signs that decorators have, rather than the decorators: they are not meant, as in an address. */
    private String withSigns(String text) {
        return withSigns(text, !reading.isPart());
    }

    private String withSigns(String text, boolean signs) {
        Matcher m = INDEX_AT.matcher(text);
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (m.find()) {
            out.append(text, at, m.start());
            at = m.end();
            if (signs && tags.get(Integer.parseInt(m.group(1))) instanceof Tag.Decorator decorator) {
                out.append(InlineWriting.sign(decorator.name()));
            }
        }
        return out.append(text.substring(at)).toString();
    }

    private String values(String... values) {
        if (values.length == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            out.append(VALUE).append(value == null ? "" : withSigns(value));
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
            case "button" -> other("button", List.of("text"), List.of(text), "strong", "&#91;" + text + "&#93;");
            case "kbd" -> {
                List<String> keys = strings(node.attributes().get("keys"));
                yield other("key", java.util.Collections.nCopies(keys.size(), "keys[]"), keys, "code", String.join("+", keys));
            }
            case "menu" -> {
                List<String> path = new ArrayList<>(List.of(node.attr("menu", "")));
                path.addAll(strings(node.attributes().get("submenus")));
                if (node.attr("menuitem") != null) {
                    path.add(node.attr("menuitem"));
                }
                yield other("menu", java.util.Collections.nCopies(path.size(), "path[]"), path, "strong", String.join(" › ", path));
            }
            case "callout" -> single(new Tag.Literal("<" + text + ">"));
            case "footnote" -> {
                boolean reference = "xref".equals(node.type());
                String id = reference ? node.target() : node.id();
                yield reference
                        ? around(new Tag.Footnote(List.of("anchor", "reference")), text, id, "true")
                        : id != null ? around(new Tag.Footnote(List.of("anchor")), text, id)
                        : around(new Tag.Footnote(List.of()), text);
            }
            case "image" -> {
                if ("icon".equals(node.type())) {
                    Map<String, Object> fields = new LinkedHashMap<>();
                    fields.put("name", node.target());
                    if (node.attr("alt") != null && !node.attr("alt").equals(node.attr("default-alt"))) {
                        fields.put("@alt", node.attr("alt"));
                    }
                    attributes(node, fields);
                    yield other("icon", List.copyOf(fields.keySet()), fields.values().stream().map(String::valueOf).toList(),
                            null, "&#91;" + node.attr("alt", node.target()) + "&#93;");
                }
                Map<String, Object> fields = reading.imageFields(node, node.target());
                attributes(node, fields, "title", "width", "height", "link");
                if (node.attributes().str("id") != null) {
                    fields.put("anchor", node.attributes().str("id"));
                }
                yield single(new Tag.Image(List.copyOf(fields.keySet())),
                        fields.values().stream().map(String::valueOf).toArray(String[]::new));
            }
            case "indexterm" -> {
                Map<String, Object> fields = new LinkedHashMap<>();
                for (String name : List.of("see", "see-also")) {
                    Object value = node.attributes().get(name);
                    if (value != null) {
                        fields.put("@" + name, value instanceof List<?> ? String.join(", ", strings(value)) : value.toString());
                    }
                }
                if ("visible".equals(node.type())) {
                    yield annotated("indexEntry", text, fields);
                }
                List<String> names = new ArrayList<>(fields.keySet());
                List<String> values = new ArrayList<>(fields.values().stream().map(String::valueOf).toList());
                for (String term : strings(node.attributes().get("terms"))) {
                    names.add("terms[]");
                    values.add(withSigns(term, true));
                }
                yield around(new Tag.Other("indexTerm", names), "", values.toArray(new String[0]));
            }
            default -> text;
        };
    }

    private static List<String> strings(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    /** @param names of the fields that the values are */
    private String other(String construct, List<String> names, List<String> values, String mark, String text) {
        String decorator = mark == null ? null : decorator(mark);
        return around(new Tag.Other(construct, names), decorator == null
                ? text : around(new Tag.Decorator(decorator), text), values.toArray(new String[0]));
    }

    private String annotated(String construct, String text, Map<String, Object> fields) {
        return around(new Tag.Annotation(construct, List.copyOf(fields.keySet())), text,
                fields.values().stream().map(String::valueOf).toArray(String[]::new));
    }

    /** Adds the attributes that there are no fields for. */
    private static void attributes(Inline node, Map<String, Object> fields, String... known) {
        Set<String> all = new HashSet<>(List.of(known));
        List<String> options = new ArrayList<>();
        node.attributes().forEach((name, value) -> {
            if (name.endsWith("-option")) {
                options.add(name.substring(0, name.length() - 7));
            } else if (value != null && !name.isEmpty() && !Character.isDigit(name.charAt(0)) && !name.startsWith(":")
                    && !all.contains(name) && !List.of("id", "alt", "default-alt", "imagesdir", "path", "fragment", "refid").contains(name)) {
                fields.put("@" + name, value.toString());
            }
        });
        if (!options.isEmpty()) {
            fields.put("@options", String.join(",", options));
        }
    }

    private String quoted(Inline node, String given) {
        String text = given;
        String type = node.type();
        switch (type) {
            case "asciimath", "latexmath" -> {
                return single(new Tag.Math(type), text);
            }
            case "double" -> text = "&#8220;" + text + "&#8221;";
            case "single" -> text = "&#8216;" + text + "&#8217;";
            default -> {
                // What is left has a decorator, or none.
            }
        }
        List<String> roles = node.role() == null ? List.of() : List.of(node.role().trim().split("\\s+"));
        if (type.equals("monospaced") && roles.contains(Reading.CARRIER_ROLE)) {
            return around(new Tag.Carrier(), text);
        }
        boolean decorators = node.id() == null && type.equals("unquoted")
                && !roles.equals(List.of("highlight")) && roles.stream().allMatch(role -> ROLES.containsKey(role)
                        ? decorator(ROLES.get(role)) != null : reading.options().schema().decorators().contains(role));
        if ((!roles.isEmpty() || node.id() != null) && !decorators && reading.options().schema().annotation("phrase") != null) {
            Map<String, Object> fields = new LinkedHashMap<>();
            String mark = DECORATORS.containsKey(type) ? decorator(DECORATORS.get(type)) : null;
            if (mark != null) {
                fields.put("of", mark);
                text = around(new Tag.Decorator(mark), text);
            }
            if (!roles.isEmpty()) {
                fields.put("role", String.join(" ", roles));
            }
            if (node.id() != null) {
                fields.put("anchor", node.id());
            }
            return annotated("phrase", text, fields);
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
                return anchorObject("anchor", node, "");
            }
            case "bibref" -> {
                return anchorObject("bibliographyAnchor", node, "&#91;" + (node.text() == null ? node.id() : text) + "&#93;");
            }
            case "xref" -> {
                String shown = node.text() != null ? text : node.attr("path") != null ? node.attr("path") : reference(node);
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("href", node.target());
                fields.put("bare", String.valueOf(node.text() == null && isDecorated(shown)));
                fields.put("macro", "xref");
                attributes(node, fields);
                return around(new Tag.Link(List.copyOf(fields.keySet())), shown, strings(fields));
            }
            default -> {
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("href", node.target());
                if (node.attr("title") != null) {
                    fields.put("title", node.attr("title"));
                }
                fields.put("macro", "link");
                attributes(node, fields, "title");
                String role = String.valueOf(fields.getOrDefault("@role", ""));
                boolean bare = role.equals("bare") || role.startsWith("bare ");
                if (bare) {
                    fields.remove("@role");
                    if (role.length() > 5) {
                        fields.put("@role", role.substring(5));
                    }
                }
                fields.put("bare", String.valueOf(bare));
                if (node.id() != null) {
                    fields.put("@id", node.id());
                }
                return around(new Tag.Link(List.copyOf(fields.keySet())), text, strings(fields));
            }
        }
    }

    /** Whether a link to this is taken for a cross reference to another document. */
    static boolean isSource(String href) {
        return !ADDRESS.matcher(href).matches() && Rx.matches(href, "[^?]+\\.adoc(#.*)?");
    }

    private static final Pattern INDEX = Pattern.compile("<" + MARK + "(\\d+)");
    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://.*|(?:mailto|tel|data):.*", Pattern.DOTALL);

    /** Whether a link is taken to show its address. */
    static boolean isBare(String text, String href) {
        return text.equals(href) && Rx.matches(href, "(?:https?|ftp|irc)://.*");
    }

    /** The text without anchors and links, which cannot be in a link. */
    private String withoutAnchors(String text) {
        String result = text;
        Matcher tag = INDEX.matcher(text);
        while (tag.find()) {
            String index = tag.group(1);
            Tag it = tags.get(Integer.parseInt(index));
            String values = "(?:" + VALUE + "[^" + VALUES_END + "]*" + VALUES_END + ")?/?>";
            if (it instanceof Tag.Other other && other.construct().toLowerCase(java.util.Locale.ROOT).endsWith("anchor")) {
                result = without(result, "<" + MARK + index + values + ".*?</" + MARK + index + ">");
            } else if (it instanceof Tag.Link) {
                result = without(result, "</?" + MARK + index + values);
            }
        }
        return result;
    }

    private static String without(String text, String regex) {
        return Pattern.compile(regex, Pattern.DOTALL).matcher(text).replaceAll("");
    }

    /** Whether the text has no tags but for decorators. */
    private boolean isDecorated(String text) {
        Matcher tag = INDEX.matcher(text);
        while (tag.find()) {
            if (!(tags.get(Integer.parseInt(tag.group(1))) instanceof Tag.Decorator)) {
                return false;
            }
        }
        return true;
    }

    private static String[] strings(Map<String, Object> fields) {
        return fields.values().stream().map(String::valueOf).toArray(String[]::new);
    }

    private String anchorObject(String construct, Inline node, String shown) {
        return node.text() == null
                ? around(new Tag.Other(construct, List.of("anchor")), shown, node.id())
                : around(new Tag.Other(construct, List.of("anchor", "text")), shown, node.id(), node.text());
    }

    /** What a cross reference without a text says. */
    private String reference(Inline node) {
        String id = node.attr("refid", "");
        com.calpano.adoc.asciidoctor.Node target = id.isEmpty() ? node.document() : node.document().reference(id);
        String text = null;
        if (target != null && !resolving) {
            resolving = true;
            text = target.referenceText();
            resolving = false;
        }
        // A bracket would end a macro that this is in.
        text = text == null ? null : withoutAnchors(text);
        return text != null ? text.replace("[", "&#91;").replace("]", "&#93;") : id.isEmpty() ? "&#91;^top&#93;" : "&#91;" + id + "&#93;";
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
            } else if (child instanceof ObjectNode object) {
                used.addAll(object.marks());
            }
            kept.add(child);
        }
        return new Text(nested(kept), definitions.stream().filter(it -> used.contains(it.key())).toList(), null);
    }

    /**
     * The marks of each child in the order in which they nest when written, as {@code MarksTree} nests them: those
     * that are open from the child before first, and then those that the most siblings after it share. Where
     * formatting overlaps, as in {@code `_a` b `c_`}, the source nests them otherwise, and the same text would have
     * marks in another order when it is read again.
     */
    private static List<Node> nested(List<Node> children) {
        List<Node> result = new ArrayList<>(children.size());
        List<String> open = new ArrayList<>();
        for (int i = 0; i < children.size(); i++) {
            Node child = children.get(i);
            List<String> marks = marks(child);
            Map<String, Integer> shared = new HashMap<>();
            for (String mark : marks) {
                int count = 1;
                for (int j = i + 1; !ownEach(mark) && j < children.size() && marks(children.get(j)).contains(mark); j++) {
                    count++;
                }
                shared.put(mark, count);
            }
            List<String> needed = new ArrayList<>(new LinkedHashSet<>(marks));
            needed.sort(Comparator.comparingInt(mark -> -shared.get(mark)));
            int depth = 0;
            while (depth < open.size() && !ownEach(open.get(depth)) && needed.remove(open.get(depth))) {
                depth++;
            }
            open.subList(depth, open.size()).clear();
            open.addAll(needed);
            List<String> sorted = List.copyOf(open);
            result.add(sorted.equals(marks) ? child
                    : child instanceof Span span ? span.withMarks(sorted) : ((ObjectNode) child).with("marks", sorted));
        }
        return result;
    }

    /** Superscript and subscript hold no space, and are written anew in each span. */
    private static boolean ownEach(String mark) {
        return mark.equals("superscript") || mark.equals("subscript");
    }

    private static List<String> marks(Node child) {
        return child instanceof Span span ? span.marksOrNone() : child instanceof ObjectNode object ? object.marks() : List.of();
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
        /** Whether links show their address, by key. */
        private final Map<String, Boolean> bares = new HashMap<>();
        private Map<String, Object> note;
        /** Where the text is as it is written, rather than what it is replaced by. */
        private final List<int[]> replaced = new ArrayList<>();
        private final Deque<String> noted = new ArrayDeque<>();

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
                    boolean written = keepsSource() && SOURCES.containsKey(name);
                    if (!name.startsWith("#") && !NAMED.containsKey(name) && isReferenceKept()) {
                        object(reading.match("html", new LinkedHashMap<>(Map.of("html", m.group())), true));
                        continue;
                    }
                    replaced(written, written ? SOURCES.get(name) : entities(m.group()));
                } else if (m.group(9) != null) {
                    html(m.group(9));
                } else {
                    boolean written = keepsSource() && (m.group(5) != null || m.group(6) != null || isBetweenWords(at, m.group(4) != null));
                    replaced(written, m.group(4) != null ? written ? "'" : "’"
                            : m.group(5) != null ? written ? "..." : "…\u200b"
                            : m.group(6) != null ? written ? " -- " : "\u2009—\u2009"
                            : written ? "--" : "—\u200b");
                }
            }
            text.append(source, at, source.length());
            flush();
            if (children.stream().noneMatch(it -> !(it instanceof Span span) || !span.text().isEmpty())) {
                return new Text(List.of(new Span(reading.key(), "", List.of())), List.of(), note);
            }
            definitions.replaceAll(this::withBare);
            Text done = finished(children, definitions);
            return new Text(done.children(), done.markDefs(), note);
        }

        /** The link, with whether it shows its address where that is not what its text says. */
        private ObjectNode withBare(ObjectNode link) {
            Boolean bare = bares.get(link.key());
            var type = reading.options().schema().annotation(link.type());
            if (bare == null || type == null || !type.hasField("bare") || link.string("href") == null) {
                return link;
            }
            StringBuilder shown = new StringBuilder();
            for (Node child : children) {
                if (child instanceof Span span && span.marksOrNone().contains(link.key())) {
                    shown.append(span.text());
                }
            }
            return bare == isBare(shown.toString(), link.string("href")) ? link : link.with("bare", bare);
        }

        private List<String> currentMarks() {
            List<String> current = new ArrayList<>(new LinkedHashSet<>(marks));
            Collections.reverse(current);
            return current;
        }

        private void flush() {
            if (text.length() == 0) {
                return;
            }
            List<String> current = currentMarks();
            int from = 0;
            boolean literals = keepsSource() && !raw && reading.options().schema().annotation("literal") != null;
            Matcher m = literals ? REPLACEABLE.matcher(text) : null;
            while (m != null && m.find()) {
                int start = m.start();
                int end = m.end();
                if (start < from || isReplaced(start, end)) {
                    continue;
                }
                while (start > from && text.charAt(start - 1) > ' ') {
                    start--;
                }
                while (end < text.length() && text.charAt(end) > ' ') {
                    end++;
                }
                if (isReplaced(start, end)) {
                    start = m.start();
                    end = m.end();
                }
                if (reading.match("literal", new LinkedHashMap<>(), true) instanceof ObjectNode literal) {
                    definitions.add(literal);
                    span(text.substring(from, start), current);
                    List<String> all = new ArrayList<>(current);
                    all.add(literal.key());
                    span(text.substring(start, end), all);
                    from = end;
                }
            }
            span(text.substring(from), current);
            replaced.clear();
            text.setLength(0);
        }

        private void span(String string, List<String> current) {
            if (string.isEmpty()) {
                return;
            }
            Node last = children.isEmpty() ? null : children.getLast();
            if (last instanceof Span span && new HashSet<>(span.marksOrNone()).equals(new HashSet<>(current))) {
                children.set(children.size() - 1, span.withText(span.text() + string));
            } else {
                children.add(new Span(reading.key(), string, current));
            }
        }

        private void object(Node object) {
            flush();
            List<String> current = currentMarks();
            var type = object instanceof ObjectNode it ? reading.options().schema().inlineObject(it.type()) : null;
            children.add(current.isEmpty() || type == null || !type.hasField("marks")
                    ? object : ((ObjectNode) object).with("marks", current));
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
                        Map<String, Object> fields = fields(link.names(), values);
                        String href = String.valueOf(fields.get("href"));
                        boolean known = isSource(href) || href.startsWith("#");
                        if ("xref".equals(fields.get("macro")) ? known : !isSource(href)) {
                            fields.remove("macro");
                        }
                        Object bare = fields.remove("bare");
                        link(index, fields);
                        if (bare != null && opened.get(index) != null) {
                            bares.put(opened.get(index), bare.equals("true"));
                        }
                        List<Span> referred = href.startsWith("#") && "true".equals(bare) ? reading.reference(href.substring(1)) : null;
                        String end = "</" + MARK + index + ">";
                        if (referred != null && links > 0 && source.indexOf(end, after) >= 0) {
                            for (Span span : referred) {
                                List<String> all = new ArrayList<>(currentMarks());
                                span.marksOrNone().stream().filter(it -> !all.contains(it)).forEach(all::add);
                                children.add(new Span(reading.key(), span.text(), all));
                            }
                            return source.indexOf(end, after);
                        }
                    }
                }
                case Tag.Annotation annotation -> {
                    flush();
                    if (closing) {
                        String key = opened.remove(index);
                        marks.removeFirstOccurrence(key == null ? "" : key);
                    } else if (reading.match(annotation.construct(), fields(annotation.names(), values), true) instanceof ObjectNode object) {
                        definitions.add(object);
                        marks.push(object.key());
                        opened.put(index, object.key());
                    } else if (annotation.construct().equals("indexEntry")) {
                        reading.lost(Type.INDEX_TERM_DROPPED, "Dropped that a text is a term for the index", null);
                    }
                }
                case Tag.Other other -> {
                    String end = "</" + MARK + index + ">";
                    int to = source.indexOf(end, after);
                    if (!closing && to >= 0) {
                        Node object = reading.match(other.construct(), fields(other.names(), values), true);
                        if (object != null) {
                            object(object);
                            return to + end.length();
                        }
                        dropped(other.construct(), values);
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
                        footnote(source.substring(after, to), fields(footnote.names(), values));
                        return to + end.length();
                    }
                }
                case Tag.Image image -> {
                    image(fields(image.names(), values));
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

        private void dropped(String construct, List<String> values) {
            switch (construct) {
                case "anchor", "bibliographyAnchor" -> reading.lost(Type.ANCHOR_DROPPED,
                        "Dropped the anchor `" + values.getFirst() + "` in a text", null);
                case "indexTerm" -> reading.lost(Type.INDEX_TERM_DROPPED, "Dropped a term for the index", null);
                default -> reading.lost(Type.MACRO_TO_TEXT, "A macro became plain text: the schema has no inline `"
                        + construct + "` object", String.join(" ", values));
            }
        }

        private void link(int index, Map<String, Object> fields) {
            String href = String.valueOf(fields.get("href"));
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

        private void footnote(String converted, Map<String, Object> fields) {
            Text inner = read(converted, false);
            Block content = new Block(Block.TYPE, reading.key(), "normal", inner.children(), inner.markDefs(), null, null, Map.of());
            if (fields.containsKey("reference")) {
                fields.put("reference", true);
            }
            Map<String, Object> all = new LinkedHashMap<>();
            all.put("content", List.of(content.toJson()));
            all.putAll(fields);
            Node object = reading.match("footnote", all, true);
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
                flush();
                displaced.add(object);
                children.add(object);
                return;
            }
            reading.imageAsText(fields);
            text.append("image:").append(fields.get("src")).append('[').append(fields.getOrDefault("alt", "")).append(']');
        }

        /** Whether there is a word, and no space, at both sides. */
        private boolean isBetweenWords(int after, boolean letter) {
            char before = text.length() == 0 ? ' ' : text.charAt(text.length() - 1);
            char next = after < source.length() ? source.charAt(after) : ' ';
            return letter ? Rx.isLetterOrDigit(before) && Rx.isLetter(next)
                    : (Rx.isLetterOrDigit(before) || before == '_') && (Rx.isLetterOrDigit(next) || next == '_');
        }

        /** Whether what is replaced is as it is written. */
        private boolean keepsSource() {
            return reading.options().typography() == Typography.SOURCE && !marks.contains(String.valueOf(decorator("code")));
        }

        private void replaced(boolean written, String by) {
            if (written) {
                replaced.add(new int[] {text.length(), text.length() + by.length()});
            }
            text.append(by);
        }

        private boolean isReplaced(int from, int to) {
            return replaced.stream().anyMatch(it -> it[0] < to && it[1] > from);
        }

        private boolean isReferenceKept() {
            return reading.options().inlineHtml() == InlineHtml.OBJECT && reading.options().schema().inlineObject("html") != null
                    && !keepLines;
        }

        private void html(String tag) {
            String underline = decorator("underline");
            if (tag.startsWith(NOTE) || tag.startsWith(NOTE_MARK) || tag.equals(NOTE_MARK_END)) {
                note(tag);
                return;
            }
            if (BREAK.matcher(tag).matches()) {
                text.append('\n');
                return;
            }
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("html", tag);
            Node object = reading.options().inlineHtml() == InlineHtml.OBJECT ? reading.match("html", fields, true) : null;
            if (object != null) {
                object(object);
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

        private void note(String tag) {
            flush();
            if (tag.equals(NOTE_MARK_END)) {
                marks.removeFirstOccurrence(noted.isEmpty() ? "" : noted.pop());
                return;
            }
            Object json;
            try {
                json = Json.parse(tag.substring(tag.indexOf(' ') + 1, tag.length() - 3));
            } catch (IllegalArgumentException e) {
                return;
            }
            if (!(json instanceof Map<?, ?> map)) {
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> fields = (Map<String, Object>) map;
            if (tag.startsWith(NOTE)) {
                note = fields;
            } else if (fields.get("decorator") instanceof String decorator) {
                marks.push(decorator);
                noted.push(decorator);
            } else if (Node.of(fields) instanceof ObjectNode definition) {
                ObjectNode keyed = definition.withKey(reading.key());
                definitions.add(keyed);
                marks.push(keyed.key());
                noted.push(keyed.key());
            }
        }
    }

    /** The fields that the values of a tag are. */
    private static Map<String, Object> fields(List<String> names, List<String> values) {
        Map<String, Object> fields = new LinkedHashMap<>();
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (int i = 0; i < java.lang.Math.min(values.size(), names.size()); i++) {
            String name = names.get(i);
            if (name.startsWith("@")) {
                attributes.put(name.substring(1), values.get(i));
            } else if (name.endsWith("[]")) {
                @SuppressWarnings("unchecked")
                List<Object> all = (List<Object>) fields.computeIfAbsent(name.substring(0, name.length() - 2), it -> new ArrayList<>());
                all.add(values.get(i));
            } else {
                fields.put(name, values.get(i));
            }
        }
        if (!attributes.isEmpty()) {
            fields.put("attributes", attributes);
        }
        return fields;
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
        int at = 0;
        while (m.find()) {
            String character = m.group(3) != null ? NAMED.getOrDefault(m.group(3), m.group()) : code(m);
            out.append(text, at, m.start()).append(character);
            at = m.end();
        }
        return out.append(text, at, text.length()).toString();
    }

    private static String code(Matcher m) {
        int code = m.group(1) != null ? Integer.parseInt(m.group(1)) : Integer.parseInt(m.group(2), 16);
        boolean valid = Character.isValidCodePoint(code) && (code >= 0x20 || code == 9 || code == 10 || code == 13)
                && !(code >= 0xd800 && code < 0xe000);
        return valid ? Character.toString(code) : m.group();
    }
}
