package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Converter;
import com.calpano.adoc.asciidoctor.Document;
import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.asciidoctor.ListBlock;
import com.calpano.adoc.asciidoctor.Section;
import com.calpano.adoc.asciidoctor.Table;
import com.calpano.adoc.portabletext.Degradation.Type;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads one document. It is a converter of the engine that collects nodes rather than writing text.
 *
 * <p>The engine substitutes in strings, so an inline node cannot be a node of Portable Text yet. It becomes
 * a tag that no text can hold, which {@link InlineReading} finds again once the string is done.
 */
final class Reading implements Converter {

    /** A listing in this language is an object of Portable Text, as JSON. */
    static final String CARRIER_LANGUAGE = "json:object";

    /** And so is monospaced text with this role. */
    static final String CARRIER_ROLE = "json-object";

    private final AdocToPortableText.Options options;
    private final Schema schema;
    private final Keys keys;
    private final Matchers.Context context;
    private final List<Degradation> degradations = new ArrayList<>();
    private final InlineReading inlines;
    private List<Node> sink = new ArrayList<>();
    /** The ids that headings have without saying so, by key. */
    private final Map<String, String> headingIds = new HashMap<>();
    private int listLevel;
    /** The construct whose style text has here. */
    private String textStyle = "normal";

    Reading(AdocToPortableText.Options options) {
        this.options = options;
        schema = options.schema();
        keys = new Keys(options.keys());
        context = new Matchers.Context(schema, keys);
        inlines = new InlineReading(this);
    }

    List<Degradation> degradations() {
        return degradations;
    }

    AdocToPortableText.Options options() {
        return options;
    }

    Matchers.Context context() {
        return context;
    }

    String key() {
        return keys.get();
    }

    void lost(Type type, String message, String snippet) {
        degradations.add(new Degradation(type, message, snippet == null ? null : Degradation.shorten(snippet), null));
    }

    List<Node> read(String adoc) {
        Map<String, Object> attributes = new LinkedHashMap<>(options.asciidoctor().attributes());
        // A reference to another document is one to its source.
        attributes.putIfAbsent("relfilesuffix", ".adoc@");
        Asciidoctor.Options how = options.asciidoctor().withAttributes(attributes).withConverter(this);
        Document document = Asciidoctor.load(adoc.replaceAll("[\ufdd0-\ufdd2]", "\ufffd"), how);
        document(document);
        return schema.hasBlockField("anchor") ? withTargets(sink) : sink;
    }

    /** The nodes with anchors at the headings that links lead to, whose ids nothing else says. */
    private List<Node> withTargets(List<Node> nodes) {
        Set<String> targets = new HashSet<>();
        targets(nodes.stream().map(Node::toJson).toList(), targets);
        List<Node> result = new ArrayList<>();
        for (Node node : nodes) {
            String id = node.key() == null ? null : headingIds.get(node.key());
            result.add(id != null && targets.contains("#" + id)
                    ? ((com.calpano.portabletext.Block) node).with("anchor", id) : node);
        }
        return result;
    }

    private static void targets(Object json, Set<String> targets) {
        if (json instanceof Map<?, ?> map) {
            if (map.get("href") instanceof String href) {
                targets.add(href);
            }
            map.values().forEach(it -> targets(it, targets));
        } else if (json instanceof Iterable<?> list) {
            list.forEach(it -> targets(it, targets));
        }
    }

    // ------------------------------------------------------------------ the engine's converter

    @Override
    public String document(Document node) {
        return embedded(node);
    }

    @Override
    public String embedded(Document document) {
        if (document.header() != null && document.header().hasTitle()) {
            Section header = document.header();
            heading(header, 0, header.title(), header.attributes().str("id"));
        }
        if (!document.isNested()) {
            for (String name : List.of("author", "revnumber", "revdate")) {
                if (document.hasAttr(name)) {
                    lost(Type.HEADER_DROPPED, "Dropped the " + name + " of the document: Portable Text has no header",
                            document.attr(name));
                }
            }
        }
        children(document);
        return "";
    }

    @Override
    public String inline(Inline node) {
        return inlines.convert(node);
    }

    @Override
    public String block(Block node) {
        if (node.role() != null && !carriesRole(node)) {
            lost(Type.ROLE_DROPPED, "Dropped the role `" + node.role() + "`", null);
        }
        switch (node.context()) {
            case "preamble" -> children(node);
            case "section" -> {
                heading(node, node.level(), node.title(), node.attributes().str("id"));
                children(node);
            }
            case "floating_title" -> heading(node, node.level(), node.title(), node.attributes().str("id"));
            case "paragraph" -> paragraph(node);
            case "verse" -> quoted(node, () -> text(node, inlines.read(node.content(), true)));
            case "quote" -> quote(node);
            case "listing", "literal" -> listing(node);
            case "pass" -> pass(node);
            case "stem" -> stem(node);
            case "ulist", "olist", "colist" -> list((ListBlock) node);
            case "dlist" -> definitions((ListBlock) node);
            case "admonition" -> admonition(node);
            case "example" -> container(node, "example");
            case "sidebar" -> container(node, "sidebar");
            case "image" -> image(node);
            case "video", "audio" -> media(node);
            case "thematic_break" -> rule(node);
            case "table" -> table((Table) node);
            case "toc" -> lost(Type.PLACEHOLDER_DROPPED, "Dropped the table of contents", null);
            case "page_break" -> lost(Type.PLACEHOLDER_DROPPED, "Dropped a page break", null);
            default -> flattened(node);
        }
        return "";
    }

    // ------------------------------------------------------------------ pieces

    private void children(Block node) {
        node.blocks().forEach(Block::convert);
    }

    /** What a construct holds, apart from what is around it. */
    private List<Node> collect(Runnable content) {
        List<Node> outer = sink;
        int outerLevel = listLevel;
        String outerStyle = textStyle;
        sink = new ArrayList<>();
        listLevel = 0;
        textStyle = "normal";
        content.run();
        List<Node> collected = sink;
        sink = outer;
        listLevel = outerLevel;
        textStyle = outerStyle;
        return collected;
    }

    private String style(String construct) {
        Matchers.Named matcher = options.matchers().styles().get(construct);
        String style = matcher == null ? null : matcher.match(context);
        if (style != null) {
            return style;
        }
        if (!construct.equals("normal")) {
            lost(Type.STYLE_FALLBACK, (construct.equals("blockquote")
                    ? "Quote became normal paragraphs: the schema has no `blockquote` style"
                    : "`" + "=".repeat(construct.charAt(1) - '0')
                            + "` heading became a normal paragraph: the schema has no `" + construct + "` style"), null);
            return style("normal");
        }
        return "normal";
    }

    private static String literalId(Block node) {
        String id = node.attributes().str("id");
        return id != null ? id : node.id();
    }

    private boolean carriesRole(Block node) {
        return node.context().equals("paragraph") && schema.styles().contains(node.role());
    }

    /** Adds a block of text, with the title and the anchor of the node it comes from. */
    private void text(Block node, InlineReading.Text text) {
        String role = node.role();
        String style = role != null && carriesRole(node) ? role : style(textStyle);
        emitText(node, style, text, null, null, literalId(node));
    }

    private void heading(Block node, int level, String title, String id) {
        int before = sink.size();
        emitText(null, style("h" + Math.min(6, level + 1)), inlines.read(title == null ? "" : title, false), null, null, id);
        if (id == null && node.id() != null && sink.size() > before) {
            headingIds.put(sink.get(before).key(), node.id());
        }
    }

    /** @param node what may have a title, or {@code null} */
    private void emitText(
            Block node, String style, InlineReading.Text text, String listItem, Boolean checked, String anchor) {
        Map<String, Object> more = new LinkedHashMap<>();
        if (checked != null) {
            more.put("checked", checked);
        }
        if (node != null && node.hasTitle() && listItem == null) {
            if (schema.hasBlockField("title")) {
                more.put("title", plainTitle(node));
            } else {
                titleAsText(node);
            }
        }
        if (anchor != null) {
            if (schema.hasBlockField("anchor")) {
                more.put("anchor", anchor);
            } else {
                lost(Type.ANCHOR_DROPPED, "Dropped the anchor `" + anchor + "`: the schema has no block field `anchor`", null);
            }
        }
        split(text).forEach(part -> {
            if (part instanceof InlineReading.Text run) {
                sink.add(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style,
                        run.children(), run.markDefs(), listItem, listItem == null ? null : listLevel, more));
            } else {
                sink.add((Node) part);
            }
        });
    }

    /** The text, around images that can only be between blocks. */
    private List<Object> split(InlineReading.Text text) {
        boolean any = text.children().stream().anyMatch(inlines::isDisplaced);
        if (!any) {
            return List.of(text);
        }
        List<Object> parts = new ArrayList<>();
        List<Node> run = new ArrayList<>();
        for (Node child : text.children()) {
            if (inlines.isDisplaced(child)) {
                if (run.stream().anyMatch(it -> !(it instanceof Span span) || !span.text().isBlank())) {
                    parts.add(inlines.trimmed(run, text.markDefs()));
                }
                run = new ArrayList<>();
                parts.add(child);
            } else {
                run.add(child);
            }
        }
        if (run.stream().anyMatch(it -> !(it instanceof Span span) || !span.text().isBlank())) {
            parts.add(inlines.trimmed(run, text.markDefs()));
        }
        return parts;
    }

    private String plainTitle(Block node) {
        InlineReading.Text title = inlines.read(node.title(), false);
        if (title.children().stream().anyMatch(it -> !(it instanceof Span span) || !span.marksOrNone().isEmpty())) {
            lost(Type.TITLE_FORMAT_DROPPED, "Removed the formatting of a title, kept its text", title.plain());
        }
        return title.plain();
    }

    /** A title for which there is no field is a paragraph of its own. */
    private void titleAsText(Block node) {
        InlineReading.Text title = inlines.read(node.title(), false);
        lost(Type.TITLE_TO_TEXT, "A title became a paragraph: there is no field for it", title.plain());
        String strong = inlines.decorator("strong");
        List<Node> children = new ArrayList<>();
        for (Node child : title.children()) {
            if (child instanceof Span span && strong != null && !span.marksOrNone().contains(strong)) {
                List<String> marks = new ArrayList<>(List.of(strong));
                marks.addAll(span.marksOrNone());
                children.add(span.withMarks(marks));
            } else {
                children.add(child);
            }
        }
        sink.add(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style("normal"),
                children, title.markDefs(), null, null, Map.of()));
    }

    /** The object for a construct, or {@code null} when the schema has none; where it has, it is added. */
    private boolean emit(String construct, Block node, Map<String, Object> value) {
        Map<String, Object> fields = new LinkedHashMap<>(value);
        if (node != null) {
            if (node.hasTitle()) {
                fields.putIfAbsent("title", plainTitle(node));
            }
            if (literalId(node) != null) {
                fields.put("anchor", literalId(node));
            }
        }
        fields.values().removeIf(Objects::isNull);
        Node object = match(construct, fields, false);
        if (object == null) {
            if (node != null && node.hasTitle()) {
                titleAsText(node);
            }
            return false;
        }
        sink.add(object);
        return true;
    }

    Node match(String construct, Map<String, Object> fields, boolean inline) {
        Matchers.Typed matcher = options.matchers().types().get(construct);
        Node matched = matcher == null ? null : matcher.match(context, fields, inline);
        if (matched instanceof ObjectNode object) {
            Schema.Type type = inline ? schema.inlineObject(object.type()) : schema.blockObject(object.type());
            return type == null ? object : declared(object, type);
        }
        return matched;
    }

    /** The object without the fields that its type does not have. */
    private ObjectNode declared(ObjectNode object, Schema.Type type) {
        Map<String, Object> fields = declared(object.fields(), type);
        return new ObjectNode(object.type(), object.key(), fields);
    }

    Map<String, Object> declared(Map<String, Object> fields, Schema.Type type) {
        Map<String, Object> kept = new LinkedHashMap<>();
        List<String> gone = new ArrayList<>();
        fields.forEach((name, value) -> {
            Schema.Field field = type.fields().stream().filter(it -> it.name().equals(name)).findFirst().orElse(null);
            if (field == null) {
                gone.add("`" + name + "`");
            } else if (value instanceof List<?> list && !field.of().isEmpty()) {
                kept.put(name, list.stream().map(it -> declaredItem(it, field)).toList());
            } else {
                kept.put(name, value);
            }
        });
        if (!gone.isEmpty()) {
            lost(Type.FIELDS_DROPPED, "Dropped " + String.join(", ", gone) + " from `" + type.name()
                    + "`: not in the schema's fields", null);
        }
        return kept;
    }

    private Object declaredItem(Object item, Schema.Field field) {
        if (item instanceof Map<?, ?> map && Node.of(json(map)) instanceof ObjectNode object) {
            for (Schema.Type type : field.of()) {
                if (type.name().equals(object.type()) && !type.fields().isEmpty()) {
                    return declared(object, type).toJson();
                }
            }
        }
        return item;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private void paragraphOf(String text) {
        sink.add(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style(textStyle),
                List.of(new Span(key(), text, List.of())), List.of(), null, null, Map.of()));
    }

    // ------------------------------------------------------------------ text

    private void paragraph(Block node) {
        text(node, inlines.read(node.content(), false));
    }

    private void quoted(Block node, Runnable content) {
        String outer = textStyle;
        textStyle = "blockquote";
        content.run();
        attribution(node);
        textStyle = outer;
    }

    private void quote(Block node) {
        Matchers.Typed matcher = options.matchers().types().get("blockquote");
        if (matcher != null) {
            List<Node> content = collect(() -> content(node));
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("content", content);
            value.put("attribution", plain(node.attr("attribution")));
            value.put("citetitle", plain(node.attr("citetitle")));
            if (emit("blockquote", node, value)) {
                return;
            }
        }
        quoted(node, () -> {
            boolean compound = node.contentModel().equals("compound");
            if (compound && node.hasTitle()) {
                titleAsText(node);
            }
            content(node);
        });
    }

    private void content(Block node) {
        if (node.contentModel().equals("compound")) {
            children(node);
        } else {
            text(node, inlines.read(node.content(), false));
        }
    }

    private String plain(String converted) {
        return converted == null ? null : inlines.read(converted, false).plain();
    }

    private void attribution(Block node) {
        List<String> credit = new ArrayList<>();
        for (String name : List.of("attribution", "citetitle")) {
            String it = plain(node.attr(name));
            if (it != null && !it.isEmpty()) {
                credit.add(it);
            }
        }
        if (!credit.isEmpty()) {
            lost(Type.ATTRIBUTION_TO_TEXT, "The attribution of a quote became a paragraph of it", String.join(", ", credit));
            paragraphOf("— " + String.join(", ", credit));
        }
    }

    // ------------------------------------------------------------------ verbatim

    private void listing(Block node) {
        boolean source = "source".equals(node.style());
        String code = node.attributes().has("subs") ? inlines.read(node.content(), true).plain() : node.source();
        // Empty lines at the ends are not part of it.
        code = code.replaceAll("\\A(?:[ \\t]*\n)+|(?:\n[ \\t]*)+\\z", "");
        String language = source ? node.attr("language") : null;
        if (CARRIER_LANGUAGE.equals(language)) {
            Node carried = carried(code, false);
            if (carried != null) {
                sink.add(carried);
                return;
            }
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("language", language);
        value.put("code", code);
        if (!emit("code", node, value)) {
            lost(Type.CODE_BLOCK_TO_TEXT, "Code block became plain text: the schema has no `code` block object", code);
            paragraphOf(code);
        }
    }

    /** The object that a listing or monospaced text holds, or {@code null} when it holds none. */
    Node carried(String code, boolean inline) {
        Node node = null;
        try {
            if (Json.parse(code) instanceof Map<?, ?> map) {
                node = Node.of(json(map));
            }
        } catch (IllegalArgumentException e) {
            // It is code, then.
        }
        if (node == null) {
            lost(Type.OBJECT_CARRIER_INVALID, "`" + CARRIER_LANGUAGE + "` stayed code: it is no JSON object with a `_type`",
                    code);
            return null;
        }
        boolean declared = node instanceof com.calpano.portabletext.Block
                || (inline ? schema.inlineObject(node.type()) : schema.blockObject(node.type())) != null;
        if (!declared) {
            lost(Type.OBJECT_TYPE_UNDECLARED, "Kept an object as written: the schema has no "
                    + (inline ? "inline" : "block-level") + " `" + node.type() + "` object", null);
        }
        return node.key() == null || node.key().isEmpty() ? node.withKey(key()) : node;
    }

    private void pass(Block node) {
        String html = inlines.read(node.content(), true, true).plain();
        if (!emit("html", node, Map.of("html", html))) {
            lost(Type.HTML_BLOCK_TO_TEXT, "HTML block became plain text: the schema has no `html` block object", html);
            paragraphOf(html);
        }
    }

    private void stem(Block node) {
        String notation = "asciimath".equals(node.style()) ? "asciimath" : "latexmath";
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("notation", notation);
        value.put("formula", node.source());
        if (!emit("math", node, value)) {
            lost(Type.MATH_TO_TEXT, "A formula became plain text: the schema has no `math` block object", node.source());
            paragraphOf(node.source());
        }
    }

    // ------------------------------------------------------------------ lists

    private String kind(String construct) {
        Matchers.Named matcher = options.matchers().lists().get(construct);
        return matcher == null ? null : matcher.match(context);
    }

    private void list(ListBlock node) {
        boolean callouts = node.context().equals("colist");
        String construct = node.context().equals("ulist") ? "bullet" : "number";
        if (listObject(node, construct)) {
            return;
        }
        if (node.hasTitle()) {
            titleAsText(node);
        }
        if (callouts) {
            lost(Type.CALLOUT_LIST_FLATTENED, "A list of callouts became a numbered list", null);
        }
        if (node.attributes().has("start") || node.option("reversed")) {
            lost(Type.LIST_ATTRIBUTES_DROPPED, "Dropped the numbering of a list", null);
        }
        String kind = kind(construct);
        if (kind == null && !node.items().isEmpty()
                && !(kind("task") != null && node.items().stream().allMatch(it -> it.hasAttr("checkbox")))) {
            lost(Type.LIST_FLATTENED, (construct.equals("number") ? "Numbered" : "Bullet")
                    + " list became plain paragraphs: the schema has no `" + construct + "` list", null);
        }
        listLevel++;
        for (ListBlock.Item item : node.items()) {
            String itemKind = kind;
            Boolean checked = null;
            if (item.hasAttr("checkbox")) {
                if (kind("task") != null) {
                    itemKind = kind("task");
                    checked = item.hasAttr("checked");
                } else {
                    lost(Type.TASK_CHECKBOX_STRIPPED, "Removed a checkbox, kept a plain list item: the schema has no `task` list",
                            null);
                }
            }
            InlineReading.Text text = inlines.read(item.text(), false);
            emitText(null, style(itemKind == null ? textStyle : "normal"), text, itemKind, checked, null);
            item.blocks().forEach(block -> {
                if (!isList(block)) {
                    lost(Type.LIST_CONTENT_DETACHED, "A `" + block.context()
                            + "` in a list item became a block of its own", null);
                }
                block.convert();
            });
        }
        listLevel--;
    }

    private static boolean isList(Block block) {
        return block.context().equals("ulist") || block.context().equals("olist")
                || block.context().equals("open") && block.blocks().stream().allMatch(Reading::isList);
    }

    /** The list as one object, where a matcher wants that. */
    private boolean listObject(ListBlock node, String construct) {
        if (!options.matchers().types().containsKey("list")) {
            return false;
        }
        boolean tasks = node.items().stream().anyMatch(it -> it.hasAttr("checkbox"));
        List<Map<String, Object>> items = new ArrayList<>();
        for (ListBlock.Item item : node.items()) {
            Map<String, Object> fields = new LinkedHashMap<>();
            if (item.hasAttr("checkbox")) {
                fields.put("checked", item.hasAttr("checked"));
            }
            fields.put("content", collect(() -> {
                if (item.hasText()) {
                    emitText(null, style("normal"), inlines.read(item.text(), false), null, null, null);
                }
                children(item);
            }));
            items.add(new ObjectNode("list-item", key(), fields).toJson());
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("kind", tasks ? "task" : construct);
        value.put("items", items);
        return emit("list", node, value);
    }

    private void definitions(ListBlock node) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ListBlock.Pair pair : node.pairs()) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("terms", collect(() -> pair.terms().forEach(term ->
                    emitText(null, style("normal"), inlines.read(term.text(), false), null, null, null))));
            fields.put("content", collect(() -> description(pair.description())));
            items.add(new ObjectNode("definition", key(), fields).toJson());
        }
        if (emit("definitionList", node, Map.of("items", items))) {
            return;
        }
        lost(Type.DEFINITION_LIST_FLATTENED,
                "Definition list became paragraphs: the schema has no `definition-list` block object", null);
        String strong = inlines.decorator("strong");
        for (Map<String, Object> item : items) {
            ObjectNode definition = (ObjectNode) Node.of(item);
            for (Node term : definition.nodes("terms")) {
                com.calpano.portabletext.Block block = (com.calpano.portabletext.Block) term;
                sink.add(strong == null ? block : block.withChildren(block.children().stream().map(child ->
                        child instanceof Span span && !span.marksOrNone().contains(strong)
                                ? span.withMarks(plus(strong, span.marksOrNone())) : child).toList()));
            }
            sink.addAll(definition.nodes("content"));
        }
    }

    private static List<String> plus(String mark, List<String> marks) {
        List<String> all = new ArrayList<>(List.of(mark));
        all.addAll(marks);
        return all;
    }

    private void description(ListBlock.Item description) {
        if (description == null) {
            return;
        }
        if (description.hasText()) {
            emitText(null, style("normal"), inlines.read(description.text(), false), null, null, null);
        }
        children(description);
    }

    // ------------------------------------------------------------------ containers

    private void admonition(Block node) {
        String tone = node.attr("name", "note").toLowerCase(Locale.ROOT);
        List<Node> content = collect(() -> inner(node));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("tone", tone);
        value.put("content", content);
        if (emit("callout", node, value)) {
            return;
        }
        lost(Type.CALLOUT_FALLBACK, "`" + tone.toUpperCase(Locale.ROOT)
                + "` admonition became text: the schema has no `callout` block object", null);
        for (Node it : content) {
            sink.add(it instanceof com.calpano.portabletext.Block block && "normal".equals(block.style()) && !block.isListItem()
                    ? block.withStyle(style("blockquote")) : it);
        }
    }

    /** The content, without the title, which the container has. */
    private void inner(Block node) {
        if (node.contentModel().equals("compound")) {
            children(node);
        } else {
            emitText(null, style("normal"), inlines.read(node.content(), false), null, null, null);
        }
    }

    private void container(Block node, String construct) {
        List<Node> content = collect(() -> inner(node));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("content", content);
        if (node.option("collapsible")) {
            value.put("collapsible", true);
        }
        if (!emit(construct, node, value)) {
            lost(Type.CONTAINER_FLATTENED, "A block of the kind `" + construct
                    + "` became what is in it: the schema has no `" + construct + "` block object", null);
            sink.addAll(content);
        }
    }

    /** An open block, or what an extension made, is what is in it. */
    private void flattened(Block node) {
        if (node.hasTitle()) {
            titleAsText(node);
        }
        if (node.contentModel().equals("compound")) {
            children(node);
        } else if (!node.contentModel().equals("empty")) {
            emitText(null, style(textStyle), inlines.read(node.content(), false), null, null, literalId(node));
        }
    }

    // ------------------------------------------------------------------ objects

    private void rule(Block node) {
        if (!emit("horizontalRule", null, Map.of())) {
            lost(Type.HORIZONTAL_RULE_TO_TEXT, "Thematic break became text: the schema has no `horizontal-rule` block object", null);
            paragraphOf("'''");
        }
    }

    /** What the attributes of an image say, as they are converted. */
    Map<String, Object> imageFields(com.calpano.adoc.asciidoctor.Node node, String target) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("src", node.imageUri(target, "imagesdir"));
        String alt = node.attributes().str("alt");
        if (alt != null && !alt.equals(node.attributes().str("default-alt"))) {
            value.put("alt", alt);
        }
        for (String name : List.of("title", "width", "height", "link")) {
            String it = node.attributes().str(name);
            if (it != null) {
                value.put(name, it);
            }
        }
        return value;
    }

    private void image(Block node) {
        Map<String, Object> value = imageFields(node, node.attr("target", ""));
        value.remove("title");
        value.replaceAll((name, it) -> InlineReading.entities((String) it));
        if (emit("image", node, value)) {
            return;
        }
        Node inline = match("image", value, true);
        if (inline != null) {
            lost(Type.IMAGE_BLOCK_TO_INLINE, "The image became inline: the schema has no block-level `image`", null);
            sink.add(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style("normal"),
                    List.of(inline), List.of(), null, null, Map.of()));
        } else {
            imageAsText(value);
            paragraphOf("image::" + value.get("src") + "[" + value.getOrDefault("alt", "") + "]");
        }
    }

    void imageAsText(Map<String, Object> value) {
        lost(Type.IMAGE_TO_TEXT, "Image became its source as plain text: the schema has no `image` object",
                String.valueOf(value.get("src")));
    }

    private void media(Block node) {
        Map<String, Object> value = new LinkedHashMap<>();
        String src = node.attr("target", "");
        value.put("src", InlineReading.entities(src));
        for (String name : List.of("poster", "width", "height")) {
            value.put(name, node.context().equals("video") ? node.attr(name) : null);
        }
        if (!emit(node.context(), node, value)) {
            lost(Type.MEDIA_TO_LINK, "A " + node.context() + " became a link: the schema has no such block object", src);
            InlineReading.Text link = inlines.link(InlineReading.entities(src));
            sink.add(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style("normal"),
                    link.children(), link.markDefs(), null, null, Map.of()));
        }
    }

    // ------------------------------------------------------------------ tables

    private void table(Table node) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (List<List<Table.Cell>> part : Arrays.asList(node.head(), node.body(), node.foot())) {
            for (List<Table.Cell> row : part) {
                List<Map<String, Object>> cells = new ArrayList<>();
                for (Table.Cell cell : row) {
                    Map<String, Object> fields = new LinkedHashMap<>();
                    fields.put("value", collect(() -> cell(cell, part == node.head())));
                    if (cell.colspan() > 1) {
                        fields.put("colSpan", cell.colspan());
                    }
                    if (cell.rowspan() > 1) {
                        fields.put("rowSpan", cell.rowspan());
                    }
                    cells.add(new ObjectNode("cell", key(), fields).toJson());
                }
                rows.add(new ObjectNode("row", key(), Map.of("cells", cells)).toJson());
            }
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("headerRows", node.head().size());
        if (!node.foot().isEmpty()) {
            value.put("footerRows", node.foot().size());
        }
        List<String> alignment = node.columns().stream().map(column -> column.attr("halign", "left")).toList();
        if (alignment.stream().anyMatch(it -> !it.equals("left"))) {
            value.put("alignment", alignment);
        }
        value.put("rows", rows);
        if (emit("table", node, value)) {
            return;
        }
        lost(Type.TABLE_FLATTENED,
                "Table became plain text blocks, rows and columns lost: the schema has no `table` block object", null);
        for (Map<String, Object> row : rows) {
            for (ObjectNode cell : ((ObjectNode) Node.of(row)).objects("cells")) {
                sink.addAll(cell.nodes("value"));
            }
        }
    }

    private void cell(Table.Cell cell, boolean head) {
        String style = cell.style();
        if (cell.inner() != null) {
            cell.inner().convert();
            return;
        }
        if (!head && "literal".equals(style)) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("code", inlines.read(cell.text(), true).plain());
            if (emit("code", null, value)) {
                return;
            }
        }
        boolean strong = !head && "header".equals(style);
        if (strong) {
            lost(Type.CELL_STYLE_DROPPED, "A header cell became a cell with strong text", null);
        }
        List<String> paragraphs = cell.paragraphs();
        if (paragraphs.isEmpty()) {
            paragraphOf("");
        }
        for (String paragraph : paragraphs) {
            InlineReading.Text text = inlines.read(paragraph, false);
            String mark = strong ? inlines.decorator("strong") : null;
            if (mark != null) {
                text = new InlineReading.Text(text.children().stream().map(child -> child instanceof Span span
                        && !span.marksOrNone().contains(mark)
                                ? (Node) span.withMarks(plus(mark, span.marksOrNone())) : child).toList(), text.markDefs());
            }
            emitText(null, style("normal"), text, null, null, null);
        }
    }
}
