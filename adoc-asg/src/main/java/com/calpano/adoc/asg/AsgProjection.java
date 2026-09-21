package com.calpano.adoc.asg;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.DelimiterKind;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.LineIndex;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.Source;
import com.calpano.adoc.model.SourceSpan;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;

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
 */
public final class AsgProjection {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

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
     * <p>Until the inline parser lands (milestone M4) this yields the single text node that
     * unmarked content produces, which is the correct answer for the {@code inline/no-markup}
     * fixtures and an honest wrong answer everywhere else.
     */
    public static ArrayNode inlines(String contents, boolean emitLocations) {
        Source source = Source.of(contents);
        AsgProjection projection = new AsgProjection(source, emitLocations);
        String value = contents.endsWith("\n") ? contents.substring(0, contents.length() - 1) : contents;
        return projection.inlineText(value, new SourceSpan(0, Math.max(1, contents.length())));
    }

    private ObjectNode documentNode(Document document) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "document");
        node.put("type", "block");

        var title = document.title();
        List<Block> body = new ArrayList<>(document.blocks());
        if (title.isPresent()) {
            ObjectNode attributes = JSON.objectNode();
            for (Block.AttributeEntry entry : document.headerAttributes()) {
                if (!entry.unset()) {
                    attributes.put(entry.name(), entry.value());
                }
            }
            // The schema requires the attributes map, possibly empty, when a header exists.
            node.set("attributes", attributes);

            ObjectNode header = JSON.objectNode();
            header.set("title", inlineText(title.get().titleRaw(), title.get().span()));
            location(header, title.get().span());
            node.set("header", header);

            body.removeIf(
                    block ->
                            block == title.get()
                                    || (block instanceof Block.AttributeEntry entry
                                            && document.headerAttributes().contains(entry)));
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
                section.set("title", inlineText(heading.titleRaw(), heading.span()));
                section.put("level", heading.level());
                ArrayNode children = sectionise(blocks.subList(i + 1, end), depth + 1);
                if (!children.isEmpty()) {
                    section.set("blocks", children);
                }
                location(section, heading.span());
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
            case Block.LineComment ignored ->
                    throw unsupported("line comment", "comments are not part of the ASG");
        };
    }

    private ObjectNode paragraph(Block.Paragraph paragraph) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "paragraph");
        node.put("type", "block");
        // Multi-line plain text is ONE text node whose value carries the newlines.
        node.set("inlines", inlineText(paragraph.text(), textSpan(paragraph.span(), paragraph.text())));
        metadata(node, paragraph.meta());
        location(node, paragraph.span());
        return node;
    }

    private ObjectNode heading(Block.Heading heading) {
        ObjectNode node = JSON.objectNode();
        node.put("name", "heading");
        node.put("type", "block");
        node.set("title", inlineText(heading.titleRaw(), heading.span()));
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
        if (kind == DelimiterKind.PASSTHROUGH) {
            throw unsupported("passthrough block", "the draft schema defines no passthrough shape");
        }
        if (kind == DelimiterKind.TABLE) {
            throw unsupported("table", "the draft ASG schema defines no table shape");
        }
        ObjectNode node = JSON.objectNode();
        node.put("name", kind.asgName());
        node.put("type", "block");
        node.put("form", "delimited");
        node.put("delimiter", block.openDelimiter());
        if (kind.isVerbatim()) {
            node.set("inlines", inlineText(String.join("\n", block.rawLines()), null));
        } else {
            ArrayNode blocks = sectionise(block.blocks(), 1);
            if (!blocks.isEmpty()) {
                node.set("blocks", blocks);
            }
        }
        metadata(node, block.meta());
        location(node, block.span());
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
            itemNode.set("principal", inlineText(item.principal(), null));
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
            for (String term : item.terms()) {
                terms.add(inlineText(term, null));
            }
            itemNode.set("terms", terms);
            String principal = item.principal();
            if (!principal.isEmpty()) {
                itemNode.set("principal", inlineText(principal, null));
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

    private void metadata(ObjectNode node, BlockMeta meta) {
        String title = meta.title();
        if (title != null) {
            node.set("title", inlineText(title, null));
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
                attrs.named().forEach(attributes::put);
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
        LineIndex.Position start = lines.start(span);
        LineIndex.Position end = lines.end(span);
        ArrayNode location = JSON.arrayNode();
        location.add(JSON.objectNode().put("line", start.line()).put("col", start.col()));
        location.add(JSON.objectNode().put("line", end.line()).put("col", end.col()));
        node.set("location", location);
    }

    private static SourceSpan span(Block block) {
        return block.span();
    }

    private static UnsupportedAsgNodeException unsupported(String what, String why) {
        return new UnsupportedAsgNodeException(
                what + " has no official ASG serialisation: " + why);
    }
}
