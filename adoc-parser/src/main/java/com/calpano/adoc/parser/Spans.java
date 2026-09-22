package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import java.util.List;

/**
 * Removes the spans from a subtree.
 *
 * <p>Needed in exactly one place: content pulled in by an {@code include::} was parsed from
 * another buffer, so its offsets mean nothing in the including document. The ASG can say which
 * file a location belongs to ({@code location[].file}), and when we implement that this class
 * becomes a re-basing pass instead. Until then a node from elsewhere carries no location, because
 * a wrong location is worse than none.
 */
final class Spans {

    private Spans() {}

    static Block strip(Block block) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    new Block.Paragraph(
                            meta(paragraph.meta()), paragraph.lines(), inlines(paragraph.inlines()), null);
            case Block.Literal literal ->
                    new Block.Literal(meta(literal.meta()), literal.lines(), null);
            case Block.Heading heading ->
                    new Block.Heading(
                            meta(heading.meta()),
                            heading.level(),
                            heading.marker(),
                            heading.spaceAfterMarker(),
                            heading.titleRaw(),
                            inlines(heading.title()),
                            null);
            case Block.Delimited delimited ->
                    new Block.Delimited(
                            meta(delimited.meta()),
                            delimited.kind(),
                            delimited.openDelimiter(),
                            delimited.closeDelimiter(),
                            delimited.rawLines(),
                            delimited.blocks().stream().map(Spans::strip).toList(),
                            delimited.innerTrailingGap(),
                            null,
                            null,
                            delimited.table());
            case Block.ListBlock list ->
                    new Block.ListBlock(
                            meta(list.meta()),
                            list.kind(),
                            list.items().stream().map(Spans::item).toList(),
                            null);
            case Block.DList list ->
                    new Block.DList(
                            meta(list.meta()), list.items().stream().map(Spans::item).toList(), null);
            case Block.AttributeEntry entry ->
                    new Block.AttributeEntry(
                            meta(entry.meta()),
                            entry.raw(),
                            entry.name(),
                            entry.value(),
                            entry.unset(),
                            null);
            case Block.LineComment comment ->
                    new Block.LineComment(meta(comment.meta()), comment.raw(), null);
            case Block.Break aBreak ->
                    new Block.Break(meta(aBreak.meta()), aBreak.kind(), aBreak.raw(), null);
            case Block.Macro macro ->
                    new Block.Macro(
                            meta(macro.meta()),
                            macro.raw(),
                            macro.name(),
                            macro.target(),
                            macro.attrs(),
                            null);
        };
    }

    private static ListItem item(ListItem item) {
        return new ListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.spaceAfterMarker(),
                item.lines(),
                inlines(item.principalInlines()),
                attachments(item.attachments()),
                null);
    }

    private static DListItem item(DListItem item) {
        return new DListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.lines(),
                item.termInlines().stream().map(Spans::inlines).toList(),
                inlines(item.principalInlines()),
                attachments(item.attachments()),
                null);
    }

    private static List<Attachment> attachments(List<Attachment> attachments) {
        return attachments.stream().map(a -> a.withBlock(strip(a.block()))).toList();
    }

    private static BlockMeta meta(BlockMeta meta) {
        return new BlockMeta(meta.gapBefore(), meta.lines().stream().map(Spans::metaLine).toList());
    }

    private static MetaLine metaLine(MetaLine line) {
        return switch (line) {
            case MetaLine.AttrLine attrs -> new MetaLine.AttrLine(attrs.raw(), attrs.attrs(), null);
            case MetaLine.TitleLine title ->
                    new MetaLine.TitleLine(title.raw(), title.title(), inlines(title.inlines()), null);
            case MetaLine.AnchorLine anchor ->
                    new MetaLine.AnchorLine(anchor.raw(), anchor.id(), anchor.reftext(), null);
        };
    }

    static List<Inline> inlines(List<Inline> inlines) {
        return inlines.stream().map(Spans::inline).toList();
    }

    private static Inline inline(Inline inline) {
        return switch (inline) {
            case Inline.Text text -> new Inline.Text(text.value(), null);
            case Inline.Span span ->
                    new Inline.Span(span.variant(), span.form(), inlines(span.inlines()), null);
            case Inline.Ref ref ->
                    new Inline.Ref(ref.target(), ref.form(), inlines(ref.inlines()), null);
            case Inline.Macro macro ->
                    new Inline.Macro(
                            macro.name(), macro.target(), macro.attrs(), macro.form(), macro.raw(), null);
            case Inline.Passthrough pass ->
                    new Inline.Passthrough(pass.value(), pass.form(), null);
            case Inline.AttributeRef ref -> new Inline.AttributeRef(ref.name(), ref.raw(), null);
            case Inline.Escaped escaped -> new Inline.Escaped(escaped.value(), escaped.raw(), null);
            case Inline.LineBreak lineBreak -> new Inline.LineBreak(lineBreak.raw(), null);
        };
    }
}
