package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.model.XrefTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives a cross reference its link text.
 *
 * <p>{@code <<id>>} says where to go and nothing about what to call it; the ASG wants the text,
 * and only the whole document can supply it. So this runs after everything else has resolved: it
 * collects what each identified block is called — an anchor's reftext, else the block's title —
 * and fills in the references that gave no text of their own.
 *
 * <p>Only <em>explicit</em> identifiers count. Generating an id from a section title is a separate
 * decision with its own attribute ({@code idprefix}, {@code idseparator}, and {@code sectids} to
 * turn it off), and inventing one here would make {@code <<Section Title>>} resolve in a way the
 * document never asked for.
 */
final class Xrefs {

    private final Map<String, List<Inline>> targets;
    private final Set<String> included;

    /**
     * @param targets what each identified block is called
     * @param included the files whose content is part of this document, without their extension
     */
    Xrefs(Map<String, List<Inline>> targets, Set<String> included) {
        this.targets = targets;
        this.included = included;
    }

    static void collect(List<Block> blocks, Map<String, List<Inline>> targets) {
        for (Block block : blocks) {
            String id = block.meta().id();
            if (id != null) {
                targets.putIfAbsent(id, label(block));
            }
            switch (block) {
                case Block.Delimited delimited -> collect(delimited.blocks(), targets);
                case Block.ListBlock list -> {
                    for (ListItem item : list.items()) {
                        collectAttachments(item.attachments(), targets);
                    }
                }
                case Block.DList list -> {
                    for (DListItem item : list.items()) {
                        collectAttachments(item.attachments(), targets);
                    }
                }
                default -> {
                    // no children that can carry an anchor
                }
            }
        }
    }

    private static void collectAttachments(
            List<Attachment> attachments, Map<String, List<Inline>> targets) {
        collect(attachments.stream().map(Attachment::block).toList(), targets);
    }

    /** What the target is called: its anchor's reftext, its heading, or its block title. */
    private static List<Inline> label(Block block) {
        for (MetaLine line : block.meta().lines()) {
            if (line instanceof MetaLine.AnchorLine anchor && anchor.reftext() != null) {
                return List.of(new Inline.Text(anchor.reftext(), null));
            }
        }
        if (block instanceof Block.Heading heading) {
            return heading.title().isEmpty()
                    ? List.of(new Inline.Text(heading.titleRaw(), null))
                    : Spans.inlines(heading.title(), null);
        }
        List<Inline> title = block.meta().titleInlines();
        if (!title.isEmpty()) {
            return Spans.inlines(title, null);
        }
        String raw = block.meta().title();
        return raw == null ? List.of() : List.of(new Inline.Text(raw, null));
    }

    List<Block> resolve(List<Block> blocks) {
        List<Block> out = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            out.add(block(block));
        }
        return out;
    }

    private Block block(Block block) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    paragraph.withInlines(inlines(paragraph.inlines()));
            case Block.Heading heading -> heading.withTitle(inlines(heading.title()));
            case Block.Delimited delimited ->
                    delimited
                            .withBlocks(resolve(delimited.blocks()))
                            .withTable(table(delimited.table()));
            case Block.ListBlock list ->
                    list.withItems(
                            list.items().stream()
                                    .map(
                                            item ->
                                                    item.withPrincipalInlines(
                                                                    inlines(item.principalInlines()))
                                                            .withAttachments(
                                                                    attachments(item.attachments())))
                                    .toList());
            case Block.DList list ->
                    list.withItems(
                            list.items().stream()
                                    .map(
                                            item ->
                                                    item.withInlines(
                                                                    item.termInlines().stream()
                                                                            .map(t -> inlines(t))
                                                                            .toList(),
                                                                    inlines(item.principalInlines()))
                                                            .withAttachments(
                                                                    attachments(item.attachments())))
                                    .toList());
            default -> block;
        };
    }

    private List<Attachment> attachments(List<Attachment> attachments) {
        return attachments.stream().map(a -> a.withBlock(block(a.block()))).toList();
    }

    private List<Inline> inlines(List<Inline> inlines) {
        List<Inline> out = new ArrayList<>(inlines.size());
        for (Inline inline : inlines) {
            switch (inline) {
                case Inline.Ref ref -> out.add(ref(ref));
                case Inline.Span span ->
                        out.add(
                                new Inline.Span(
                                        span.variant(),
                                        span.form(),
                                        inlines(span.inlines()),
                                        span.span()));
                default -> out.add(inline);
            }
        }
        return out;
    }

    private Inline.Ref ref(Inline.Ref ref) {
        XrefTarget target = XrefTarget.of(ref);
        Inline.Ref local = ref;
        if (target.toSource() && included.contains(target.path())) {
            // The file is part of this document, so a link to it would leave for a page that may
            // not exist. The # keeps an id with a dot in it from reading as a file again.
            String fragment = target.fragment() == null ? "" : target.fragment();
            local = new Inline.Ref("#" + fragment, ref.form(), ref.inlines(), ref.span());
        } else if (target.path() != null) {
            return ref;
        }
        List<Inline> label = targets.get(XrefTarget.of(local).fragment());
        return !local.inlines().isEmpty() || label == null || label.isEmpty()
                ? local
                : new Inline.Ref(local.target(), local.form(), label, local.span());
    }

    private TableStructure table(TableStructure table) {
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
                                row.cells().stream().map(this::cell).toList(),
                                row.span()))
                        .toList());
    }

    private TableStructure.TableCell cell(TableStructure.TableCell cell) {
        return new TableStructure.TableCell(
                cell.colspan(),
                cell.rowspan(),
                cell.halign(),
                cell.valign(),
                cell.style(),
                cell.text(),
                inlines(cell.inlines()),
                resolve(cell.blocks()),
                cell.span());
    }
}
