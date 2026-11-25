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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** An open block with this role is around what is in a list item, and has no meaning of its own. */
    static final String ATTACHED_ROLE = "pt-attached";

    /** The same around lists that are nested in the item. */
    static final String NESTED_ROLE = "pt-nested";

    /** A quote with this role is an object, although its paragraphs say all that it does. */
    static final String QUOTE_ROLE = "pt-quote";

    private static final List<String> ORDERED_STYLES =
            List.of("arabic", "loweralpha", "lowerroman", "upperalpha", "upperroman");
    /** Attributes that the engine makes, or that the constructs have places of their own for. */
    private static final Set<String> KNOWN = Set.of("id", "title", "style", "role", "default-alt", "cloaked-context",
            "imagesdir", "name", "textlabel", "target", "alt", "attribution", "citetitle", "language", "subs", "indent",
            "cols", "colcount", "rowcount", "tablepcwidth", "format", "separator", "orientation");
    /** Options that there are fields for, or that are done when the text is read. */
    private static final Set<String> KNOWN_OPTIONS =
            Set.of("header", "footer", "noheader", "implicit-header", "checklist", "collapsible", "hardbreaks");
    /** Attributes that say how to read AsciiDoc, which is done. */
    private static final Set<String> READING = Set.of("leveloffset", "compat-mode");

    private static final Pattern REFERENCE = Pattern.compile("&#?\\w+;");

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
    /** How many numbered lists this is in. */
    private int numbered;
    private boolean part;
    /** How deep in other constructs this is. */
    private int depth;
    /** The level of the section this is in. */
    private int section;
    /** The text of automatic references to what is not in this, by id. */
    private final Map<String, List<Span>> references;
    /** Whether there can be a title of the document yet. */
    private boolean first = true;
    /** The construct whose style text has here. */
    private String textStyle = "normal";

    /** To read a part of a document. @param section the level of the section it is in */
    Reading(AdocToPortableText.Options options, int section, int depth, boolean first,
            Map<String, List<Span>> references) {
        this(options, references);
        this.part = true;
        this.section = section;
        this.depth = depth;
        this.first = first;
    }

    Reading(AdocToPortableText.Options options) {
        this(options, Map.of());
    }

    private Reading(AdocToPortableText.Options options, Map<String, List<Span>> references) {
        this.references = references;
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

    /** Whether this is a part of a document that is written, to see what it is when it is read. */
    boolean isPart() {
        return part;
    }

    /** What an automatic reference to the id says, where that is not in this, or {@code null}. */
    List<Span> reference(String id) {
        return references.get(id);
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
        Document document = Asciidoctor.load(Rx.replace(adoc, "[\ufdd0-\ufdd2]", "\ufffd"), how);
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
        boolean title = document.header() != null && document.header().hasTitle();
        if (title) {
            Map<String, Object> more = new LinkedHashMap<>();
            if (!document.isNested()) {
                Map<String, Object> attributes = new LinkedHashMap<>();
                for (String name : List.of("separator", "role", "reftext")) {
                    String given = document.attributes().str(name.equals("separator") ? "title-separator" : name);
                    if (given != null && document.headerEntries().stream().noneMatch(it -> it.name().equals(name)
                            || it.name().equals("title-" + name))) {
                        attributes.put(name, given);
                    }
                }
                put(more, "attributes", attributes);
            }
            heading(document.header(), 0, document.header().title(), document.id(), more);
        }
        header(document, title);
        if ("manpage".equals(document.attr("doctype")) && !document.isNested() && document.hasAttr("manpurpose")) {
            manpage(document);
        }
        children(document);
        entries(document.trailingEntries(), null, null);
        return "";
    }

    private void header(Document document, boolean title) {
        boolean kept = entries(document.headerEntries(), title ? document.authorLine() : null,
                title ? document.revisionLine() : null);
        if (!kept && !document.isNested()) {
            for (String name : List.of("author", "revnumber", "revdate")) {
                if (document.hasAttr(name)) {
                    lost(Type.HEADER_DROPPED, "Dropped the " + name + " of the document: the schema has no `document-attributes`",
                            document.attr(name));
                }
            }
        }
    }

    /** The attribute entries here. @return whether there is an object for them in the schema */
    private boolean entries(List<Document.Entry> given, String author, String revision) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Document.Entry entry : given) {
            if (!READING.contains(entry.name())) {
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("name", entry.name());
                if (entry.value() != null) {
                    fields.put("value", entry.value());
                }
                entries.add(new ObjectNode("attribute", key(), fields).toJson());
            }
        }
        if (entries.isEmpty() && author == null && revision == null) {
            return false;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("author", author);
        value.put("revision", revision);
        value.put("entries", entries.isEmpty() ? null : entries);
        return emit("documentAttributes", null, value);
    }

    /** The section with the name of a man page, which the engine takes for the header. */
    private void manpage(Document document) {
        Object names = document.attributes().get("mannames");
        List<String> all = names instanceof List<?> list ? list.stream().map(String::valueOf).toList()
                : List.of(document.attr("manname", ""));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("title", document.attr("manname-title", "Name"));
        value.put("names", all);
        value.put("purpose", document.attr("manpurpose"));
        value.put("anchor", document.attributes().str("manname-id"));
        if (emit("manpageName", null, value)) {
            return;
        }
        heading(null, 1, document.attr("manname-title", "Name"), null, Map.of());
        emitText(null, style("normal"), inlines.read(String.join(", ", all) + " - " + document.attr("manpurpose"), false), null, Map.of());
    }

    @Override
    public String inline(Inline node) {
        return inlines.convert(node);
    }

    @Override
    public String block(Block node) {
        entries(node.entries(), null, null);
        switch (node.context()) {
            case "preamble" -> children(node);
            case "section" -> {
                heading(node, ((Section) node).givenLevel(), node.title(), headingId(node), attributes(node));
                children(node);
            }
            case "floating_title" -> heading(node, node.level(), node.title(), literalId(node), attributes(node));
            case "paragraph" -> paragraph(node);
            case "verse" -> verse(node);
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
            case "open" -> open(node);
            case "toc", "page_break" -> {
                if (!emit(node.context().equals("toc") ? "toc" : "pageBreak", node, Map.of())) {
                    lost(Type.PLACEHOLDER_DROPPED, "Dropped a " + node.context() + ": the schema has no block object for it", null);
                }
            }
            default -> flattened(node);
        }
        return "";
    }

    // ------------------------------------------------------------------ pieces

    private void children(Block node) {
        node.blocks().forEach(Block::convert);
        if (!(node instanceof Document)) {
            entries(node.trailingEntries(), null, null);
        }
    }

    /** What a construct holds, apart from what is around it. */
    private List<Node> collect(Runnable content) {
        int outer = numbered;
        numbered = 0;
        List<Node> collected = attached(content);
        numbered = outer;
        return collected;
    }

    /** The same for what is in an item of a list, in which a list is nested in the one it is in. */
    private List<Node> attached(Runnable content) {
        depth++;
        List<Node> outer = sink;
        int outerLevel = listLevel;
        String outerStyle = textStyle;
        sink = new ArrayList<>();
        listLevel = 0;
        textStyle = "normal";
        content.run();
        depth--;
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
        return node.hasGeneratedId() ? null : node.id();
    }

    /** The id; also where it is made of a title in which letters are written as references, of which it has none. */
    private static String headingId(Block node) {
        boolean letters = false;
        if (node.hasGeneratedId() && node.title() != null) {
            Matcher reference = REFERENCE.matcher(node.title());
            while (reference.find()) {
                String character = InlineReading.entities(reference.group());
                letters |= !character.equals(reference.group()) && Rx.matches(character, "[\\p{L}\\p{Nd}]+");
            }
        }
        return letters ? node.id() : literalId(node);
    }

    private boolean carriesRole(Block node) {
        return node.context().equals("paragraph") && textStyle.equals("normal") && schema.styles().contains(node.role())
                && !AdocSchema.DEFAULT.styles().contains(node.role());
    }

    private static void put(Map<String, Object> fields, String name, Map<String, Object> value) {
        if (!value.isEmpty()) {
            fields.put(name, value);
        }
    }

    /** What the line of attributes says that nothing else here does, as a field, or none. */
    private Map<String, Object> attributes(Block node, String... known) {
        Map<String, Object> fields = new LinkedHashMap<>();
        Map<String, Object> attributes = new LinkedHashMap<>();
        Set<String> all = new HashSet<>(KNOWN);
        all.addAll(Arrays.asList(known));
        String style = node.attributes().str("style");
        if (style != null && !style.equals(node.context()) && !all.contains("=" + style)) {
            attributes.put("style", style);
        }
        String role = node.attributes().str("role");
        if (role != null && node.context().equals("quote") && role.equals(QUOTE_ROLE)) {
            role = null;
        }
        if (role != null && !carriesRole(node)) {
            attributes.put("role", role);
        }
        if (node.id() == null && "".equals(node.attributes().str("id"))) {
            attributes.put("id", "");
        }
        List<String> options = new ArrayList<>();
        node.attributes().forEach((name, value) -> {
            if (name.endsWith("-option")) {
                String option = name.substring(0, name.length() - 7);
                if (!KNOWN_OPTIONS.contains(option)) {
                    options.add(option);
                }
            } else if (name.equals("caption") && node.option("collapsible")) {
                // It has none, whatever it says.
            } else if (!name.startsWith(":") && !name.isEmpty() && !Character.isDigit(name.charAt(0)) && !all.contains(name)) {
                attributes.put(name, value(value));
            }
        });
        if (!options.isEmpty()) {
            attributes.put("options", String.join(",", options));
        }
        if (node.givenCaption() != null && !node.option("collapsible")) {
            attributes.put("caption", value(node.givenCaption()));
        }
        put(fields, "attributes", attributes);
        return fields;
    }

    private String value(Object value) {
        String text = value == null ? "" : value.toString();
        return text.contains(InlineReading.MARK) ? inlines.read(text, true).plain() : text;
    }

    /** Adds a block of text, with the title and the anchor of the node it comes from. */
    private void text(Block node, InlineReading.Text text) {
        String role = node.role();
        String style = role != null && carriesRole(node) ? role : style(textStyle);
        Map<String, Object> more = new LinkedHashMap<>(attributes(node, "=normal", "caption"));
        emitText(node, style, text, literalId(node), more);
    }

    private void heading(Block node, int level, String title, String id, Map<String, Object> given) {
        int before = sink.size();
        Map<String, Object> more = new LinkedHashMap<>(given);
        int heading = Math.min(5, level);
        boolean discrete = node != null && node.context().equals("floating_title");
        boolean implied = !isSection(heading, first && before == 0, section, depth);
        if (discrete != implied) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("style", discrete ? "discrete" : "section");
            if (more.get("attributes") instanceof Map<?, ?> map) {
                json(map).forEach((name, value) -> {
                    attributes.put(name, value);
                });
            }
            more.put("attributes", attributes);
        } else if (discrete && more.get("attributes") instanceof Map<?, ?> map && "discrete".equals(map.get("style"))) {
            Map<String, Object> attributes = new LinkedHashMap<>(json(map));
            attributes.remove("style");
            more.remove("attributes");
            put(more, "attributes", attributes);
        }
        if (!discrete && depth == 0) {
            section = heading;
        }
        emitText(null, style("h" + (heading + 1)), inlines.read(title == null ? "" : title, false), id, more);
        if (id == null && node != null && node.id() != null && sink.size() > before) {
            headingIds.put(sink.get(before).key(), node.id());
        }
    }

    /** Whether a heading is a section where nothing says so: if it is at most one deeper than the one it is in. */
    static boolean isSection(int heading, boolean first, int section, int depth) {
        return depth == 0 && (heading == 0 ? first : heading <= section + 1);
    }

    /** @param node what may have a title, or {@code null} */
    private void emitText(Block node, String style, InlineReading.Text text, String anchor, Map<String, Object> given) {
        emitText(node, style, text, null, anchor, given);
    }

    private void emitText(Block node, String style, InlineReading.Text text, String listItem, String anchor, Map<String, Object> given) {
        Map<String, Object> more = new LinkedHashMap<>();
        if (node != null && node.hasTitle() && listItem == null) {
            if (schema.hasBlockField("title")) {
                title(more, "title", node.title(), schema.hasBlockField("titleContent"));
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
        given.forEach((name, value) -> {
            if (schema.hasBlockField(name)) {
                more.put(name, value);
            } else if (value instanceof Map<?, ?> map && map.containsKey("role")) {
                lost(Type.ROLE_DROPPED, "Dropped the role `" + map.get("role") + "`: the schema has no block field `" + name + "`", null);
            } else {
                lost(Type.FIELDS_DROPPED, "Dropped `" + name + "` of a block: it is not in the schema", null);
            }
        });
        split(text).forEach(part -> {
            if (part instanceof InlineReading.Text run) {
                sink.add(noted(new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), style,
                        run.children(), run.markDefs(), listItem, listItem == null ? null : listLevel, more), run.note()));
            } else {
                sink.add((Node) part);
            }
        });
    }

    /** The block with what a note in its text says about it. */
    private Node noted(com.calpano.portabletext.Block block, Map<String, Object> note) {
        if (note == null) {
            return block;
        }
        Map<String, Object> json = new LinkedHashMap<>(block.toJson());
        Map<String, Object> said = new LinkedHashMap<>(note);
        Object shown = said.remove("shown");
        if (shown != null && !shown.equals(com.calpano.portabletext.PortableText.toPlainText(block))) {
            // The text has been changed since, and is what counts.
            said.remove("children");
            said.remove("markDefs");
        }
        json.putAll(said);
        json.values().removeIf(Objects::isNull);
        Node node = Node.of(json);
        return node == null ? block : node;
    }

    /** Puts what is a title, as text and, where it is more than text, as it is. */
    private void title(Map<String, Object> fields, String name, String converted, boolean withContent) {
        InlineReading.Text title = inlines.read(converted, false);
        fields.put(name, title.plain());
        if (title.note() != null || title.children().stream().anyMatch(it -> !(it instanceof Span span) || !span.marksOrNone().isEmpty())) {
            if (withContent) {
                fields.put(name + "Content", List.of(noted(block(title), title.note()).toJson()));
            } else {
                lost(Type.TITLE_FORMAT_DROPPED, "Removed the formatting of a title, kept its text", title.plain());
            }
        }
    }

    private com.calpano.portabletext.Block block(InlineReading.Text text) {
        return new com.calpano.portabletext.Block(com.calpano.portabletext.Block.TYPE, key(), "normal", text.children(),
                text.markDefs(), null, null, Map.of());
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
    private boolean emit(String construct, Block node, Map<String, Object> value, String... known) {
        Map<String, Object> fields = new LinkedHashMap<>(value);
        if (node != null) {
            if (node.hasTitle()) {
                title(fields, "title", node.title(), true);
            }
            if (literalId(node) != null) {
                fields.put("anchor", literalId(node));
            }
            Map<String, Object> attributes = new LinkedHashMap<>();
            if (fields.get("attributes") instanceof Map<?, ?> map) {
                attributes.putAll(json(map));
            }
            if (fields.remove("subs") instanceof String subs) {
                attributes.put("subs", subs);
            }
            if (attributes(node, known).get("attributes") instanceof Map<?, ?> map) {
                attributes.putAll(json(map));
            }
            put(fields, "attributes", attributes);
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

    /** Whether paragraphs in the style of a quote say all that this quote does. */
    private boolean isPlainQuote(Block node) {
        boolean follows = !sink.isEmpty() && sink.getLast() instanceof com.calpano.portabletext.Block last
                && !last.isListItem() && style("blockquote").equals(last.style());
        return !follows && !QUOTE_ROLE.equals(node.role()) && node.contentModel().equals("compound") && !node.hasTitle() && literalId(node) == null
                && node.attributes().get("attribution") == null && node.attributes().get("citetitle") == null
                && attributes(node).isEmpty() && node.trailingEntries().isEmpty() && !node.blocks().isEmpty()
                && node.blocks().stream().allMatch(it -> it.context().equals("paragraph") && it.entries().isEmpty());
    }

    private boolean isEmitted(String construct, Block node, List<Node> content) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("content", content);
        if (construct.equals("quote") && !node.contentModel().equals("compound")) {
            value.put("contentModel", "simple");
        }
        for (String name : List.of("attribution", "citetitle")) {
            if (node.attributes().get(name) != null) {
                title(value, name, node.attributes().str(name), true);
            }
        }
        return emit(construct, node, value);
    }

    private boolean has(String construct) {
        Matchers.Typed matcher = options.matchers().types().get(construct);
        return matcher != null && matcher.match(context, new LinkedHashMap<>(), false) != null;
    }

    private void verse(Block node) {
        if (has("verse") && isEmitted("verse", node, collect(() ->
                emitText(null, style("normal"), inlines.read(node.content(), true), null, Map.of())))) {
            return;
        }
        quoted(node, () -> text(node, inlines.read(node.content(), true)));
    }

    private void quote(Block node) {
        for (String construct : List.of("blockquote", "quote")) {
            if (has(construct) && (construct.equals("blockquote") || !isPlainQuote(node))
                    && isEmitted(construct, node, collect(() -> inner(node)))) {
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
        boolean substituted = node.attributes().has("subs");
        String plain = Rx.replace(node.source(), "\\A(?:[ \\t]*\n)+|(?:\n[ \\t]*)+\\z", "");
        String code = substituted ? inlines.read(node.content(), true).plain() : plain;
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
        value.put("literal", node.context().equals("literal") ? true : null);
        boolean resolved = substituted && unresolved(value, node, code, plain);
        String style = language != null ? "source" : "listing";
        if (!emit("code", node, resolved ? withSubs(value, node) : value, "=" + style)) {
            lost(Type.CODE_BLOCK_TO_TEXT, "Code block became plain text: the schema has no `code` block object", code);
            paragraphOf(code);
        }
    }

    /** Whether the text is made from its source by more than references for space. */
    private static boolean unresolved(Map<String, Object> value, Block node, String text, String source) {
        return text.equals(source) || !text.equals(source.replace("{empty}", ""));
    }

    private Map<String, Object> withSubs(Map<String, Object> value, Block node) {
        Map<String, Object> all = new LinkedHashMap<>(value);
        if (!node.source().equals(value.get("code")) && !node.source().equals(value.get("html"))) {
            all.put("source", node.source());
        }
        all.put("subs", node.attributes().str("subs"));
        return all;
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
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("html", html);
        boolean resolved = node.attributes().has("subs") && unresolved(value, node, html, node.source());
        if (!emit("html", node, resolved ? withSubs(value, node) : value)) {
            lost(Type.HTML_BLOCK_TO_TEXT, "HTML block became plain text: the schema has no `html` block object", html);
            paragraphOf(html);
        }
    }

    private void stem(Block node) {
        String notation = "asciimath".equals(node.style()) ? "asciimath" : "latexmath";
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("notation", notation);
        value.put("formula", node.source());
        if (!emit("math", node, value, "=" + notation)) {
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
        String construct = switch (node.context()) {
            case "ulist" -> "bullet";
            case "olist" -> "number";
            default -> "callout";
        };
        if (listObject(node, construct.equals("callout") ? "number" : construct)) {
            return;
        }
        if (construct.equals("callout") && kind("callout") == null) {
            lost(Type.CALLOUT_LIST_FLATTENED, "A list of callouts became a numbered list: the schema has no `callout` list", null);
            construct = "number";
        }
        Map<String, Object> head = new LinkedHashMap<>();
        int outerLevel = listLevel;
        int outerNumbered = numbered;
        listLevel = Rx.matches(node.attributes().str("level", ""), "[1-9]\\d?") ? Integer.parseInt(node.attributes().str("level")) : listLevel + 1;
        if (schema.hasBlockField("list")) {
            head(node, head);
        } else {
            if (node.hasTitle()) {
                titleAsText(node);
            }
            if (node.attributes().has("start") || node.option("reversed")) {
                lost(Type.LIST_ATTRIBUTES_DROPPED, "Dropped the numbering of a list: the schema has no block field `list`", null);
            }
        }
        numbered += node.context().equals("olist") ? 1 : 0;
        String kind = kind(construct);
        if (kind == null && !node.items().isEmpty()
                && !(kind("task") != null && node.items().stream().allMatch(it -> it.hasAttr("checkbox")))) {
            lost(Type.LIST_FLATTENED, (construct.equals("number") ? "Numbered" : "Bullet")
                    + " list became plain paragraphs: the schema has no `" + construct + "` list", null);
        }
        boolean starts = !head.isEmpty() || schema.hasBlockField("list") && joins(kind);
        for (ListBlock.Item item : node.items()) {
            String itemKind = kind;
            Map<String, Object> more = new LinkedHashMap<>();
            if (item.hasAttr("checkbox")) {
                if (kind("task") != null) {
                    itemKind = kind("task");
                    more.put("checked", item.hasAttr("checked"));
                } else {
                    lost(Type.TASK_CHECKBOX_STRIPPED, "Removed a checkbox, kept a plain list item: the schema has no `task` list",
                            null);
                }
            }
            if (starts) {
                more.put("list", head);
                starts = false;
            }
            item(item, itemKind, more);
        }
        listLevel = outerLevel;
        numbered = outerNumbered;
    }

    private void item(ListBlock.Item item, String kind, Map<String, Object> more) {
        List<Block> blocks = item.blocks();
        Block group = blocks.size() == 1 && blocks.getFirst().context().equals("open") ? blocks.getFirst() : null;
        boolean nested = group != null && NESTED_ROLE.equals(group.role());
        boolean attached = group != null && ATTACHED_ROLE.equals(group.role());
        if (nested || attached) {
            blocks = group.blocks();
        }
        boolean lists = !attached && !blocks.isEmpty() && blocks.stream().allMatch(it ->
                List.of("ulist", "olist", "colist").contains(it.context()) && it.entries().isEmpty())
                && item.trailingEntries().isEmpty();
        boolean attaches = !lists && !blocks.isEmpty() && kind != null && schema.hasBlockField("content");
        List<Block> all = blocks;
        if (attaches) {
            List<Node> content = attached ? collect(() -> all.forEach(Block::convert))
                    : attached(() -> all.forEach(Block::convert));
            more.put("content", content.stream().map(Node::toJson).toList());
        }
        emitText(null, style(kind == null ? textStyle : "normal"), inlines.read(item.text(), false), kind, null, more);
        if (!attaches) {
            int outer = numbered;
            numbered = nested ? 0 : numbered;
            for (Block block : all) {
                if (!isList(block)) {
                    lost(Type.LIST_CONTENT_DETACHED, "A `" + block.context()
                            + "` in a list item became a block of its own", null);
                }
                block.convert();
            }
            numbered = outer;
        }
    }

    /** What the list as a whole says. */
    private void head(ListBlock node, Map<String, Object> head) {
        if (node.hasTitle()) {
            title(head, "title", node.title(), true);
        }
        if (literalId(node) != null) {
            head.put("anchor", literalId(node));
        }
        String style = node.context().equals("olist")
                ? numbered < ORDERED_STYLES.size() ? ORDERED_STYLES.get(numbered) : "arabic"
                : node.context().equals("colist") ? "arabic" : "";
        head.putAll(attributes(node, "=" + style, "level"));
        if (node.context().equals("olist") && !style.equals(node.style()) && node.style() != null) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("style", node.style());
            if (head.get("attributes") instanceof Map<?, ?> map) {
                attributes.putAll(json(map));
            }
            head.put("attributes", attributes);
        }
    }

    /** Whether items of this kind would be in the list before them. */
    private boolean joins(String kind) {
        for (int i = sink.size() - 1; i >= 0; i--) {
            if (!(sink.get(i) instanceof com.calpano.portabletext.Block before) || !before.isListItem() || before.levelOrFirst() < listLevel) {
                return false;
            }
            if (before.levelOrFirst() == listLevel) {
                return kindOf(before.listItem()).equals(kindOf(String.valueOf(kind)));
            }
        }
        return false;
    }

    /** Items with a checkbox and items without are in one list. */
    static String kindOf(String listItem) {
        return "task".equals(listItem) ? "bullet" : listItem;
    }

    private static boolean isList(Block block) {
        return block.context().equals("ulist") || block.context().equals("olist") || block.context().equals("colist")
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
                    emitText(null, style("normal"), inlines.read(item.text(), false), null, Map.of());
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
                    emitText(null, style("normal"), inlines.read(term.text(), false), null, Map.of()))));
            List<Node> content = attached(() -> description(pair.description()));
            fields.put("content", content);
            if (pair.description() != null && !pair.description().hasText() && !content.isEmpty()
                    && isPlain(content.getFirst())) {
                fields.put("contentModel", "compound");
            }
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
            emitText(null, style("normal"), inlines.read(description.text(), false), null, Map.of());
        }
        children(description);
    }

    /** Whether this could be a text that is in a construct itself, rather than in a paragraph in it. */
    static boolean isPlain(Node node) {
        return node instanceof com.calpano.portabletext.Block block && !block.isListItem()
                && block.styleOrNormal().equals("normal") && block.more().isEmpty();
    }

    // ------------------------------------------------------------------ containers

    private void admonition(Block node) {
        String tone = node.attr("name", "note").toLowerCase(Locale.ROOT);
        List<Node> content = collect(() -> inner(node));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("tone", tone);
        value.put("content", content);
        if (node.contentModel().equals("compound") && content.size() == 1 && isPlain(content.getFirst())) {
            value.put("contentModel", "compound");
        }
        boolean captioned = !Objects.equals(node.attributes().str("textlabel"), node.document().attr(tone + "-caption"));
        Map<String, Object> caption = new LinkedHashMap<>();
        if (captioned) {
            caption.put("caption", value(node.attributes().get("textlabel")));
            put(value, "attributes", caption);
        }
        if (emit("callout", node, value, "=" + tone.toUpperCase(Locale.ROOT))) {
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
            emitText(null, style("normal"), inlines.read(node.content(), false), null, Map.of());
        }
    }

    private void open(Block node) {
        // The engine makes this one of what is before the first chapter of a part.
        boolean made = "partintro".equals(node.style()) && node.attributes().get("style") == null;
        if (ATTACHED_ROLE.equals(node.role()) || NESTED_ROLE.equals(node.role())) {
            int outer = numbered;
            numbered = 0;
            children(node);
            numbered = outer;
        } else if (made || !has("open")) {
            flattened(node);
        } else {
            container(node, "open");
        }
    }

    private void container(Block node, String construct) {
        List<Node> content = collect(() -> inner(node));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("content", content);
        if (!node.contentModel().equals("compound")) {
            value.put("contentModel", "simple");
        }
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
            emitText(null, style(textStyle), inlines.read(node.content(), false), literalId(node), attributes(node));
        }
    }

    // ------------------------------------------------------------------ objects

    private void rule(Block node) {
        if (!emit("horizontalRule", node, Map.of(), "caption")) {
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
        if (emit("image", node, value, "width", "height", "link")) {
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
        Map<String, Object> directory = new LinkedHashMap<>();
        if (node.attributes().str("imagesdir") != null) {
            directory.put("imagesdir", node.attributes().str("imagesdir"));
        }
        put(value, "attributes", directory);
        if (!emit(node.context(), node, value, "poster", "width", "height")) {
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
                    if (node.document().hasAttr("cellbgcolor")) {
                        fields.put("background", node.document().attr("cellbgcolor", ""));
                    }
                    if (cell.colspan() > 1) {
                        fields.put("colSpan", cell.colspan());
                    }
                    if (cell.rowspan() > 1) {
                        fields.put("rowSpan", cell.rowspan());
                    }
                    if (part != node.head()) {
                        style(cell, fields);
                    }
                    aligned(fields, "align", cell, "halign");
                    aligned(fields, "verticalAlign", cell, "valign");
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
        List<String> vertical = node.columns().stream().map(column -> column.attr("valign", "top")).toList();
        if (vertical.stream().anyMatch(it -> !it.equals("top"))) {
            value.put("verticalAlignment", vertical);
        }
        List<Object> widths = new ArrayList<>();
        for (Table.Column column : node.columns()) {
            widths.add(column.option("autowidth") ? Integer.valueOf(-1) : column.attributes().get("width"));
        }
        if (widths.stream().anyMatch(it -> !Objects.equals(it, 1))) {
            value.put("widths", widths);
        }
        value.put("rows", rows);
        if (emit("table", node, value, "tableabswidth")) {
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

    private static void aligned(Map<String, Object> fields, String name, Table.Cell cell, String attribute) {
        String own = cell.attributes().str(attribute);
        if (own != null && cell.parent() instanceof Table.Column column && !own.equals(column.attributes().str(attribute))) {
            fields.put(name, own);
        }
    }

    /** Says what the cell is, where what is in it does not. */
    private static void style(Table.Cell cell, Map<String, Object> fields) {
        List<?> content = (List<?>) fields.get("value");
        boolean plain = content.stream().allMatch(it -> isPlain((Node) it));
        if (cell.inner() != null) {
            if (plain) {
                fields.put("style", "asciidoc");
            }
        } else if (cell.style() != null && List.of("header", "literal", "strong", "emphasis", "monospaced").contains(cell.style())) {
            fields.put("style", cell.style());
        }
    }

    private void cell(Table.Cell cell, boolean head) {
        String style = cell.style();
        if (cell.inner() != null) {
            if ("inline".equals(cell.inner().attr("doctype"))) {
                // The engine has the text alone then.
                embedded(cell.inner());
            } else {
                cell.inner().convert();
            }
            return;
        }
        if (!head && "literal".equals(style)) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("code", inlines.read(cell.text(), true).plain());
            if (emit("code", null, value)) {
                return;
            }
        }
        Schema.Type table = schema.blockObject("table");
        boolean strong = !head && "header".equals(style) && !(table == null || table.fields().stream()
                .flatMap(it -> it.of().stream()).flatMap(it -> it.fields().stream()).flatMap(it -> it.of().stream())
                .anyMatch(it -> it.hasField("style")));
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
            emitText(null, style("normal"), text, null, Map.of());
        }
    }
}
