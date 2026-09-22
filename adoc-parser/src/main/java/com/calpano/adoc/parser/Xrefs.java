package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

    private Xrefs() {}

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

    static List<Block> resolve(List<Block> blocks, Map<String, List<Inline>> targets) {
        List<Block> out = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            out.add(block(block, targets));
        }
        return out;
    }

    private static Block block(Block block, Map<String, List<Inline>> targets) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    paragraph.withInlines(inlines(paragraph.inlines(), targets));
            case Block.Heading heading -> heading.withTitle(inlines(heading.title(), targets));
            case Block.Delimited delimited ->
                    delimited.withBlocks(resolve(delimited.blocks(), targets));
            case Block.ListBlock list ->
                    list.withItems(
                            list.items().stream()
                                    .map(
                                            item ->
                                                    item.withPrincipalInlines(
                                                                    inlines(item.principalInlines(), targets))
                                                            .withAttachments(
                                                                    attachments(item.attachments(), targets)))
                                    .toList());
            case Block.DList list ->
                    list.withItems(
                            list.items().stream()
                                    .map(
                                            item ->
                                                    item.withInlines(
                                                                    item.termInlines().stream()
                                                                            .map(t -> inlines(t, targets))
                                                                            .toList(),
                                                                    inlines(item.principalInlines(), targets))
                                                            .withAttachments(
                                                                    attachments(item.attachments(), targets)))
                                    .toList());
            default -> block;
        };
    }

    private static List<Attachment> attachments(
            List<Attachment> attachments, Map<String, List<Inline>> targets) {
        return attachments.stream().map(a -> a.withBlock(block(a.block(), targets))).toList();
    }

    private static List<Inline> inlines(List<Inline> inlines, Map<String, List<Inline>> targets) {
        List<Inline> out = new ArrayList<>(inlines.size());
        for (Inline inline : inlines) {
            switch (inline) {
                case Inline.Ref ref when ref.inlines().isEmpty() -> {
                    List<Inline> label = targets.get(ref.target());
                    out.add(
                            label == null || label.isEmpty()
                                    ? ref
                                    : new Inline.Ref(ref.target(), ref.form(), label, ref.span()));
                }
                case Inline.Span span ->
                        out.add(
                                new Inline.Span(
                                        span.variant(),
                                        span.form(),
                                        inlines(span.inlines(), targets),
                                        span.span()));
                default -> out.add(inline);
            }
        }
        return out;
    }
}
