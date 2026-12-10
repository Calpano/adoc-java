package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.TableStructure;
import java.util.List;
import java.util.function.UnaryOperator;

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

    /** The block with every span in it given to {@code map}. */
    static Block map(Block block, UnaryOperator<SourceSpan> map) {
        return rebase(block, map);
    }

    /** The inlines with every span in them given to {@code map}. */
    static List<Inline> mapInlines(List<Inline> inlines, UnaryOperator<SourceSpan> map) {
        return inlines(inlines, map);
    }

    static Block rebase(Block block, SourceSpan.Included origin) {
        return rebase(block, (UnaryOperator<SourceSpan>) span -> span(span, origin));
    }

    static List<Inline> inlines(List<Inline> inlines, SourceSpan.Included origin) {
        return inlines(inlines, (UnaryOperator<SourceSpan>) span -> span(span, origin));
    }

    private static Block rebase(Block block, UnaryOperator<SourceSpan> origin) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    new Block.Paragraph(
                            meta(paragraph.meta(), origin),
                            paragraph.lines(),
                            inlines(paragraph.inlines(), origin),
                            origin.apply(paragraph.span()));
            case Block.Literal literal ->
                    new Block.Literal(
                            meta(literal.meta(), origin),
                            literal.lines(),
                            origin.apply(literal.span()));
            case Block.Heading heading ->
                    new Block.Heading(
                            meta(heading.meta(), origin),
                            heading.level(),
                            heading.marker(),
                            heading.spaceAfterMarker(),
                            heading.titleRaw(),
                            inlines(heading.title(), origin),
                            origin.apply(heading.span()));
            case Block.Delimited delimited ->
                    new Block.Delimited(
                            meta(delimited.meta(), origin),
                            delimited.kind(),
                            delimited.openDelimiter(),
                            delimited.closeDelimiter(),
                            delimited.rawLines(),
                            delimited.blocks().stream().map(b -> rebase(b, origin)).toList(),
                            delimited.innerTrailingGap(),
                            origin.apply(delimited.contentSpan()),
                            origin.apply(delimited.span()),
                            table(delimited.table(), origin),
                            delimited.directives().stream()
                                    .map(d -> (Block.Macro) rebase(d, origin))
                                    .toList());
            case Block.ListBlock list ->
                    new Block.ListBlock(
                            meta(list.meta(), origin),
                            list.kind(),
                            list.items().stream().map(i -> item(i, origin)).toList(),
                            origin.apply(list.span()));
            case Block.DList list ->
                    new Block.DList(
                            meta(list.meta(), origin),
                            list.items().stream().map(i -> item(i, origin)).toList(),
                            origin.apply(list.span()));
            case Block.AttributeEntry entry ->
                    new Block.AttributeEntry(
                            meta(entry.meta(), origin),
                            entry.raw(),
                            entry.name(),
                            entry.value(),
                            entry.unset(),
                            origin.apply(entry.span()));
            case Block.AuthorLine line ->
                    new Block.AuthorLine(
                            meta(line.meta(), origin),
                            line.raw(),
                            line.authors(),
                            origin.apply(line.span()));
            case Block.RevisionLine line ->
                    new Block.RevisionLine(
                            meta(line.meta(), origin),
                            line.raw(),
                            line.number(),
                            line.date(),
                            line.remark(),
                            origin.apply(line.span()));
            case Block.LineComment comment ->
                    new Block.LineComment(
                            meta(comment.meta(), origin), comment.raw(), origin.apply(comment.span()));
            case Block.Break aBreak ->
                    new Block.Break(
                            meta(aBreak.meta(), origin),
                            aBreak.kind(),
                            aBreak.raw(),
                            origin.apply(aBreak.span()));
            case Block.Macro macro ->
                    new Block.Macro(
                            meta(macro.meta(), origin),
                            macro.raw(),
                            macro.name(),
                            macro.target(),
                            macro.attrs(),
                            origin.apply(macro.span()));
        };
    }

    private static TableStructure table(TableStructure table, UnaryOperator<SourceSpan> origin) {
        if (table == null) {
            return null;
        }
        return new TableStructure(
                table.format(),
                table.separator(),
                table.columns(),
                table.rows().stream()
                        .map(row -> new TableStructure.TableRow(
                                row.variant(),
                                row.cells().stream()
                                        .map(cell -> new TableStructure.TableCell(
                                                cell.colspan(),
                                                cell.rowspan(),
                                                cell.halign(),
                                                cell.valign(),
                                                cell.style(),
                                                cell.text(),
                                                inlines(cell.inlines(), origin),
                                                cell.blocks().stream().map(b -> rebase(b, origin)).toList(),
                                                origin.apply(cell.span())))
                                        .toList(),
                                origin.apply(row.span())))
                        .toList());
    }

    private static ListItem item(ListItem item, UnaryOperator<SourceSpan> origin) {
        return new ListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.spaceAfterMarker(),
                item.lines(),
                inlines(item.principalInlines(), origin),
                attachments(item.attachments(), origin),
                origin.apply(item.span()));
    }

    private static DListItem item(DListItem item, UnaryOperator<SourceSpan> origin) {
        return new DListItem(
                item.gapBefore(),
                item.indent(),
                item.marker(),
                item.lines(),
                item.termInlines().stream().map(t -> inlines(t, origin)).toList(),
                inlines(item.principalInlines(), origin),
                attachments(item.attachments(), origin),
                origin.apply(item.span()));
    }

    private static List<Attachment> attachments(
            List<Attachment> attachments, UnaryOperator<SourceSpan> origin) {
        return attachments.stream().map(a -> a.withBlock(rebase(a.block(), origin))).toList();
    }

    private static BlockMeta meta(BlockMeta meta, UnaryOperator<SourceSpan> origin) {
        return new BlockMeta(meta.gapBefore(), meta.lines().stream().map(l -> metaLine(l, origin)).toList());
    }

    private static MetaLine metaLine(MetaLine line, UnaryOperator<SourceSpan> origin) {
        return switch (line) {
            case MetaLine.AttrLine attrs -> new MetaLine.AttrLine(attrs.raw(), attrs.attrs(), origin.apply(attrs.span()));
            case MetaLine.TitleLine title ->
                    new MetaLine.TitleLine(
                            title.raw(),
                            title.title(),
                            inlines(title.inlines(), origin),
                            origin.apply(title.span()));
            case MetaLine.BlankLine blank -> new MetaLine.BlankLine(blank.raw(), origin.apply(blank.span()));
            case MetaLine.AnchorLine anchor ->
                    new MetaLine.AnchorLine(
                            anchor.raw(), anchor.id(), anchor.reftext(), origin.apply(anchor.span()));
        };
    }

    private static List<Inline> inlines(List<Inline> inlines, UnaryOperator<SourceSpan> origin) {
        return inlines.stream().map(i -> inline(i, origin)).toList();
    }

    private static Inline inline(Inline inline, UnaryOperator<SourceSpan> origin) {
        return switch (inline) {
            case Inline.Text text -> new Inline.Text(text.value(), origin.apply(text.span()));
            case Inline.Span span ->
                    span.withInlines(inlines(span.inlines(), origin)).withSpan(origin.apply(span.span()));
            case Inline.Ref ref ->
                    new Inline.Ref(
                            ref.target(),
                            ref.form(),
                            inlines(ref.inlines(), origin),
                            origin.apply(ref.span()));
            case Inline.Macro macro ->
                    new Inline.Macro(
                            macro.name(),
                            macro.target(),
                            macro.attrs(),
                            macro.form(),
                            macro.raw(),
                            origin.apply(macro.span()));
            case Inline.Passthrough pass ->
                    new Inline.Passthrough(pass.value(), pass.form(), origin.apply(pass.span()));
            case Inline.AttributeRef ref -> new Inline.AttributeRef(ref.name(), ref.raw(), origin.apply(ref.span()));
            case Inline.Escaped escaped -> new Inline.Escaped(escaped.value(), escaped.raw(), origin.apply(escaped.span()));
            case Inline.LineBreak lineBreak -> new Inline.LineBreak(lineBreak.raw(), origin.apply(lineBreak.span()));
        };
    }
}
