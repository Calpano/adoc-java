package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.portabletext.Degradation.Type;
import com.calpano.adoc.portabletext.InlineWriting.Care;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.ListTree;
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
    private static final Pattern DIRECTIVE = Pattern.compile("(?m)^(?=\\\\?(?:"
            + "include::[^\\s\\[](?:[^\\[\n]*[^\\s\\[])?\\[.*|(?:ifdef|ifndef|ifeval|endif)::\\S*?\\[.*)\\]$)");
    /** What an object that is JSON starts with. */
    private static final String CARRIER = "[source," + Reading.CARRIER_LANGUAGE + "]\n";

    /** Ends a list, so that the next one is not part of it. */
    private static final String LIST_END = "//-";
    /** What stands for a checkbox in a tree of lists, where items with one and without are alike. */
    private static final String TASK = "\0task";

    private final PortableTextToAdoc.Options options;
    private final Renderers renderers;
    private final AdocToPortableText.Options back;
    private final List<Degradation> degradations = new ArrayList<>();
    private final Map<Node, String> paths = new IdentityHashMap<>();
    private final Map<String, List<Node>> read = new HashMap<>();
    private final Set<String> knownStyles = new HashSet<>();
    /** How deep in tables, and in anything else, what is written now is. */
    private int tables;
    private int depth;
    private final Set<String> titles = new HashSet<>();
    private int section;
    /** How many lists of definitions this is in. */
    private int definitions;

    Writing(PortableTextToAdoc.Options options, List<? extends Node> nodes) {
        this.options = options;
        renderers = options.renderers();
        Set<String> styles = new LinkedHashSet<>(AdocSchema.DEFAULT.styles());
        Set<String> decorators = new LinkedHashSet<>(AdocSchema.DEFAULT.decorators());
        names(nodes, styles, decorators);
        knownStyles.addAll(styles);
        Schema schema = AdocSchema.DEFAULT
                .withStyles(styles.toArray(String[]::new))
                .withDecorators(decorators.toArray(String[]::new));
        back = AdocToPortableText.Options.defaults()
                .withSchema(schema)
                .withKeys(com.calpano.portabletext.Keys.counting())
                .withAsciidoctor(Asciidoctor.Options.defaults());
    }

    /** The names that can be roles, so that reading finds them again. */
    private static void names(Object value, Set<String> styles, Set<String> decorators) {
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

    /** What is in an object. */
    String nested(List<? extends Node> nodes) {
        int outerSection = section;
        depth++;
        nodes.forEach(node -> paths.putIfAbsent(node, ""));
        String text = nodes(nodes);
        depth--;
        section = outerSection;
        return text;
    }

    // ------------------------------------------------------------------ reading back

    /** What the text is when it is read: at the start of a document, or after a paragraph. */
    private List<Node> read(String adoc, boolean first) {
        String whole = first ? adoc : "x\n\n" + adoc;
        return read.computeIfAbsent(whole, it -> {
            List<Node> nodes = AdocToPortableText.convert(it, back);
            return first || nodes.isEmpty() ? nodes : nodes.subList(1, nodes.size());
        });
    }

    private boolean survives(List<? extends Node> nodes, String adoc, boolean first) {
        return Canonical.same(nodes, read(adoc, first));
    }

    /** Whether an inline object comes back from its text, between other text. */
    boolean survives(ObjectNode object, String adoc) {
        List<Node> back = read("x " + adoc + " x", true);
        return back.size() == 1 && back.getFirst() instanceof Block block && block.children().size() == 3
                && Canonical.same(List.of(object), List.of(block.children().get(1)));
    }

    /** Whether nobody else writes this, so that it can be read back. */
    private boolean ours(Node node) {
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

    private record Piece(Node from, Node to, String text, boolean list) {}

    private String nodes(List<? extends Node> nodes) {
        List<Piece> pieces = new ArrayList<>();
        List<Node> quote = new ArrayList<>();
        for (ListTree part : ListTree.of(nodes.stream().map(this::likeBullets).toList())) {
            boolean first = pieces.isEmpty() && quote.isEmpty();
            if (part instanceof ListTree.Single single) {
                Node node = single.node();
                if (node instanceof Block block && "blockquote".equals(block.style())
                        && !renderers.styles().containsKey("blockquote")) {
                    quote.add(block);
                    continue;
                }
                endQuote(quote, pieces);
                first = pieces.isEmpty();
                String text = node(node, first && depth == 0);
                if (!text.isEmpty()) {
                    boolean list = node.type().equals("definition-list") && !text.startsWith(CARRIER);
                    pieces.add(new Piece(node, node, text, list));
                }
            } else if (part instanceof ListTree.Items items) {
                endQuote(quote, pieces);
                List<String> lines = new ArrayList<>();
                list(items, 1, lines);
                pieces.add(new Piece(firstOf(items), lastOf(items), String.join("\n", lines), true));
            }
        }
        endQuote(quote, pieces);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pieces.size(); i++) {
            String text = pieces.get(i).text();
            // What follows a term without a description would be its description.
            if (i + 1 < pieces.size() && pieces.get(i).list() && pieces.get(i).from() instanceof ObjectNode object
                    && !object.objects("items").isEmpty() && object.objects("items").getLast().nodes("content").isEmpty()) {
                text = "--\n" + text + "\n--";
            }
            if (i > 0) {
                Piece before = pieces.get(i - 1);
                Piece piece = pieces.get(i);
                String spacing = renderers.blockSpacing() == null
                        ? null : renderers.blockSpacing().render(before.to(), piece.from());
                // What starts with a line of attributes, or is a list, would go on with the list.
                boolean joins = before.list() && (piece.list() || !(piece.from() instanceof Block)
                        || piece.text().startsWith("[") || piece.text().startsWith("."));
                out.append(spacing != null ? spacing : joins ? "\n\n" + LIST_END + "\n\n" : "\n\n");
            }
            out.append(text);
        }
        return out.toString();
    }

    /** In AsciiDoc a list of bullets can have items with checkboxes and items without. */
    private Node likeBullets(Node node) {
        if (!(node instanceof Block block && "task".equals(block.listItem()))) {
            return node;
        }
        Block bullet = block.withList("bullet", block.level()).with(TASK, true);
        paths.put(bullet, pathOf(block));
        return bullet;
    }

    private static Node firstOf(ListTree.Items items) {
        ListTree.Item item = items.items().getFirst();
        return item.block() != null ? item.block() : firstOf(item.lists().getFirst());
    }

    private static Node lastOf(ListTree.Items items) {
        ListTree.Item item = items.items().getLast();
        return item.lists().isEmpty() ? item.block() : lastOf(item.lists().getLast());
    }

    private void endQuote(List<Node> quote, List<Piece> pieces) {
        if (quote.isEmpty()) {
            return;
        }
        List<String> paragraphs = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < quote.size(); i++) {
            Block block = (Block) quote.get(i);
            String text = text(block.withStyle("normal"), false, pathOf(block));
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

    private String pathOf(Node node) {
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
        String style = block.styleOrNormal();
        int heading = HEADINGS.indexOf(style);
        Map<String, Object> more = new LinkedHashMap<>(block.more());
        List<String> gone = new ArrayList<>(more.keySet());
        gone.removeAll(List.of("title", "anchor"));
        if (heading >= 0) {
            gone.addAll(more.containsKey("title") ? List.of("title") : List.of());
        }
        for (String name : List.of("title", "anchor")) {
            if (more.containsKey(name) && !(more.get(name) instanceof String) && !gone.contains(name)) {
                gone.add(name);
            }
        }
        if (!block.type().equals(Block.TYPE)) {
            return carrier(block);
        }
        if (!gone.isEmpty()) {
            lost(Type.BLOCK_FIELDS_DROPPED, "Dropped " + String.join(", ", gone) + " of a block: there is nothing in AsciiDoc for it",
                    null, path);
            gone.forEach(more::remove);
        }
        Block said = block.withMore(more);
        if (heading < 0 && !style.equals("normal") && !(knownStyles.contains(style) && NAME.matcher(style).matches())) {
            lost(Type.STYLE_FALLBACK, "Dropped the `" + style + "` style, kept the text: it is no name that AsciiDoc has roles of",
                    null, path);
            said = said.withStyle("normal");
        }
        String last = null;
        int before = degradations.size();
        for (Care care : Care.values()) {
            degradations.subList(before, degradations.size()).clear();
            last = text(said, heading, first, care, path);
            if (!ours(block) || survives(List.of(expressible(said)), last, first)) {
                noteSection(heading, first, said);
                return last;
            }
        }
        if (renderers.unknownType() != null) {
            lost(Type.TEXT_ALTERED, "A text is not read back as it is", block.children().toString(), path);
            return last;
        }
        degradations.subList(before, degradations.size()).clear();
        return carrier(block);
    }

    /** The block as far as there is AsciiDoc for it, which is what reading gives. */
    private Block expressible(Block block) {
        List<ObjectNode> links = new ArrayList<>();
        Set<String> dropped = new HashSet<>();
        for (ObjectNode definition : block.markDefsOrNone()) {
            if (definition.type().equals("link") && definition.string("href") != null) {
                Map<String, Object> fields = new LinkedHashMap<>(definition.fields());
                fields.keySet().retainAll(List.of("href", "title"));
                links.add(new ObjectNode("link", definition.key(), fields));
            } else {
                dropped.add(definition.key());
            }
        }
        List<Node> children = new ArrayList<>();
        for (Node child : block.children()) {
            children.add(child instanceof Span span
                    ? new Span(span.key(), span.text(), span.marksOrNone().stream().filter(mark -> !dropped.contains(mark)
                            && (block.markDef(mark) != null || NAME.matcher(mark).matches())).toList())
                    : child);
        }
        return new Block(Block.TYPE, block.key(), block.style(), children, links, block.listItem(), block.level(),
                block.more());
    }

    /** Whether this heading is a section, whose level is at most one deeper than that of the one it is in. */
    private boolean isSection(int heading, boolean first) {
        return depth == 0 && (heading == 0 ? first : heading <= section + 1);
    }

    private void noteSection(int heading, boolean first, Block block) {
        if (heading >= 0 && isSection(heading, first)) {
            section = heading;
        }
    }

    private String text(Block block, int heading, boolean first, Care care, String path) {
        List<String> attributes = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        String style = block.styleOrNormal();
        Object title = block.more().get("title");
        if (title instanceof String it) {
            out.append('.').append(new InlineWriting(this, care, path).write(InlineWriting.blockOf(it), true)).append('\n');
        }
        if (heading >= 0 && !isSection(heading, first)) {
            attributes.add("discrete");
        }
        if (block.more().get("anchor") instanceof String anchor) {
            attributes.add((attributes.isEmpty() ? "" : attributes.removeLast()) + "#" + anchor);
        }
        if (heading < 0 && !style.equals("normal")) {
            attributes.add((attributes.isEmpty() ? "" : attributes.removeLast()) + "." + style);
        }
        if (!attributes.isEmpty()) {
            out.append('[').append(String.join(",", attributes)).append("]\n");
        }
        if (heading >= 0) {
            out.append("=".repeat(heading + 1)).append(' ');
        }
        return out.append(new InlineWriting(this, care, path).write(block, heading >= 0)).toString();
    }

    private String carrier(Node node) {
        return CARRIER + "----\n" + Json.write(node) + "\n----";
    }

    // ------------------------------------------------------------------ lists

    private void list(ListTree.Items list, int level, List<String> lines) {
        boolean numbered = list.kind().equals("number");
        int index = 0;
        for (ListTree.Item item : list.items()) {
            if (item.block() == null) {
                // There is no item to be in, so what is in it takes its place.
                lists(item.lists(), level, lines, true);
                continue;
            }
            Block block = item.block();
            index++;
            lines.add(item(block, list.kind(), numbered, level, index));
            lists(item.lists(), level + 1, lines, false);
        }
    }

    /** @param instead whether they take the place of the item they would be in */
    private void lists(List<ListTree.Items> lists, int level, List<String> lines, boolean instead) {
        if (instead && !lists.isEmpty()) {
            lost(Type.LIST_LEVEL_CHANGED, "A list item is less deep: there is no item above it", null, null);
        }
        if (lists.size() <= 1 || instead && level == 1) {
            for (int i = 0; i < lists.size(); i++) {
                if (i > 0) {
                    lines.addAll(List.of("", LIST_END, ""));
                }
                list(lists.get(i), level, lines);
            }
            return;
        }
        // Lists of several kinds in one item are told apart in an open block only.
        lines.add("+");
        lines.add("--");
        for (int i = 0; i < lists.size(); i++) {
            if (i > 0) {
                lines.addAll(List.of("", LIST_END, ""));
            }
            list(lists.get(i), level, lines);
        }
        lines.add("--");
    }

    private String item(Block given, String kind, boolean numbered, int level, int index) {
        boolean task = given.more().containsKey(TASK);
        Map<String, Object> more = new LinkedHashMap<>(given.more());
        more.remove(TASK);
        Block original = given.withMore(more);
        String path = pathOf(given);
        String listItem = task ? "task" : kind;
        Renderers.ItemRenderer renderer = renderers.listItems().get(listItem);
        if (renderer != null) {
            return renderer.render(task ? original.withList("task", given.level()) : original,
                    new InlineWriting(this, Care.PLAIN, path).write(original, false), level, index);
        }
        boolean known = List.of("bullet", "number", "task").contains(listItem);
        if (!known) {
            lost(Type.LIST_ITEM_FALLBACK, "Wrote the `" + listItem + "` list item as a plain bullet", null, path);
        }
        if (!original.styleOrNormal().equals("normal")) {
            lost(Type.STYLE_FALLBACK, "Dropped the `" + original.style() + "` style of a list item, kept the text", null, path);
        }
        boolean checked = Boolean.TRUE.equals(more.remove("checked"));
        if (!more.isEmpty()) {
            lost(Type.BLOCK_FIELDS_DROPPED, "Dropped " + String.join(", ", more.keySet())
                    + " of a list item: there is nothing in AsciiDoc for it", null, path);
        }
        String marker = (numbered ? "." : "*").repeat(level) + " " + (task ? checked ? "[x] " : "[ ] " : "");
        Block said = expressible(new Block(Block.TYPE, null, "normal", original.children(), original.markDefs(),
                known ? listItem : "bullet", 1, task ? Map.of("checked", checked) : Map.of()));
        String alone = marker.substring(level - 1);
        String text = null;
        int before = degradations.size();
        for (Care care : Care.values()) {
            degradations.subList(before, degradations.size()).clear();
            text = new InlineWriting(this, care, path).write(original, false);
            if (!ours(original) || survives(List.of(said), alone + text, false)) {
                return marker + text;
            }
        }
        lost(Type.TEXT_ALTERED, "The text of a list item is not read back as it is",
                com.calpano.portabletext.PortableText.toPlainText(original), path);
        return marker + text;
    }

    // ------------------------------------------------------------------ objects

    private String object(ObjectNode object, boolean first) {
        Renderers.TypeRenderer renderer = renderers.types().get(object.type());
        if (renderer != null) {
            return renderer.render(object, false, this::nested);
        }
        if (declares(object.type(), false)) {
            int before = degradations.size();
            for (Supplier<List<String>> way : ways(object)) {
                degradations.subList(before, degradations.size()).clear();
                for (String text : way.get()) {
                    if (!ours(object) || survives(List.of(expected(object)), text, first)) {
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

    /** The object as it is when it is read; space that reading cuts off is not worth JSON. */
    private ObjectNode expected(ObjectNode object) {
        String name = object.type().equals("code") ? "code" : object.type().equals("html") ? "html" : null;
        String text = name == null ? null : object.string(name);
        return text == null ? object : object.with(name, trimmed(text));
    }

    private static String trimmed(String text) {
        return text.replace("\r\n", "\n").replaceAll("(?m)[ \\t]+$", "").replaceAll("\\A\\n+|\\n+\\z", "");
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
            case "horizontal-rule" -> List.of("'''");
            case "image" -> object.string("src") == null ? List.of() : titled(object,
                    "image::" + object.string("src") + "[" + InlineWriting.imageAttributes(object, false) + "]", "");
            case "video", "audio" -> object.string("src") == null ? List.of() : titled(object,
                    object.type() + "::" + object.string("src") + "[" + media(object) + "]", "");
            case "callout" -> callout(object);
            case "example" -> titled(object, fenced('=', nested(object.nodes("content"))),
                    Boolean.TRUE.equals(object.get("collapsible")) ? "%collapsible" : "");
            case "sidebar" -> titled(object, fenced('*', nested(object.nodes("content"))), "");
            default -> List.of();
        };
    }

    private static String media(ObjectNode object) {
        List<String> attributes = new ArrayList<>();
        for (String name : List.of("poster", "width", "height")) {
            if (object.string(name) != null) {
                attributes.add(name.equals("poster") && object.string(name).matches("\\w+") && attributes.isEmpty()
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
        String text = trimmed(given);
        if (!text.equals(given)) {
            lost(Type.WHITESPACE_TRIMMED, "Cut off space at the ends of lines, or empty lines at the ends, of `" + object.type()
                    + "`: AsciiDoc does not keep it", text, pathOf(object));
        }
        text = DIRECTIVE.matcher(text).replaceAll("\\\\");
        char sign = field.equals("code") ? '-' : '+';
        String body = fenced(sign, text);
        String language = object.string("language");
        String style = switch (field) {
            case "code" -> language == null ? "" : "source," + (language.matches("[^\\s,\"\\]\\[=]+") ? language : "\"" + language + "\"");
            case "formula" -> String.valueOf(object.string("notation"));
            default -> "";
        };
        return titled(object, body, style);
    }

    /** With lines for the title, the style and the anchor before it. */
    List<String> titled(ObjectNode object, String body, String style) {
        String anchor = object.string("anchor");
        String[] parts = style.split(",", 2);
        // An option, which starts with a percent sign, goes behind the anchor.
        String name = anchor == null ? "" : "#" + anchor;
        String shorthand = parts[0].startsWith("%") ? name + parts[0] : parts[0] + name;
        String attributes = parts.length == 1 ? shorthand : shorthand.isEmpty() ? parts[1] : shorthand + "," + parts[1];
        String line = attributes.isEmpty() ? "" : "[" + attributes + "]\n";
        String title = object.string("title");
        if (title == null) {
            return List.of(line + body);
        }
        List<String> all = new ArrayList<>();
        for (Care care : Care.values()) {
            all.add("." + new InlineWriting(this, care, pathOf(object)).write(InlineWriting.blockOf(title), true) + "\n"
                    + line + body);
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
        if (content.size() == 1 && content.getFirst() instanceof Block block && !block.isListItem() && block.more().isEmpty()) {
            all.addAll(titled(object, label + ": " + inner, ""));
        }
        all.addAll(titled(object, fenced('=', inner), label));
        return all;
    }

    private List<Supplier<List<String>>> definitions(ObjectNode object) {
        List<Supplier<List<String>>> all = new ArrayList<>();
        for (Care care : List.of(Care.PLAIN, Care.EVERYTHING)) {
            for (boolean open : new boolean[] {false, true}) {
                all.add(() -> {
                    definitions++;
                    String body = definitions(object, care, open);
                    definitions--;
                    return body == null || body.isEmpty() ? List.of() : titled(object, body, "");
                });
            }
        }
        return all;
    }

    /** @param open whether to have all descriptions in open blocks */
    private String definitions(ObjectNode object, Care care, boolean open) {
        // Nested lists of definitions are told apart by their markers.
        String marker = definitions == 2 || definitions == 3 ? ":".repeat(definitions + 1) : "::";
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
            if (open && !content.isEmpty()) {
                int outer = definitions;
                definitions = 0;
                lines.addAll(List.of("+", "--", nested(content), "--"));
                definitions = outer;
                continue;
            }
            for (int i = 0; i < content.size(); i++) {
                Node node = content.get(i);
                boolean list = node instanceof Block block && block.isListItem();
                int to = i + 1;
                while (list && to < content.size() && content.get(to) instanceof Block block && block.isListItem()) {
                    to++;
                }
                String text = nested(content.subList(i, to));
                boolean plain = node instanceof Block block && block.styleOrNormal().equals("normal") && block.more().isEmpty();
                if (i == 0 && plain && !list && !text.startsWith("[")) {
                    lines.set(lines.size() - 1, lines.getLast() + " " + text);
                } else if (list || node.type().equals("definition-list") && text.contains("::")) {
                    lines.add(text);
                } else {
                    lines.add("+");
                    lines.add(text);
                }
                i = to - 1;
            }
        }
        return String.join("\n", lines);
    }

    private String term(Block block, Care least) {
        String text = null;
        for (Care care : Care.values()) {
            if (care.ordinal() >= least.ordinal()) {
                text = new InlineWriting(this, care, null).write(block, true);
                ObjectNode definition = new ObjectNode("definition", null,
                        Map.of("terms", List.of(expressible(block)), "content", List.of()));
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
                .filter(line -> line.length() >= 4 && line.chars().allMatch(c -> c == sign))
                .mapToInt(String::length).max().orElse(3);
        return String.valueOf(sign).repeat(longest + 1);
    }

    String inTable(List<? extends Node> nodes) {
        tables++;
        String text = nested(nodes);
        tables--;
        return text;
    }

    boolean isInTable() {
        return tables > 0;
    }

    /** A paragraph, as carefully as needed and at least so. */
    String plain(Block block, Care least) {
        String text = null;
        int before = degradations.size();
        for (Care care : Care.values()) {
            if (care.ordinal() >= least.ordinal()) {
                degradations.subList(before, degradations.size()).clear();
                text = new InlineWriting(this, care, null).write(block, false);
                if (!ours(block) || survives(List.of(expressible(block)), text, false)) {
                    break;
                }
            }
        }
        return text;
    }
}
