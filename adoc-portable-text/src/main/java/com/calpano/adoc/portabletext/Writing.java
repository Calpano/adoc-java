package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.portabletext.Degradation.Type;
import com.calpano.adoc.portabletext.InlineWriting.Care;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Writes one document. */
final class Writing {

    private static final List<String> HEADINGS = List.of("h1", "h2", "h3", "h4", "h5", "h6");
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");
    private static final Pattern DIRECTIVE = Pattern.compile("(?<=\\A|\\n)(?=\\\\?(?:"
            + "include::[^\\s\\[](?:[^\\[\n]*[^\\s\\[])?\\[.*|(?:ifdef|ifndef|ifeval|endif)::\\S*?\\[.*)\\](?=\\n|\\z))");
    /** What an object that is JSON starts with. */
    private static final String CARRIER = "[source," + Reading.CARRIER_LANGUAGE + "]\n";

    /** Ends a list, so that the next one is not part of it. */
    static final String LIST_END = "//-";
    /** Attributes that would change how the rest of a document is read, which parts of it are not. */
    private static final Set<String> WHOLE = Set.of("doctype", "backend", "doctitle", "title");
    private static final List<String> TEXT_FIELDS = List.of("title", "titleContent", "anchor", "attributes");

    /** How many lists of each kind what is written now is in, which their markers tell apart. */
    record Chain(int bullets, int numbers, int definitions) {
        static final Chain NONE = new Chain(0, 0, 0);
    }

    private final PortableTextToAdoc.Options options;
    private final Renderers renderers;
    private final AdocToPortableText.Options back;
    private final List<Degradation> degradations = new ArrayList<>();
    private final Map<Node, String> paths = new IdentityHashMap<>();
    private final Map<String, List<Node>> read = new HashMap<>();
    private final boolean trusting;
    private final Set<Integer> carried;
    /** What automatic references say, by id. */
    private final Map<String, List<Span>> references = new HashMap<>();
    private final Set<String> knownStyles = new HashSet<>();
    /** How deep in tables, and in anything else, what is written now is. */
    private int tables;
    private int depth;
    private final Set<String> titles = new HashSet<>();
    private int section;
    /** How deep a cell with a document of its own is. */
    private int cell = -1;
    /** Whether this is a man page whose name is not written yet. */
    private boolean manpage;
    /** Whether there is nothing but attributes before this. */
    private boolean entriesOnly;
    /** Whether a quote that is blocks of text is before this. */
    private boolean afterQuote;
    private Chain chain = Chain.NONE;
    /** The attributes that are set where this is, as lines. */
    private final Map<String, String> entries = new LinkedHashMap<>();
    /** The footnotes up to here that can be referred to, as macros. */
    private String footnotes = "";

    /**
     * @param trusting whether automatic references are taken to say what their text is
     * @param carried the nodes to write as JSON, by their number
     */
    Writing(PortableTextToAdoc.Options options, List<? extends Node> nodes, boolean trusting, Set<Integer> carried) {
        this.trusting = trusting;
        this.carried = carried;
        this.options = options;
        renderers = options.renderers();
        Set<String> styles = new LinkedHashSet<>(AdocSchema.DEFAULT.styles());
        Set<String> decorators = new LinkedHashSet<>(AdocSchema.DEFAULT.decorators());
        names(nodes, styles, decorators);
        knownStyles.addAll(styles);
        Schema schema = AdocSchema.DEFAULT
                .withStyles(styles.toArray(new String[0]))
                .withDecorators(decorators.toArray(new String[0]));
        back = AdocToPortableText.Options.defaults()
                .withSchema(schema)
                .withKeys(com.calpano.portabletext.Keys.counting())
                .withAsciidoctor(Asciidoctor.Options.defaults());
    }

    /** The names that can be roles, so that reading finds them again. */
    private void names(Object value, Set<String> styles, Set<String> decorators) {
        switch (value) {
            case Block block -> {
                if (block.style() != null && NAME.matcher(block.style()).matches()) {
                    styles.add(block.style());
                }
                for (Node child : block.children()) {
                    if (child instanceof Span span) {
                        span.marksOrNone().stream().filter(mark -> block.markDef(mark) == null
                                && NAME.matcher(mark).matches()).forEach(decorators::add);
                    } else {
                        names(child, styles, decorators);
                    }
                }
                refer(block);
                names(block.more().values(), styles, decorators);
            }
            case ObjectNode object -> object.fields().values().forEach(it -> names(it, styles, decorators));
            case Iterable<?> list -> list.forEach(it -> names(it, styles, decorators));
            case Map<?, ?> map -> {
                @SuppressWarnings("unchecked")
                Node node = Node.of((Map<String, Object>) map);
                if (node != null) {
                    names(node, styles, decorators);
                }
            }
            case null, default -> {
                // It has no names.
            }
        }
    }

    /** Remembers what the automatic references in this say; those before it may say something else. */
    void refer(Block block) {
        for (ObjectNode definition : block.markDefsOrNone()) {
            String href = definition.string("href");
            if (trusting && href != null && href.startsWith("#") && Boolean.TRUE.equals(definition.get("bare"))) {
                List<Span> shown = block.children().stream().filter(Span.class::isInstance).map(Span.class::cast)
                        .filter(span -> span.marksOrNone().contains(definition.key()))
                        .map(span -> new Span(null, span.text(), span.marksOrNone().stream()
                                .filter(mark -> block.markDef(mark) == null).toList())).toList();
                List<Span> before = references.put(href.substring(1), shown);
                if (before != null && !before.equals(shown)) {
                    read.clear();
                }
            }
        }
    }

    List<Degradation> degradations() {
        return degradations;
    }

    Renderers renderers() {
        return renderers;
    }

    void lost(Type type, String message, String snippet, String path) {
        degradations.add(new Degradation(type, message, snippet == null ? null : Degradation.shorten(snippet), path));
    }

    /** Whether a cross reference to this would find a section by its title. */
    boolean isTitle(String text) {
        return titles.contains(text);
    }

    boolean declares(String type, boolean inline) {
        Schema schema = options.schema() == null ? AdocSchema.DEFAULT : options.schema();
        return (inline ? schema.inlineObject(type) : schema.blockObject(type)) != null;
    }

    String write(List<? extends Node> nodes) {
        for (int i = 0; i < nodes.size(); i++) {
            paths.put(nodes.get(i), "[" + i + "]");
            if (nodes.get(i) instanceof Block block && HEADINGS.contains(block.styleOrNormal())) {
                titles.add(com.calpano.portabletext.PortableText.toPlainText(block));
            }
        }
        return nodes(nodes);
    }

    /** Whether nobody else writes any of this. */
    boolean isOurs(List<? extends Node> nodes) {
        return renderers.equals(Renderers.defaults()) && nodes.stream().noneMatch(Span.class::isInstance);
    }

    /** The number of the first node that is another one when all is read, or -1. */
    int difference(List<? extends Node> nodes, String adoc) {
        List<Node> read = AdocToPortableText.convert(adoc, back);
        if (Canonical.same(nodes, read)) {
            return -1;
        }
        for (int i = 0; i < Math.min(nodes.size(), read.size()); i++) {
            if (!Canonical.same(List.of(nodes.get(i)), List.of(read.get(i)))) {
                return i;
            }
        }
        return Math.min(nodes.size(), read.size());
    }

    /** What is in an object. */
    String nested(List<? extends Node> nodes) {
        Chain outer = chain;
        chain = Chain.NONE;
        String text = within(() -> nodes(nodes));
        chain = outer;
        return text;
    }

    private <T> T within(Supplier<T> content) {
        int outerSection = section;
        depth++;
        T result = content.get();
        depth--;
        section = outerSection;
        return result;
    }

    Chain chain() {
        return chain;
    }

    /** What is in an item of a list, whose lists are in this many. */
    List<Piece> attached(List<? extends Node> nodes, Chain inner) {
        Chain outer = chain;
        chain = inner;
        List<Piece> pieces = within(() -> pieces(nodes));
        chain = outer;
        return pieces;
    }

    // ------------------------------------------------------------------ reading back

    /** What the text is when it is read: at the start of a document, or after a paragraph. */
    List<Node> read(String adoc, boolean first) {
        List<String> before = new ArrayList<>();
        if (!entries.isEmpty()) {
            before.add(String.join("\n", entries.values()));
        }
        if (!first) {
            before.add("x" + footnotes);
        }
        before.add(adoc);
        String whole = String.join("\n\n", before);
        String where = section + " " + Math.min(depth, 1) + " " + first + " ";
        return read.computeIfAbsent(where + whole, it -> {
            List<Node> nodes = new Reading(back, section, depth, first, references).read(whole);
            int from = (entries.isEmpty() || nodes.isEmpty() || !nodes.getFirst().type().equals("document-attributes") ? 0 : 1)
                    + (first ? 0 : 1);
            return nodes.subList(Math.min(from, nodes.size()), nodes.size());
        });
    }

    boolean survives(List<? extends Node> nodes, String adoc, boolean first) {
        return Canonical.same(nodes, read(adoc, first));
    }

    /** The same for a table in one, which is another one outside. */
    private boolean survivesInTable(ObjectNode object, String adoc) {
        List<Node> back = read("[%noheader,cols=1]\n|===\na|\n" + adoc.replace("|", "\\|") + "\n|===", true);
        if (back.size() != 1 || !(back.getFirst() instanceof ObjectNode table) || table.objects("rows").size() != 1) {
            return false;
        }
        ObjectNode row = table.objects("rows").getFirst();
        return Canonical.same(List.of(object), row.objects("cells").getFirst().nodes("value"));
    }

    /** Whether an inline object comes back from its text, between other text. */
    boolean survives(ObjectNode given, String adoc) {
        ObjectNode object = given.get("marks") == null ? given : given.with("marks", null);
        List<Node> back = read("x " + adoc + " x", true);
        return back.size() == 1 && back.getFirst() instanceof Block block && block.children().size() == 3
                && Canonical.same(List.of(object), List.of(block.children().get(1)));
    }

    String footnotes() {
        return footnotes;
    }

    /** Goes back to where only these footnotes were. */
    String footnotes(String before) {
        String now = footnotes;
        footnotes = before;
        return now;
    }

    boolean isFootnote(String id) {
        return footnotes.contains(" footnote:" + id + "[");
    }

    /** Remembers the footnotes in this block that others may refer to. */
    private void note(Block block) {
        for (Node child : block.children()) {
            if (child instanceof ObjectNode object && object.type().equals("footnote") && object.string("anchor") != null
                    && !Boolean.TRUE.equals(object.get("reference")) && !isFootnote(object.string("anchor"))) {
                List<Node> content = object.nodes("content");
                String text = content.size() == 1 && content.getFirst() instanceof Block inner
                        ? com.calpano.portabletext.PortableText.toPlainText(inner) : "x";
                String macro = new InlineWriting(this, Care.EVERYTHING, null).footnote(object, Care.PLAIN);
                footnotes += " " + (macro == null ? "footnote:" + object.string("anchor") + "[" + text + "]" : macro);
            }
        }
    }

    /** Whether nobody else writes this, so that it can be read back. */
    boolean ours(Node node) {
        return renderers.hardBreak() == null && switch (node) {
            case Block block -> !renderers.styles().containsKey(block.styleOrNormal())
                    && block.children().stream().allMatch(child -> child instanceof Span span
                            ? span.marksOrNone().stream().noneMatch(mark -> renderers.marks().containsKey(
                                    block.markDef(mark) == null ? mark : block.markDef(mark).type()))
                            : !renderers.types().containsKey(child.type()) && renderers.unknownType() == null);
            case ObjectNode object -> renderers.equals(Renderers.defaults());
            case Span span -> true;
        };
    }

    // ------------------------------------------------------------------ nodes

    /** @param list whether what follows it could go on with it */
    record Piece(Node from, Node to, String text, boolean list) {

        boolean isItems() {
            return from instanceof Block block && block.isListItem();
        }
    }

    private String nodes(List<? extends Node> nodes) {
        return joined(pieces(nodes));
    }

    private List<Piece> pieces(List<? extends Node> nodes) {
        nodes.forEach(node -> paths.putIfAbsent(node, ""));
        List<Piece> pieces = new ArrayList<>();
        List<Node> quote = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            Node node = nodes.get(i);
            if (isCarried(node)) {
                endQuote(quote, pieces);
                pieces.add(new Piece(node, node, carrier(node), false));
                continue;
            }
            if (node instanceof Block block && block.isListItem()) {
                endQuote(quote, pieces);
                int to = i + 1;
                while (to < nodes.size() && nodes.get(to) instanceof Block next && next.isListItem() && !isCarried(next)) {
                    to++;
                }
                List<Block> items = nodes.subList(i, to).stream().map(Block.class::cast).toList();
                pieces.addAll(new ListWriting(this, items).pieces());
                i = to - 1;
                continue;
            }
            if (node instanceof Block block && "blockquote".equals(block.style())
                    && !renderers.styles().containsKey("blockquote")) {
                quote.add(block);
                continue;
            }
            endQuote(quote, pieces);
            entriesOnly = pieces.stream().allMatch(it -> it.from().type().equals("document-attributes"));
            afterQuote = !pieces.isEmpty() && pieces.getLast().to() instanceof Block block && "blockquote".equals(block.style());
            boolean title = pieces.size() == 1 && (depth == 0 || depth == cell) && pieces.getFirst().from() instanceof Block block
                    && "h1".equals(block.style()) && isTitle(pieces.getFirst());
            String header = title && node instanceof ObjectNode object && object.type().equals("document-attributes")
                    ? header(object, (Block) pieces.getFirst().from(), pieces.getFirst().text()) : null;
            String text = header != null ? header : node(node, pieces.isEmpty() && depth == 0);
            if (!text.isEmpty()) {
                pieces.add(new Piece(node, node, text, node.type().equals("definition-list") && !text.startsWith(CARRIER)));
            }
            if (node instanceof ObjectNode object && object.type().equals("document-attributes")) {
                set(object);
            }
        }
        endQuote(quote, pieces);
        return pieces;
    }

    private boolean isCarried(Node node) {
        String path = paths.get(node);
        return depth == 0 && !carried.isEmpty() && path != null && Rx.matches(path, "\\[\\d+]")
                && carried.contains(Integer.parseInt(path.substring(1, path.length() - 1)));
    }

    private String joined(List<Piece> pieces) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pieces.size(); i++) {
            String text = pieces.get(i).text();
            // A list that follows a term without a description would be its description.
            if (i + 1 < pieces.size() && pieces.get(i + 1).list() && isOpen(pieces.get(i))) {
                text = group(Reading.ATTACHED_ROLE, text);
            }
            if (i > 0) {
                Piece before = pieces.get(i - 1);
                Piece piece = pieces.get(i);
                String spacing = renderers.blockSpacing() == null
                        ? null : renderers.blockSpacing().render(before.to(), piece.from());
                out.append(spacing != null ? spacing : separator(before, piece, i == 1));
            }
            out.append(text);
        }
        return out.toString();
    }

    private static boolean isTitle(Piece piece) {
        return piece.text().startsWith("= ") || piece.text().contains("\n= ");
    }

    private String separator(Piece before, Piece piece, boolean second) {
        // What starts with a line of attributes, or is a list, would go on with the list.
        boolean joins = before.list() && (piece.list() || !(piece.from() instanceof Block) || isOpen(before)
                || piece.text().startsWith("[") || piece.text().startsWith(".") || piece.text().startsWith(":"));
        if (joins) {
            return "\n\n" + LIST_END + "\n\n";
        }
        boolean header = second && (depth == 0 || depth == cell) && before.from() instanceof Block block && "h1".equals(block.style())
                && isTitle(before);
        return header && piece.from().type().equals("document-attributes") && !piece.text().startsWith(CARRIER) ? "\n" : "\n\n";
    }

    /** Whether this ends with a term that has no description. */
    private static boolean isOpen(Piece piece) {
        if (!piece.list() || !(piece.from() instanceof ObjectNode object)) {
            return false;
        }
        List<ObjectNode> items = object.objects("items");
        return !items.isEmpty() && items.getLast().nodes("content").isEmpty();
    }

    /** A block around other blocks that is not there when it is read. */
    static String group(String role, String text) {
        return "[." + role + "]\n" + open(text);
    }

    private static String open(String text) {
        boolean nested = Arrays.stream(text.split("\n")).anyMatch(line -> line.stripTrailing().equals("--"));
        return nested ? fenced('~', text) : text.isEmpty() ? "--\n--" : "--\n" + text + "\n--";
    }

    private void set(ObjectNode object) {
        for (ObjectNode entry : object.objects("entries")) {
            String name = entry.string("name");
            manpage |= "doctype".equals(name) && "manpage".equals(entry.string("value"));
            if (name != null && !WHOLE.contains(name)) {
                entries.remove(name);
                entries.put(name, entry(entry));
            }
        }
    }

    private static String entry(ObjectNode entry) {
        String value = entry.string("value");
        return value == null ? ":!" + entry.string("name") + ":"
                : (":" + entry.string("name") + ": " + value.replace("\n", " \\\n")).stripTrailing();
    }

    private void endQuote(List<Node> quote, List<Piece> pieces) {
        if (quote.isEmpty()) {
            return;
        }
        List<String> paragraphs = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < quote.size(); i++) {
            Block block = (Block) quote.get(i);
            depth++;
            String text = text(block.withStyle("normal"), false, pathOf(block));
            depth--;
            if (text.startsWith(CARRIER)) {
                quotePiece(quote, start, i, paragraphs, pieces);
                pieces.add(new Piece(block, block, carrier(block), false));
                start = i + 1;
            } else {
                paragraphs.add(text);
            }
        }
        quotePiece(quote, start, quote.size(), paragraphs, pieces);
        quote.clear();
    }

    private void quotePiece(List<Node> quote, int from, int to, List<String> paragraphs, List<Piece> pieces) {
        if (from < to) {
            pieces.add(new Piece(quote.get(from), quote.get(to - 1), fenced('_', String.join("\n\n", paragraphs)), false));
        }
        paragraphs.clear();
    }

    String pathOf(Node node) {
        return paths.get(node);
    }

    private String node(Node node, boolean first) {
        return switch (node) {
            case Block block -> block(block, first);
            case ObjectNode object -> object(object, first);
            // A span outside a block is not Portable Text, but it is text.
            case Span span -> block(Block.of("normal", span), first);
        };
    }

    // ------------------------------------------------------------------ blocks of text

    private String block(Block block, boolean first) {
        String style = block.styleOrNormal();
        Renderers.StyleRenderer renderer = renderers.styles().get(style);
        if (renderer != null) {
            return renderer.render(block, new InlineWriting(this, Care.PLAIN, pathOf(block)).write(block, false));
        }
        return text(block, first, pathOf(block));
    }

    private String text(Block block, boolean first, String path) {
        if (!block.type().equals(Block.TYPE)) {
            return carrier(block);
        }
        refer(block);
        String style = block.styleOrNormal();
        int heading = HEADINGS.indexOf(style);
        Map<String, Object> more = new LinkedHashMap<>(block.more());
        Map<String, Object> note = new LinkedHashMap<>();
        for (String name : block.more().keySet()) {
            if (!isWritten(name, more)) {
                note.put(name, more.remove(name));
            }
        }
        Object special = attributesOf(block.more()).get("style");
        if (heading == 0 && !first && depth == 0 && entriesOnly && (special == null || special.equals("section"))) {
            // It would be the title of the document.
            return carrier(block);
        }
        Block said = block.withMore(more);
        if (heading < 0 && !style.equals("normal") && !(knownStyles.contains(style) && NAME.matcher(style).matches())) {
            note.put("style", style);
            said = said.withStyle("normal");
        }
        String last = null;
        int before = degradations.size();
        for (Care care : Care.values()) {
            degradations.subList(before, degradations.size()).clear();
            last = text(said, heading, first, care, path, note);
            if (!ours(block) || survives(List.of(block), last, first)) {
                return accepted(block, last, heading, first);
            }
        }
        if (renderers.unknownType() != null) {
            lost(Type.TEXT_ALTERED, "A text is not read back as it is", block.children().toString(), path);
            return last;
        }
        // All of it in a note, then, with the text for people.
        for (Block shown : List.of(said, plain(block))) {
            int level = shown == said ? heading : -1;
            String without = text(shown, level, first, Care.EVERYTHING, path, Map.of());
            last = text(shown, level, first, Care.EVERYTHING, path, shown(all(block), without, first));
            if (survives(List.of(block), last, first)) {
                return accepted(block, last, heading, first);
            }
        }
        degradations.subList(before, degradations.size()).clear();
        return carrier(block);
    }

    private static boolean isWritten(String name, Map<String, Object> more) {
        Object value = more.get(name);
        return switch (name) {
            case "title", "anchor" -> value instanceof String text && !text.isEmpty();
            case "titleContent" -> more.get("title") instanceof String title && isContent(title, value);
            case "attributes" -> value instanceof Map<?, ?> map && !map.isEmpty();
            default -> false;
        };
    }

    /** Whether the content of a title says the same as its text. */
    private static boolean isContent(String text, Object content) {
        return content instanceof List<?> list && list.size() == 1 && blockOf(list.getFirst()) != null
                && text.equals(plainText(blockOf(list.getFirst())));
    }

    private static Block blockOf(Object value) {
        if (value instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> json = (Map<String, Object>) map;
            return Node.of(json) instanceof Block block ? block : null;
        }
        return value instanceof Block block ? block : null;
    }

    private static String plainText(Block block) {
        StringBuilder out = new StringBuilder();
        for (Node child : block.children()) {
            out.append(child instanceof Span span ? span.text() : "");
        }
        return out.toString();
    }

    /** The text of the block alone. */
    static Block plain(Block block) {
        return Block.of("normal", Span.of(com.calpano.portabletext.PortableText.toPlainText(block).strip()));
    }

    /** A note that says all that a block is. */
    static Map<String, Object> all(Block block) {
        Map<String, Object> note = new LinkedHashMap<>(Canonical.of(block).toJson());
        note.remove("_type");
        note.remove("_key");
        note.remove("style", "normal");
        return note;
    }

    /** The note, with the text that it is for. @param adoc the block without the note */
    Map<String, Object> shown(Map<String, Object> note, String adoc, boolean first) {
        List<Node> nodes = read(adoc, first);
        Map<String, Object> all = new LinkedHashMap<>(note);
        all.put("shown", nodes.isEmpty() || !(nodes.getFirst() instanceof Block block)
                ? "" : com.calpano.portabletext.PortableText.toPlainText(block));
        return all;
    }

    private String accepted(Block block, String text, int heading, boolean first) {
        note(block);
        if (heading >= 0 && depth == 0 && !isDiscrete(block, heading, first)) {
            section = heading;
        }
        return text;
    }

    private static Map<String, Object> attributesOf(Map<String, Object> fields) {
        if (fields.get("attributes") instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> attributes = (Map<String, Object>) map;
            return attributes;
        }
        return Map.of();
    }

    private boolean isDiscrete(Block block, int heading, boolean first) {
        Object style = attributesOf(block.more()).get("style");
        return "discrete".equals(style) || "float".equals(style) || style == null && !Reading.isSection(heading, first, section, depth);
    }

    private String text(Block block, int heading, boolean first, Care care, String path, Map<String, Object> note) {
        StringBuilder out = new StringBuilder(title(block.more(), care, path));
        Map<String, Object> attributes = new LinkedHashMap<>(attributesOf(block.more()));
        String style = block.styleOrNormal();
        if (heading >= 0) {
            if (isDiscrete(block, heading, first)) {
                attributes.putIfAbsent("style", "discrete");
            } else if ("section".equals(attributes.get("style"))) {
                attributes.remove("style");
            }
        } else if (!style.equals("normal")) {
            attributes.put("role", attributes.containsKey("role") ? style + " " + attributes.get("role") : style);
        }
        Object anchor = block.more().get("anchor");
        out.append(AttributeLine.of("", anchor instanceof String it ? it : null, attributes));
        if (heading >= 0) {
            out.append("=".repeat(heading + 1)).append(' ');
        }
        String text = new InlineWriting(this, care, path).write(block, heading >= 0);
        return out.append(note(note)).append(text).toString();
    }

    /** What there is no AsciiDoc for, as a comment in the HTML that AsciiDoc may hold. */
    static String note(Map<String, Object> note) {
        return note.isEmpty() ? "" : comment(InlineReading.NOTE, note);
    }

    static String comment(String start, Map<String, Object> json) {
        String text = Json.write(json).replace("<", "\\u003c").replace(">", "\\u003e").replace("|", "\\u007c")
                .replace("!", "\\u0021").replace("::", ":\\u003a").replace(";;", ";\\u003b").replace("]", "\\]");
        return "pass:[" + start + text + "-->]";
    }

    /** The line for a title, or nothing. */
    String title(Map<String, Object> fields, Care care, String path) {
        if (!(fields.get("title") instanceof String title)) {
            return "";
        }
        return "." + inline(title, fields.get("titleContent"), care, path) + "\n";
    }

    private String inline(String text, Object content, Care care, String path) {
        Block block = isContent(text, content) ? blockOf(((List<?>) content).get(0)) : InlineWriting.blockOf(text);
        return new InlineWriting(this, care, path).write(block, true);
    }

    void accepted(Block block) {
        note(block);
    }

    void in(Chain inner, Runnable content) {
        Chain outer = chain;
        chain = inner;
        content.run();
        chain = outer;
    }

    String carrier(Node node) {
        return CARRIER + "----\n" + Json.write(node) + "\n----";
    }

    // ------------------------------------------------------------------ objects

    private String object(ObjectNode object, boolean first) {
        Renderers.TypeRenderer renderer = renderers.types().get(object.type());
        if (renderer != null) {
            return renderer.render(object, false, this::nested);
        }
        if (object.type().equals("manpage-name") && manpage && depth == 0 && object.string("title") != null
                && object.string("purpose") != null && declares(object.type(), false)) {
            // It is the header of a whole document only.
            manpage = false;
            String title = object.string("title");
            String anchor = object.string("anchor");
            boolean made = anchor == null || anchor.equals("_" + title.toLowerCase(java.util.Locale.ROOT).replace(' ', '_'));
            return "== " + title + (made ? "" : " [[" + anchor + "]]")
                    + "\n\n" + InlineWriting.strings(object.get("names")).stream().collect(java.util.stream.Collectors.joining(", "))
                    + " - " + object.string("purpose");
        }
        if (object.type().equals("quote") && afterQuote && object.fields().keySet().equals(Set.of("content"))
                && declares("quote", false) && ours(object)) {
            List<Node> paragraphs = object.nodes("content");
            String text = fenced('_', nested(paragraphs));
            List<Node> styled = paragraphs.stream().filter(it -> it instanceof Block block && block.styleOrNormal().equals("normal")
                    && !block.isListItem()).map(it -> (Node) ((Block) it).withStyle("blockquote")).toList();
            if (styled.size() == paragraphs.size() && survives(styled, text, first)) {
                return text;
            }
        }
        if (declares(object.type(), false)) {
            int before = degradations.size();
            String outer = footnotes;
            for (Supplier<List<String>> way : ways(object)) {
                degradations.subList(before, degradations.size()).clear();
                footnotes = outer;
                List<String> texts = way.get();
                String inner = footnotes(outer);
                for (String text : texts) {
                    if (!ours(object) || (tables > 0 && object.type().equals("table")
                            ? survivesInTable(object, text) : survives(List.of(object), text, first))) {
                        footnotes = inner;
                        return text;
                    }
                }
            }
            degradations.subList(before, degradations.size()).clear();
        }
        return renderers.unknownType() != null
                ? renderers.unknownType().render(object, false, this::nested)
                : carrier(object);
    }

    private static String trimmed(String text) {
        return Rx.replace(Rx.replace(text.replace("\r\n", "\n"), "[ \\t]+(?=\\n|\\z)", ""), "\\A\\n+|\\n+\\z", "");
    }

    /** Ways to write the object, the best first. */
    private List<Supplier<List<String>>> ways(ObjectNode object) {
        return switch (object.type()) {
            case "definition-list" -> definitions(object);
            case "table" -> new TableWriting(this, object).ways();
            default -> List.of(() -> candidates(object));
        };
    }

    private List<String> candidates(ObjectNode object) {
        return switch (object.type()) {
            case "code" -> verbatim(object, "code");
            case "html" -> verbatim(object, "html");
            case "math" -> verbatim(object, "formula");
            case "horizontal-rule" -> titled(object, "'''", "");
            case "page-break" -> titled(object, "<<<", "");
            case "toc" -> titled(object, "toc::[]", "");
            case "document-attributes" -> header(object);
            case "manpage-name" -> List.of();
            case "image" -> images(object);
            case "video", "audio" -> object.string("src") == null ? List.of() : titled(object,
                    object.type() + "::" + object.string("src") + "[" + media(object) + "]", "");
            case "callout" -> callout(object);
            case "example" -> {
                Map<String, Object> attributes = attributesOf(object.fields());
                Object options = attributes.get("options");
                yield container(Boolean.TRUE.equals(object.get("collapsible")) ? object.with("attributes", with(attributes,
                        "options", options == null ? "collapsible" : "collapsible," + options)) : object, '=', "example");
            }
            case "sidebar" -> container(object, '*', "sidebar");
            case "open" -> container(object, '-', "open");
            case "quote" -> {
                List<String> all = new ArrayList<>(container(object, '_', "quote"));
                Map<String, Object> attributes = attributesOf(object.fields());
                all.addAll(container(object.with("attributes", with(attributes, "role", Reading.QUOTE_ROLE)), '_', "quote"));
                yield all;
            }
            case "verse" -> verse(object);
            default -> List.of();
        };
    }

    /** What is in a header below the title, or {@code null} when it is not read as it is. */
    private String header(ObjectNode object, Block title, String above) {
        for (String text : header(object)) {
            if (renderers.types().containsKey(object.type()) || depth > 0 || Canonical.same(List.of(title, object),
                    new Reading(back, 0, 0, true, references).read(above + "\n" + text))) {
                return renderers.types().containsKey(object.type()) ? null : text;
            }
        }
        return null;
    }

    private List<String> header(ObjectNode object) {
        List<String> lines = new ArrayList<>();
        String author = object.string("author");
        boolean refers = author != null && author.contains("{");
        for (ObjectNode entry : object.objects("entries")) {
            if (entry.string("name") == null) {
                return List.of();
            }
            lines.add(entry(entry));
        }
        List<String> people = new ArrayList<>();
        if (author != null) {
            people.add(author);
        }
        if (object.string("revision") != null) {
            people.add(object.string("revision"));
        }
        lines.addAll(refers ? lines.size() : 0, people);
        return people.isEmpty() ? List.of(String.join("\n", lines))
                : List.of(String.join("\n", lines), String.join("\n", lines));
    }

    private List<String> images(ObjectNode object) {
        String src = object.string("src");
        if (src == null) {
            return List.of();
        }
        List<String> all = new ArrayList<>();
        for (String each : sources(src)) {
            all.addAll(titled(object, "image::" + each + "[" + InlineWriting.imageAttributes(object, false) + "]", ""));
        }
        all.addAll(titled(object.with("attributes", with(attributesOf(object.fields()), "imagesdir", "")),
                "image::" + src + "[" + InlineWriting.imageAttributes(object, false) + "]", ""));
        return all;
    }

    private static Map<String, Object> with(Map<String, Object> map, String name, Object value) {
        Map<String, Object> all = new LinkedHashMap<>(map);
        all.put(name, value);
        return all;
    }

    /** The address, and what it is within the directory that images are in here. */
    List<String> sources(String src) {
        String entry = entries.get("imagesdir");
        String directory = entry == null || entry.startsWith(":!") ? "" : entry.substring(":imagesdir:".length()).strip();
        directory = directory.isEmpty() || directory.endsWith("/") ? directory : directory + "/";
        List<String> all = new ArrayList<>();
        for (String each : !directory.isEmpty() && src.startsWith(directory) ? List.of(src.substring(directory.length()), src) : List.of(src)) {
            if (each.isEmpty()) {
                all.add("{empty}");
            }
            if (each.contains("%20")) {
                all.add(each.replace("%20", " "));
            }
            all.add(each);
        }
        return all;
    }

    /** With the content between delimiters, or just below the line of attributes. */
    private List<String> container(ObjectNode object, char sign, String name) {
        List<Node> content = object.nodes("content");
        boolean isCredited = object.string("attribution") != null || object.string("citetitle") != null;
        String style = isCredited ? name : "";
        if ("simple".equals(object.string("contentModel"))) {
            if (content.size() != 1 || !Reading.isPlain(content.getFirst())) {
                return List.of();
            }
            return credited(object, nested(content), name);
        }
        String inner = nested(content);
        List<String> all = new ArrayList<>(credited(object, sign == '-' ? open(inner) : fenced(sign, inner), style));
        if (sign == '-') {
            all.addAll(titled(object, fenced('~', inner), style));
        }
        return all;
    }

    /** With who said it, as it is and, if need be, as text that is read. */
    private List<String> credited(ObjectNode object, String body, String style) {
        List<String> names = List.of("attribution", "citetitle").stream().filter(it -> object.string(it) != null).toList();
        if (names.isEmpty()) {
            return titled(object, body, style);
        }
        List<String> all = new ArrayList<>();
        for (Care care : Care.values()) {
            for (boolean substituted : new boolean[] {false, true}) {
                List<String> parts = new ArrayList<>();
                for (String name : names) {
                    String text = inline(object.string(name), object.get(name + "Content"), care, null);
                    parts.add(name + "=" + (substituted ? "'" + text.replace("'", "\\'") + "'"
                            : AttributeLine.quote(object.string(name))));
                }
                all.addAll(titled(object, body, style + "," + String.join(",", parts)));
            }
        }
        return all;
    }

    private List<String> verse(ObjectNode object) {
        List<Node> content = object.nodes("content");
        if (content.size() != 1 || !(content.getFirst() instanceof Block block)) {
            return List.of();
        }
        List<String> all = new ArrayList<>();
        for (Care care : Care.values()) {
            String text = new InlineWriting(this, care, null, "\n").write(block, false);
            all.addAll(credited(object, fenced('_', text.equals("{empty}") ? "" : text), "verse"));
        }
        return all;
    }

    private static String media(ObjectNode object) {
        List<String> attributes = new ArrayList<>();
        for (String name : List.of("poster", "width", "height")) {
            if (object.string(name) != null) {
                attributes.add(name.equals("poster") && Rx.matches(object.string(name), "\\w+") && attributes.isEmpty()
                        ? object.string(name) : name + "=\"" + object.string(name).replace("\"", "\\\"") + "\"");
            }
        }
        return String.join(",", attributes);
    }

    private List<String> verbatim(ObjectNode object, String field) {
        String given = object.string(field);
        if (given == null) {
            return List.of();
        }
        boolean code = field.equals("code");
        String language = object.string("language");
        Map<String, Object> attributes = new LinkedHashMap<>(attributesOf(object.fields()));
        boolean literal = code && language == null && Boolean.TRUE.equals(object.get("literal"));
        String style = switch (field) {
            case "code" -> language == null ? "" : "source," + (Rx.matches(language, "[^\\s,\"\\]\\[=]+") ? language : AttributeLine.quote(language));
            case "formula" -> String.valueOf(object.string("notation"));
            default -> "";
        };
        ObjectNode said = object.with("attributes", attributes);
        char sign = literal ? '.' : code ? '-' : '+';
        List<String> all = new ArrayList<>();
        if (object.string("source") != null) {
            all.addAll(titled(said, fenced(sign, escaped(object.string("source"))), style));
            if (code && style.isEmpty()) {
                all.addAll(titled(said, fenced(sign, escaped(object.string("source"))), "listing"));
            }
            return all;
        }
        all.addAll(titled(said, fenced(sign, escaped(trimmed(given))), style));
        if (code && style.isEmpty() && !literal) {
            all.addAll(titled(said, fenced(sign, escaped(given)), "listing"));
        }
        if (!field.equals("formula")) {
            // References that are for nothing keep the space where it would be cut off.
            String kept = Rx.replace(given, "\\{(?=\\w)", "\\\\{");
            kept = Rx.replace(kept, "(?<=[ \\t])(?=\\n|\\z)", "{empty}");
            kept = Rx.replace(kept, "(?<=\\A|\\n)(?=\\\\(?:include|ifdef|ifndef|ifeval|endif)::)", "{empty}");
            kept = kept.startsWith("\n") ? "{empty}" + kept : kept;
            kept = kept.endsWith("\n") ? kept + "{empty}" : kept;
            all.addAll(titled(said, fenced(sign, escaped(kept)), (style.isEmpty() && code && !literal ? "listing" : style)
                    + ",subs=\"" + (code ? "+attributes" : "attributes") + "\""));
        }
        return all;
    }

    private static String escaped(String text) {
        return DIRECTIVE.matcher(text).replaceAll("\\\\");
    }

    /** With lines for the title, and for the style, the anchor and attributes, before it. */
    List<String> titled(ObjectNode object, String body, String style) {
        String line = AttributeLine.of(style, object.string("anchor"), attributesOf(object.fields()));
        if (object.string("title") == null) {
            return List.of(line + body);
        }
        List<String> all = new ArrayList<>();
        for (Care care : Care.values()) {
            all.add(title(object.fields(), care, pathOf(object)) + line + body);
        }
        return all;
    }

    private List<String> callout(ObjectNode object) {
        String tone = object.string("tone");
        if (tone == null) {
            return List.of();
        }
        String label = tone.toUpperCase(java.util.Locale.ROOT);
        List<Node> content = object.nodes("content");
        List<String> all = new ArrayList<>();
        String inner = nested(content);
        boolean compound = "compound".equals(object.string("contentModel"));
        if (!compound && content.size() == 1 && Reading.isPlain(content.getFirst())) {
            all.addAll(titled(object, label + ": " + inner, ""));
            all.addAll(titled(object, inner, label));
        }
        all.addAll(titled(object, fenced('=', inner), label));
        return all;
    }

    private List<Supplier<List<String>>> definitions(ObjectNode object) {
        List<Supplier<List<String>>> all = new ArrayList<>();
        for (Care care : List.of(Care.PLAIN, Care.EVERYTHING)) {
            for (Way way : Way.values()) {
                all.add(() -> {
                    String body = definitions(object, care, way);
                    return body == null || body.isEmpty() ? List.of() : titled(object, body, "");
                });
            }
        }
        return all;
    }

    /** How what is in an item of a list is below its text. */
    enum Way {
        /** With plus signs. */
        ATTACHED,
        /** The same, but for lists, which are below an empty line. */
        BLANK,
        /** Between delimiters, where AsciiDoc may not be able to do without. */
        GROUPED
    }

    private String definitions(ObjectNode object, Care care, Way way) {
        // Nested lists of definitions are told apart by their markers.
        int level = chain.definitions();
        String marker = level == 3 ? ";;" : ":".repeat(2 + Math.min(level, 2));
        Chain inner = new Chain(chain.bullets(), chain.numbers(), level + 1);
        List<String> lines = new ArrayList<>();
        for (ObjectNode item : object.objects("items")) {
            for (Node term : item.nodes("terms")) {
                if (!(term instanceof Block block)) {
                    return null;
                }
                lines.add(term(block, care) + marker);
            }
            if (lines.isEmpty()) {
                return null;
            }
            List<Node> content = item.nodes("content");
            boolean text = !content.isEmpty() && Reading.isPlain(content.getFirst())
                    && !"compound".equals(item.string("contentModel"));
            if (text) {
                lines.set(lines.size() - 1, lines.getLast() + " " + plain((Block) content.getFirst(), care));
            }
            List<Node> rest = content.subList(text ? 1 : 0, content.size());
            if (way == Way.GROUPED && !rest.isEmpty()) {
                lines.addAll(List.of("+", group(Reading.ATTACHED_ROLE, nested(rest))));
            } else {
                attach(lines, attached(rest, inner), way == Way.BLANK);
            }
        }
        return String.join("\n", lines);
    }

    /**
     * Adds what is in an item of a list, below its text.
     *
     * @param blank whether a list that is after something else is below an empty line
     */
    static void attach(List<String> lines, List<Piece> pieces, boolean blank) {
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            boolean after = i > 0 && pieces.get(i - 1).list();
            String text = piece.text();
            boolean headed = text.startsWith("[") || text.startsWith(".") && !Rx.matches(text.substring(0, text.contains("\n") ? text.indexOf('\n') : text.length()), "\\.+ .*");
            if (after) {
                lines.add("");
            }
            if (blank && i > 0 && piece.list() && !headed && !after) {
                // Where another list is before it, a plus sign would be text.
                lines.add("");
            } else if (i > 0 || !piece.list() || headed) {
                lines.add("+");
            }
            if (after && piece.list() && !headed) {
                lines.add(LIST_END);
            }
            lines.add(text);
            // What ends a list between delimiters is between them, and not in the item any more.
        }
    }

    private String term(Block block, Care least) {
        String text = null;
        for (Care care : Care.values()) {
            if (care.ordinal() >= least.ordinal()) {
                text = new InlineWriting(this, care, null).write(block, true);
                ObjectNode definition = new ObjectNode("definition", null,
                        Map.of("terms", List.of(block), "content", List.of()));
                if (survives(List.of(new ObjectNode("definition-list", null, Map.of("items", List.of(definition)))),
                        text + "::", false)) {
                    break;
                }
            }
        }
        return text;
    }

    // ------------------------------------------------------------------ delimiters

    private static String fenced(char sign, String content) {
        String fence = fence(sign, content);
        return fence + "\n" + (content.isEmpty() ? "" : content + "\n") + fence;
    }

    /** A delimiter that is longer than any in the content. */
    private static String fence(char sign, String content) {
        int longest = Arrays.stream(content.split("\n"))
                .map(String::stripTrailing)
                .filter(line -> line.length() >= 4 && line.equals(String.valueOf(sign).repeat(line.length())))
                .mapToInt(String::length).max().orElse(3);
        return String.valueOf(sign).repeat(longest + 1);
    }

    String inTable(List<? extends Node> nodes) {
        tables++;
        int outer = cell;
        cell = depth + 1;
        String text = nested(nodes);
        cell = outer;
        tables--;
        return text;
    }

    boolean isInTable() {
        return tables > 0;
    }

    /** A paragraph, as carefully as needed and at least so. */
    String plain(Block block, Care least) {
        refer(block);
        int before = degradations.size();
        for (Care care : Care.values()) {
            if (care.ordinal() >= least.ordinal()) {
                degradations.subList(before, degradations.size()).clear();
                String text = new InlineWriting(this, care, null).write(block, false);
                if (!ours(block) || survives(List.of(block), text, false)) {
                    note(block);
                    return text;
                }
            }
        }
        String text = new InlineWriting(this, Care.EVERYTHING, null).write(block, false);
        return note(shown(all(block), text, false)) + text;
    }

    /** A paragraph of a cell in which all has a mark. @param block the paragraph without the mark */
    String marked(Block block, String mark, String style, String separator, Care least) {
        refer(block);
        List<Node> children = new ArrayList<>();
        for (Node child : block.children()) {
            List<String> marks = new ArrayList<>(child instanceof Span span ? span.marksOrNone() : ((ObjectNode) child).marks());
            marks.add(mark);
            children.add(child instanceof Span span ? span.withMarks(marks) : ((ObjectNode) child).with("marks", marks));
        }
        Block expected = block.withChildren(children);
        String text = "";
        for (Care care : Care.values()) {
            if (care.ordinal() >= least.ordinal()) {
                InlineWriting writer = new InlineWriting(this, care, null);
                text = mark.equals("code") ? writer.writeCode(block) : writer.write(block, false);
                String table = "[%noheader,cols=1]\n|===\n" + style + "|" + text.replace("|", "\\|") + "\n|===";
                List<Node> back = read(table, true);
                if (back.size() == 1 && back.getFirst() instanceof ObjectNode read && read.objects("rows").size() == 1) {
                    ObjectNode row = read.objects("rows").getFirst();
                    ObjectNode cell = row.objects("cells").getFirst();
                    if (Canonical.same(List.of(expected), cell.nodes("value"))) {
                        break;
                    }
                }
            }
        }
        note(block);
        return text;
    }
}
