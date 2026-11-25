package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.SourceSpan;
import java.util.List;

/**
 * Re-bases the spans of a subtree onto the file it was parsed from.
 *
 * <p>Needed in exactly one place: content pulled in by an {@code include::} was parsed from
 * another buffer, so its offsets mean nothing in the including document. They mean something in
 * the included one, and the schema has a way to say so -- {@code location[].file} carries the
 * include stack -- so every span keeps its offsets and gains the origin they belong to.
 *
 * <p>Passing a {@code null} origin strips the spans instead, which is what this class used to do
 * always, and is still the right answer when the text a node came from is not available.
 */
final class Spans {

    private Spans() {}

    /**
     * The same range, measured against the file it was parsed from -- or nothing at all when the
     * caller has no file to point at, which is what this class did for every include until the
     * schema's {@code location[].file} was implemented.
     */
    private static SourceSpan span(SourceSpan span, SourceSpan.Included origin) {
        if (span == null || origin == null) {
            return null;
        }
        // An include inside an include is re-based by the inner pass first. Its origin is the
        // deeper one and already names the whole stack, so the outer pass leaves it alone.
        return span.included() != null ? span : span.in(origin);
    }

    static Block rebase(Block block, SourceSpan.Included origin) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    new Block.Paragraph(
                            meta(paragraph.meta(), origin),
                            paragraph.lines(),
                            inlines(paragraph.inlines(), origin),
                            span(paragraph.span(), origin));
            case Block.Literal literal ->
                    new Block.Literal(
                            meta(literal.meta(), origin),
                            literal.lines(),
                            span(literal.span(), origin));
            case Block.Heading heading ->
                    new Block.Heading(
                            meta(heading.meta(), origin),
                            heading.level(),
                            heading.marker(),
                            heading.spaceAfterMarker(),
                            heading.titleRaw(),
                            inlines(heading.title(), origin),
                            span(heading.span(), origin));
            case Block.Delimited delimited ->
                    new Block.Delimited(
                            meta(delimited.meta(), origin),
                            delimited.kind(),
                            delimited.openDelimiter(),
                            delimited.closeDelimiter(),
                            delimited.rawLines(),
                            delimited.blocks().stream().map(b -> rebase(b, origin)).toList(),
                            delimited.innerTrailingGap(),
                            span(delimited.contentSpan(), origin),
                            span(delimited.span(), origin),
                            delimited.table());
            case Block.ListBlock list ->
                    new Block.ListBlock(
                            meta(list.meta(), origin),
                            list.kind(),
                            list.items().stream().map(i -> item(i, origin)).toList(),
                            span(list.span(), origin));
            case Block.DList list ->
                    new Block.DList(
                            meta(list.meta(), origin),
                            list.items().stream().map(i -> item(i, origin)).toList(),
                            span(list.span(), origin));
            case Block.AttributeEntry entry ->
                    new Block.AttributeEntry(
                            meta(entry.meta(), origin),
                            entry.raw(),
                            entry.name(),
                            entry.value(),
                            entry.unset(),
                            span(entry.span(), origin));
            case Block.AuthorLine line ->
                    new Block.AuthorLine(
                            meta(line.meta(), origin),
                            line.raw(),
                            line.authors(),
                            span(line.span(), origin));
            case Block.RevisionLine line ->
                    new Block.RevisionLine(
                            meta(line.meta(), origin),
                            line.raw(),
                            line.number(),
                            line.date(),
                            line.remark(),
                            span(line.span(), origin));
            case Block.LineComment comment ->
                    new Block.LineComment(
                            meta(comment.meta(), origin), comment.raw(), span(comment.span(), origin));
            case Block.Break aBreak ->
                    new Block.Break(
                            meta(aBreak.meta(), origin),
                            aBreak.kind(),
                            aBreak.raw(),
                            span(aBreak.span(), origin));
            case Block.Macro macro ->
                    new Block.Macro(
                            meta(macro.meta(), origin),
                            macro.raw(),
                            macro.name(),
                            macro.target(),
                            macro.attrs(),
                            span(macro.span(), origin));
        };
    }

    private static ListItem item(ListItem item, SourceSpan.Included origin) {
        return new ListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.spaceAfterMarker(),
                item.lines(),
                inlines(item.principalInlines(), origin),
                attachments(item.attachments(), origin),
                span(item.span(), origin));
    }

    private static DListItem item(DListItem item, SourceSpan.Included origin) {
        return new DListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.lines(),
                item.termInlines().stream().map(t -> inlines(t, origin)).toList(),
                inlines(item.principalInlines(), origin),
                attachments(item.attachments(), origin),
                span(item.span(), origin));
    }

    private static List<Attachment> attachments(
            List<Attachment> attachments, SourceSpan.Included origin) {
        return attachments.stream().map(a -> a.withBlock(rebase(a.block(), origin))).toList();
    }

    private static BlockMeta meta(BlockMeta meta, SourceSpan.Included origin) {
        return new BlockMeta(meta.gapBefore(), meta.lines().stream().map(l -> metaLine(l, origin)).toList());
    }

    private static MetaLine metaLine(MetaLine line, SourceSpan.Included origin) {
        return switch (line) {
            case MetaLine.AttrLine attrs -> new MetaLine.AttrLine(attrs.raw(), attrs.attrs(), span(attrs.span(), origin));
            case MetaLine.TitleLine title ->
                    new MetaLine.TitleLine(
                            title.raw(),
                            title.title(),
                            inlines(title.inlines(), origin),
                            span(title.span(), origin));
            case MetaLine.AnchorLine anchor ->
                    new MetaLine.AnchorLine(
                            anchor.raw(), anchor.id(), anchor.reftext(), span(anchor.span(), origin));
        };
    }

    static List<Inline> inlines(List<Inline> inlines, SourceSpan.Included origin) {
        return inlines.stream().map(i -> inline(i, origin)).toList();
    }

    private static Inline inline(Inline inline, SourceSpan.Included origin) {
        return switch (inline) {
            case Inline.Text text -> new Inline.Text(text.value(), span(text.span(), origin));
            case Inline.Span span ->
                    new Inline.Span(
                            span.variant(),
                            span.form(),
                            inlines(span.inlines(), origin),
                            span(span.span(), origin));
            case Inline.Ref ref ->
                    new Inline.Ref(
                            ref.target(),
                            ref.form(),
                            inlines(ref.inlines(), origin),
                            span(ref.span(), origin));
            case Inline.Macro macro ->
                    new Inline.Macro(
                            macro.name(),
                            macro.target(),
                            macro.attrs(),
                            macro.form(),
                            macro.raw(),
                            span(macro.span(), origin));
            case Inline.Passthrough pass ->
                    new Inline.Passthrough(pass.value(), pass.form(), span(pass.span(), origin));
            case Inline.AttributeRef ref -> new Inline.AttributeRef(ref.name(), ref.raw(), span(ref.span(), origin));
            case Inline.Escaped escaped -> new Inline.Escaped(escaped.value(), escaped.raw(), span(escaped.span(), origin));
            case Inline.LineBreak lineBreak -> new Inline.LineBreak(lineBreak.raw(), span(lineBreak.span(), origin));
        };
    }
}
