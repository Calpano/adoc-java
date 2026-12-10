package com.calpano.adoc.asg;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Author;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.DelimiterKind;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.LineIndex;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.Source;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.TableStructure;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Projects the document model onto the official AsciiDoc Abstract Semantic Graph.
 *
 * <p>This is the <em>only</em> place allowed to discard information. The model is a superset of
 * the ASG: it keeps comments, includes, conditionals, raw attribute references and every
 * whitespace byte. The projection drops what the schema has no shape for, and throws
 * {@link UnsupportedAsgNodeException} rather than inventing one.
 *
 * <p>Two structural jobs happen here. The model's block list is flat, so sections are rebuilt into
 * a tree from heading levels; and offsets are converted to the 1-based, end-inclusive line/column
 * pairs the ASG reports.
 *
 * <p>Inline constructs the schema has no node for are the one place this rule is softened: an
 * escape, a passthrough, a hard line break, a generic macro and an unresolved attribute reference
 * project to the string they stand for and merge into the text around them, rather than throwing.
 * Throwing would turn a document the harness can compare into an adapter error, and the text is
 * what an unprocessed document genuinely reads as. The blocks the schema refuses — comments,
 * includes, conditionals, tables — still throw.
 */
public final class AsgProjection {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    /** The only block macro names the schema defines a node for. */
    private static final Set<String> BLOCK_MACROS = Set.of("audio", "video", "image", "toc");

    /** Inline macro names that are really a {@code ref} of variant {@code link}. */
    private static final Set<String> LINK_MACROS = Set.of("link", "mailto");

    private final LineIndex lines;
    private final boolean emitLocations;

    private AsgProjection(Source source, boolean emitLocations) {
        this.lines = source == null ? null : LineIndex.of(source.text());
        this.emitLocations = emitLocations && source != null;
    }

    /** The ASG for a whole document, as the TCK's {@code block} request type expects. */
    public static ObjectNode document(Document document, boolean emitLocations) {
        return new AsgProjection(document.source(), emitLocations).documentNode(document);
    }

    public static ObjectNode document(Document document) {
        return document(document, false);
    }

    /**
     * The ASG for the TCK's {@code inline} request type: a bare array of inline nodes, not a
     * document.
     *
     * @param contents the source the nodes were parsed from, needed to convert offsets
     * @param inlines the parsed nodes, as {@code Asciidoc.inlines(contents)} produces them
     */
    public static ArrayNode inlines(String contents, List<Inline> inlines, boolean emitLocations) {
        return new AsgProjection(Source.of(contents), emitLocations).inlineNodes(inlines);
    }

    private ObjectNode documentNode(Document document) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "document");
        node.put("type", "block");

        var title = document.title();
        List<Block> body = new ArrayList<>(document.blocks());
        List<Block.AttributeEntry> headerAttributes = document.headerAttributes();
        if (title.isPresent() || !headerAttributes.isEmpty()) {
            ObjectNode attributes = JSON.objectNode();
            for (Block.AttributeEntry entry : headerAttributes) {
                if (!entry.unset()) {
                    attributes.put(entry.name(), entry.value());
                }
            }
            // The schema requires the attributes map, possibly empty, when a header exists. A
            // document with attribute entries but no title has attributes and no header, which
            // the schema allows: the implication only runs the other way.
            node.set("attributes", attributes);
            // By identity: two entries that read the same are still two blocks, and only the one
            // in the header belongs to the header.
            body.removeIf(block -> containsIdentical(headerAttributes, block));
        }
        if (title.isPresent()) {
            ObjectNode header = JSON.objectNode();
            header.set("title", title(title.get()));
            // The header is the title line plus the attribute entries around it, so its location
            // spans all of them and not just the title.
            SourceSpan headerSpan = title.get().span();
            for (Block.AttributeEntry entry : headerAttributes) {
                headerSpan = extend(headerSpan, entry.span());
            }
            for (Block block : document.blocks()) {
                if (isHeaderLine(block)) {
                    headerSpan = extend(headerSpan, block.span());
                }
            }
            ArrayNode authors = JSON.arrayNode();
            document.authors().forEach(author -> authors.add(author(author)));
            if (!authors.isEmpty()) {
                header.set("authors", authors);
            }
            location(header, headerSpan);
            node.set("header", header);
            body.removeIf(block -> block == title.get() || isHeaderLine(block));
        }

        ArrayNode blocks = sectionise(body, 1);
        if (!blocks.isEmpty()) {
            node.set("blocks", blocks);
        }
        if (!document.blocks().isEmpty()) {
            SourceSpan span = span(document.blocks().get(0));
            SourceSpan last = span(document.blocks().get(document.blocks().size() - 1));
            if (span != null && last != null) {
                location(node, span.union(last));
            }
        }
        return node;
    }

    private static boolean isHeaderLine(Block block) {
        return block instanceof Block.AuthorLine || block instanceof Block.RevisionLine;
    }

    private static ObjectNode author(Author author) {
        ObjectNode node = JSON.objectNode();
        put(node, "fullname", author.fullname());
        put(node, "initials", author.initials());
        put(node, "firstname", author.firstname());
        put(node, "middlename", author.middlename());
        put(node, "lastname", author.lastname());
        put(node, "address", author.address());
        return node;
    }

    private static void put(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }

    /**
     * Rebuilds the section tree from the flat block list: a heading of level {@code >= depth}
     * opens a section that swallows every following block until a heading of the same or lower
     * level.
     */
    private ArrayNode sectionise(List<Block> blocks, int depth) {
        ArrayNode out = JSON.arrayNode();
        int i = 0;
        while (i < blocks.size()) {
            Block block = blocks.get(i);
            if (block instanceof Block.Heading heading && !heading.isDiscrete() && heading.level() > 0) {
                int end = i + 1;
                while (end < blocks.size()) {
                    if (blocks.get(end) instanceof Block.Heading next
                            && !next.isDiscrete()
                            && next.level() > 0
                            && next.level() <= heading.level()) {
                        break;
                    }
                    end++;
                }
                ObjectNode section = JSON.objectNode();
                section.put("name", "section");
                section.put("type", "block");
                section.set("title", title(heading));
                section.put("level", heading.level());
                List<Block> body = blocks.subList(i + 1, end);
                ArrayNode children = sectionise(body, depth + 1);
                if (!children.isEmpty()) {
                    section.set("blocks", children);
                }
                // A section is its title and everything under it: the location spans the body too,
                // which is what distinguishes it from the heading block it was built from.
                SourceSpan sectionSpan = heading.span();
                for (Block child : body) {
                    sectionSpan = extend(sectionSpan, child.span());
                }
                location(section, sectionSpan);
                out.add(section);
                i = end;
                continue;
            }
            JsonNode node = block(block);
            if (node != null) {
                out.add(node);
            }
            i++;
        }
        return out;
    }

    /** One block, or {@code null} if it carries no ASG node at all. */
    private ObjectNode block(Block block) {
        return switch (block) {
            case Block.Paragraph paragraph -> paragraph(paragraph);
            case Block.Literal literal -> literalBlock(literal);
            case Block.Heading heading -> heading(heading);
            case Block.Delimited delimited -> delimited(delimited);
            case Block.ListBlock list -> list(list);
            case Block.DList list -> dlist(list);
            case Block.Break aBreak -> {
                ObjectNode node = JSON.objectNode();
                node.put("name", "break");
                node.put("type", "block");
                node.put("variant", aBreak.kind().asgName());
                location(node, aBreak.span());
                yield node;
            }
            case Block.Macro macro -> macro(macro);
            case Block.AttributeEntry entry ->
                    throw unsupported(
                            "attribute entry :" + entry.name() + ":",
                            "it must be applied by the processing phase");
            // Reached only when there is no header to put them in: the title was conditional and
            // the document was never processed.
            case Block.AuthorLine line -> paragraphOf(line.raw(), line.meta(), line.span());
            case Block.RevisionLine line -> paragraphOf(line.raw(), line.meta(), line.span());
            case Block.LineComment ignored ->
                    throw unsupported("line comment", "comments are not part of the ASG");
        };
    }

    /**
     * The contents of a block that is not a section and may not contain one.
     *
     * <p>Two sentences of the specification, both in the copy under {@code upstream/}:
     *
     * <blockquote>
     *
     * "Sections are only permitted inside the document block and other section blocks; they're not
     * permitted inside any other types of blocks." -- {@code spec/.../block-content-model.adoc}
     *
     * <p>"The section title line is interpreted as paragraph text if it's found inside of a
     * non-section block unless it is marked as a discrete heading." --
     * {@code docs/.../sections/pages/titles-and-levels.adoc}
     *
     * </blockquote>
     *
     * <p>So a heading line in here is neither a section nor a heading node: it is a paragraph
     * whose text is the line as written, marker included. A discrete heading stays a heading,
     * which is the whole point of marking it discrete. The model is untouched either way, so the
     * document still round-trips to the same bytes.
     */
    private ArrayNode withoutSections(List<Block> blocks) {
        ArrayNode out = JSON.arrayNode();
        for (Block block : blocks) {
            JsonNode node =
                    block instanceof Block.Heading heading
                                    && !heading.isDiscrete()
                                    && heading.level() > 0
                            ? headingAsParagraph(heading)
                            : block(block);
            if (node != null) {
                out.add(node);
            }
        }
        return out;
    }

    /** A paragraph whose text is a line that turned out not to be the construct it resembled. */
    private ObjectNode paragraphOf(String text, BlockMeta meta, SourceSpan span) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "paragraph");
        node.put("type", "block");
        node.set("inlines", inlineText(text, textSpan(span, text)));
        metadata(node, meta);
        location(node, span);
        return node;
    }

    private ObjectNode headingAsParagraph(Block.Heading heading) {
        return paragraphOf(
                heading.marker() + heading.spaceAfterMarker() + heading.titleRaw(),
                heading.meta(),
                heading.span());
    }

    /**
     * An indented literal block.
     *
     * <p>{@code leafBlock} has named {@code literal} with {@code form: indented} from the start;
     * we were calling these paragraphs, so 206 blocks in the corpus were reported as prose, with
     * their asterisks parsed as bold. The text drops the block's own indentation, because that is
     * the block's, not the content's.
     */
    private ObjectNode literalBlock(Block.Literal literal) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "literal");
        node.put("type", "block");
        node.put("form", "indented");
        String text = literal.text();
        node.set("inlines", inlineText(text, textSpan(literal.span(), text)));
        metadata(node, literal.meta());
        location(node, literal.span());
        return node;
    }

    private ObjectNode paragraph(Block.Paragraph paragraph) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "paragraph");
        node.put("type", "block");
        // Multi-line plain text is ONE text node whose value carries the newlines.
        node.set(
                "inlines",
                paragraph.inlines().isEmpty()
                        ? inlineText(paragraph.text(), textSpan(paragraph.span(), paragraph.rawText()))
                        : inlineNodes(paragraph.inlines()));
        metadata(node, paragraph.meta());
        location(node, paragraph.span());
        return node;
    }

    private ObjectNode heading(Block.Heading heading) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "heading");
        node.put("type", "block");
        node.set("title", title(heading));
        node.put("level", heading.level());
        metadata(node, heading.meta());
        location(node, heading.span());
        return node;
    }

    private ObjectNode delimited(Block.Delimited block) {
        DelimiterKind kind = block.kind();
        if (kind == DelimiterKind.COMMENT) {
            throw unsupported("comment block", "comments are not part of the ASG");
        }
        if (kind == DelimiterKind.TABLE) {
            return table(block);
        }
        ObjectNode node = JSON.objectNode();
        node.put("name", kind.asgName());
        node.put("type", "block");
        node.put("form", "delimited");
        node.put("delimiter", block.openDelimiter());
        if (kind.isVerbatim()) {
            node.set("inlines", inlineText(String.join("\n", block.rawLines()), block.contentSpan()));
        } else {
            ArrayNode blocks = withoutSections(block.blocks());
            if (!blocks.isEmpty()) {
                node.set("blocks", blocks);
            }
        }
        metadata(node, block.meta());
        location(node, block.span());
        return node;
    }

    /**
     * A table, in the shape {@code spec/asg-ext.schema.json} defines.
     *
     * <p>The normative schema has no table node at all, which is why 38% of real documents could
     * not be projected. Ours is written from Asciidoctor's behaviour and lives beside the normative
     * schema rather than in it: a graph that contains no table still validates against the
     * normative schema alone. The rules are in {@code spec/table.adoc}.
     */
    private ObjectNode table(Block.Delimited block) {
        TableStructure structure = block.table();
        if (structure == null) {
            throw unsupported("table", "its structure was never read; this is a parser bug");
        }
        ObjectNode node = JSON.objectNode();
        node.put("name", "table");
        node.put("type", "block");
        node.put("form", "delimited");
        node.put("delimiter", block.openDelimiter().strip());
        if (structure.format() != TableStructure.TableFormat.PSV) {
            node.put("format", structure.format().name().toLowerCase());
        }
        if (!structure.separator().equals(structure.format().separator())) {
            node.put("separator", structure.separator());
        }

        ArrayNode columns = JSON.arrayNode();
        for (TableStructure.TableColumn column : structure.columns()) {
            ObjectNode c = JSON.objectNode();
            c.put("name", "tableColumn");
            c.put("type", "block");
            number(c, "width", column.width());
            number(c, "percent", column.percent());
            c.put("halign", column.halign().asgName());
            c.put("valign", column.valign().asgName());
            if (column.style() != null) {
                c.put("style", column.style().asgName());
            }
            columns.add(c);
        }
        node.set("columns", columns);

        ArrayNode rows = JSON.arrayNode();
        for (TableStructure.TableRow row : structure.rows()) {
            ObjectNode r = JSON.objectNode();
            r.put("name", "tableRow");
            r.put("type", "block");
            r.put("variant", row.variant().asgName());
            ArrayNode cells = JSON.arrayNode();
            for (TableStructure.TableCell cell : row.cells()) {
                cells.add(cell(cell));
            }
            r.set("cells", cells);
            location(r, row.span());
            rows.add(r);
        }
        node.set("rows", rows);

        metadata(node, block.meta());
        location(node, block.span());
        return node;
    }

    /**
     * A width as JSON: a whole number as an integer, anything else as it is.
     *
     * <p>{@code 50.0} and {@code 50} are the same width and different JSON, and the TCK compares
     * graphs structurally -- so emitting the double would make every table fixture fail on a
     * decimal point. Asciidoctor reports these as integers too.
     */
    private static void number(ObjectNode node, String name, double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value)
                && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
            // An int, not a long: Jackson compares numeric nodes by type as well as by value, so
            // a LongNode(1) and the IntNode(1) a fixture parses to are not equal.
            node.put(name, (int) value);
        } else {
            node.put(name, value);
        }
    }

    private ObjectNode cell(TableStructure.TableCell cell) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "tableCell");
        node.put("type", "block");
        // Only a span worth mentioning is mentioned: the schema starts both at 2.
        if (cell.colspan() > 1) {
            node.put("colspan", cell.colspan());
        }
        if (cell.rowspan() > 1) {
            node.put("rowspan", cell.rowspan());
        }
        node.put("halign", cell.halign().asgName());
        node.put("valign", cell.valign().asgName());
        if (cell.style() != null) {
            node.put("style", cell.style().asgName());
        }
        if (cell.isAsciiDoc()) {
            // An a| cell is a whole document, so it holds blocks -- and may hold another table.
            node.set("blocks", withoutSections(cell.blocks()));
        } else {
            node.set(
                    "inlines",
                    cell.inlines().isEmpty()
                            ? inlineText(cell.text(), textSpan(cell.span(), cell.text()))
                            : inlineNodes(cell.inlines()));
        }
        location(node, cell.span());
        return node;
    }

    private ObjectNode list(Block.ListBlock list) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "list");
        node.put("type", "block");
        node.put("variant", list.kind().asgName());
        node.put("marker", list.marker());
        ArrayNode items = JSON.arrayNode();
        for (ListItem item : list.items()) {
            ObjectNode itemNode = JSON.objectNode();
            itemNode.put("name", "listItem");
            itemNode.put("type", "block");
            itemNode.put("marker", item.marker());
            itemNode.set("principal", principal(item.principalInlines(), item.principal()));
            ArrayNode attached = attachments(item.attachments());
            if (!attached.isEmpty()) {
                itemNode.set("blocks", attached);
            }
            location(itemNode, item.span());
            items.add(itemNode);
        }
        node.set("items", items);
        metadata(node, list.meta());
        location(node, list.span());
        return node;
    }

    private ObjectNode dlist(Block.DList list) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "dlist");
        node.put("type", "block");
        node.put("marker", list.marker());
        ArrayNode items = JSON.arrayNode();
        for (DListItem item : list.items()) {
            ObjectNode itemNode = JSON.objectNode();
            itemNode.put("name", "dlistItem");
            itemNode.put("type", "block");
            itemNode.put("marker", item.marker());
            ArrayNode terms = JSON.arrayNode();
            List<String> rawTerms = item.terms();
            for (int i = 0; i < rawTerms.size(); i++) {
                terms.add(
                        i < item.termInlines().size()
                                ? inlineNodes(item.termInlines().get(i))
                                : inlineText(rawTerms.get(i), null));
            }
            itemNode.set("terms", terms);
            String principalText = item.principal();
            if (!principalText.isEmpty()) {
                itemNode.set("principal", principal(item.principalInlines(), principalText));
            }
            ArrayNode attached = attachments(item.attachments());
            if (!attached.isEmpty()) {
                itemNode.set("blocks", attached);
            }
            location(itemNode, item.span());
            items.add(itemNode);
        }
        node.set("items", items);
        metadata(node, list.meta());
        location(node, list.span());
        return node;
    }

    private ObjectNode macro(Block.Macro macro) {
        switch (macro.name()) {
            case "include" ->
                    throw unsupported(
                            "include:: directive", "includes must be resolved before serialising");
            case "ifdef", "ifndef", "ifeval", "endif" ->
                    throw unsupported(
                            macro.name() + ":: directive",
                            "conditionals must be resolved before serialising");
            default -> {
                // fall through
            }
        }
        if (!BLOCK_MACROS.contains(macro.name())) {
            // Not a hole in the schema: a name outside the four is not a block macro at all.
            // Asciidoctor 2.0.26 parses `plantuml::diagram.puml[]`, `chart::data.csv[line]` and
            // even `stem::[x_0]` -- with `:stem:` set -- as a paragraph whose text is the line as
            // written, because no extension claimed the name. Only `[stem]` on a delimited block
            // produces a stem node. See spec/block-macros.adoc.
            return paragraphOf(macro.raw(), macro.meta(), macro.span());
        }
        ObjectNode node = JSON.objectNode();
        node.put("name", macro.name());
        node.put("type", "block");
        node.put("form", "macro");
        if (!macro.target().isEmpty()) {
            node.put("target", macro.target());
        }
        metadata(node, macro.meta());
        location(node, macro.span());
        return node;
    }

    private ArrayNode attachments(List<Attachment> attachments) {
        ArrayNode out = JSON.arrayNode();
        for (Attachment attachment : attachments) {
            ObjectNode node = block(attachment.block());
            if (node != null) {
                out.add(node);
            }
        }
        return out;
    }

    /**
     * What the schema admits as a block attribute name: {@code blockMetadata.attributes} declares
     * {@code additionalProperties: false} and this pattern, so a name outside it cannot be
     * represented at all. Bracketed text that is not really an attribute list -- a bare URL on its
     * own line, say -- produces one, and emitting it would produce a graph no conforming consumer
     * accepts. Refusing says so out loud instead.
     */
    private static final java.util.regex.Pattern ATTRIBUTE_NAME =
            java.util.regex.Pattern.compile("^(?:[a-zA-Z_][a-zA-Z0-9_-]*|\\$[1-9][0-9]*)$");

    private void metadata(ObjectNode node, BlockMeta meta) {
        String title = meta.title();
        if (title != null) {
            node.set("title", principal(meta.titleInlines(), title));
        }
        AttrList attrs = meta.attrs();
        String id = meta.id();
        boolean hasAttributes = attrs != null && (attrs.style() != null || !attrs.named().isEmpty());
        boolean hasRoles = attrs != null && !attrs.roles().isEmpty();
        boolean hasOptions = attrs != null && !attrs.options().isEmpty();
        if (!hasAttributes && !hasRoles && !hasOptions && id == null) {
            return;
        }
        ObjectNode metadata = JSON.objectNode();
        if (hasAttributes || id != null) {
            ObjectNode attributes = JSON.objectNode();
            if (attrs != null && attrs.style() != null) {
                attributes.put("style", attrs.style());
            }
            if (id != null) {
                attributes.put("id", id);
            }
            if (attrs != null) {
                attrs.named()
                        .forEach(
                                (name, value) -> {
                                    if (!ATTRIBUTE_NAME.matcher(name).matches()) {
                                        throw unsupported(
                                                "block attribute named '" + name + "'",
                                                "the schema admits only names matching "
                                                        + ATTRIBUTE_NAME.pattern());
                                    }
                                    attributes.put(name, value);
                                });
            }
            metadata.set("attributes", attributes);
        }
        if (hasRoles) {
            ArrayNode roles = JSON.arrayNode();
            attrs.roles().forEach(roles::add);
            metadata.set("roles", roles);
        }
        if (hasOptions) {
            ArrayNode options = JSON.arrayNode();
            attrs.options().forEach(options::add);
            metadata.set("options", options);
        }
        node.set("metadata", metadata);
    }

    private ArrayNode title(Block.Heading heading) {
        return principal(heading.title(), heading.titleRaw());
    }

    private ArrayNode principal(List<Inline> inlines, String raw) {
        return inlines.isEmpty() ? inlineText(raw, null) : inlineNodes(inlines);
    }

    /**
     * Projects a list of inline nodes, coalescing adjacent strings.
     *
     * <p>The parser keeps escapes, passthroughs and attribute references as their own nodes
     * because the generator needs them; the ASG has no shape for any of them, so they project to
     * the string they resolve to and then merge with the text around them. That merge is what
     * keeps the schema's rule that a run of plain text is a single {@code text} node.
     */
    private ArrayNode inlineNodes(List<Inline> inlines) {
        ArrayNode out = JSON.arrayNode();
        StringBuilder pending = new StringBuilder();
        SourceSpan pendingSpan = null;
        for (Inline inline : inlines) {
            String string = asString(inline);
            if (string != null) {
                pending.append(string);
                pendingSpan = extend(pendingSpan, inline.span());
                continue;
            }
            flush(out, pending, pendingSpan);
            pending.setLength(0);
            pendingSpan = null;
            out.add(inlineNode(inline));
        }
        flush(out, pending, pendingSpan);
        return out;
    }

    private void flush(ArrayNode out, StringBuilder pending, SourceSpan span) {
        if (pending.length() > 0) {
            out.addAll(inlineText(pending.toString(), span));
        }
    }

    private static SourceSpan extend(SourceSpan current, SourceSpan next) {
        if (next == null) {
            return current;
        }
        return current == null ? next : current.union(next);
    }

    /** The resolved text of an inline node that the ASG has no node shape for, else {@code null}. */
    private static String asString(Inline inline) {
        return switch (inline) {
            case Inline.Text text -> text.value();
            case Inline.Escaped escaped -> escaped.value();
            case Inline.Passthrough passthrough -> passthrough.value();
            // An unresolved reference stays as written: substituting it is the processing phase's
            // job (milestone M6), and inventing a value here would be worse than reporting none.
            case Inline.AttributeRef ref -> ref.raw();
            case Inline.LineBreak lineBreak -> lineBreak.raw();
            case Inline.Macro macro when !LINK_MACROS.contains(macro.name()) -> macro.raw();
            default -> null;
        };
    }

    private ObjectNode inlineNode(Inline inline) {
        return switch (inline) {
            case Inline.Span span -> {
                ObjectNode node = JSON.objectNode();
                node.put("name", "span");
                node.put("type", "inline");
                node.put("variant", span.variant().asgName());
                node.put("form", span.form().asgName());
                node.set("inlines", inlineNodes(span.inlines()));
                location(node, span.span());
                yield node;
            }
            case Inline.Ref ref -> refNode("xref", ref.target(), inlineNodes(ref.inlines()), ref.span());
            // A link is the same node with the other variant. It reaches here rather than
            // asString() because, unlike the other macros, the schema does have a shape for it.
            case Inline.Macro macro when LINK_MACROS.contains(macro.name()) -> {
                String label = macro.label();
                yield refNode(
                        "link",
                        macro.target(),
                        label == null || label.isEmpty() ? JSON.arrayNode() : inlineText(label, null),
                        macro.span());
            }
            default ->
                    throw unsupported(
                            inline.getClass().getSimpleName(), "it has no inline node shape");
        };
    }

    private ObjectNode refNode(String variant, String target, ArrayNode inlines, SourceSpan span) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "ref");
        node.put("type", "inline");
        node.put("variant", variant);
        node.put("target", target);
        // The schema requires inlines on a ref; an empty array is how "the source gave no link
        // text" is spelled, and filling it in is the processing phase's job.
        node.set("inlines", inlines);
        location(node, span);
        return node;
    }

    private ArrayNode inlineText(String value, SourceSpan span) {
        ArrayNode out = JSON.arrayNode();
        if (value.isEmpty()) {
            return out;
        }
        ObjectNode text = JSON.objectNode();
        text.put("name", "text");
        text.put("type", "string");
        text.put("value", value);
        location(text, span);
        out.add(text);
        return out;
    }

    /** The span of a block's text content, approximated as the tail of the block's own span. */
    private SourceSpan textSpan(SourceSpan blockSpan, String text) {
        if (blockSpan == null) {
            return null;
        }
        return new SourceSpan(blockSpan.start(), Math.min(blockSpan.start() + text.length() + 1, blockSpan.end()));
    }

    private void location(ObjectNode node, SourceSpan span) {
        if (!emitLocations || span == null) {
            return;
        }
        // A span from an included file is measured against that file, and says which one.
        LineIndex index = span.included() == null ? lines : span.included().lines();
        if (index == null) {
            return;
        }
        LineIndex.Position start = index.start(span);
        LineIndex.Position end = index.end(span);
        // An empty span has nothing to be inclusive of. Reported end-inclusively it would finish
        // one character before it starts, and at a line boundary -- an empty cell written as a
        // lone `|` on its own line -- that character is on the previous line, so the range would
        // run backwards. A range that begins and ends in the same place says the same thing and
        // is always readable.
        if (end.line() < start.line() || (end.line() == start.line() && end.col() < start.col())) {
            end = start;
        }
        ArrayNode location = JSON.arrayNode();
        location.add(boundary(start, span));
        location.add(boundary(end, span));
        node.set("location", location);
    }

    /**
     * One end of a range: the line and column, and the include stack when the span belongs to an
     * included file. {@code file} is the stack outermost first, which is what the schema asks for
     * and what lets a consumer resolve the name against its own idea of the filesystem.
     */
    private ObjectNode boundary(LineIndex.Position position, SourceSpan span) {
        ObjectNode node = JSON.objectNode();
        node.put("line", position.line());
        node.put("col", position.col());
        if (span.included() != null) {
            ArrayNode file = JSON.arrayNode();
            span.included().file().forEach(file::add);
            node.set("file", file);
        }
        return node;
    }

    private static boolean containsIdentical(List<? extends Block> blocks, Block block) {
        for (Block candidate : blocks) {
            if (candidate == block) {
                return true;
            }
        }
        return false;
    }

    private static SourceSpan span(Block block) {
        return block.span();
    }

    private static UnsupportedAsgNodeException unsupported(String what, String why) {
        return new UnsupportedAsgNodeException(
                what + " has no official ASG serialisation: " + why);
    }
}
