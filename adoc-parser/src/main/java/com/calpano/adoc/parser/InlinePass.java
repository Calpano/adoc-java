package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the inline parser over a parsed document and rebuilds it with the results.
 *
 * <p>A separate pass rather than a step inside {@link BlockParser}, for the reason the grammar is
 * split in the first place: inline parsing wants a block's principal text, which only exists once
 * the block is complete. Keeping it separate also keeps the block parser free of inline concerns.
 *
 * <p>Nothing is replaced, only added. The verbatim lines a block was parsed from stay exactly as
 * they were, so the generator still splices from source and the round-trip guarantee is untouched.
 * Verbatim blocks — listing, literal, passthrough, comment — get no inline pass at all, because
 * their content is not markup.
 */
final class InlinePass {

    private InlinePass() {}

    static Document apply(Document document) {
        return document.withBlocks(blocks(document.blocks()));
    }

    private static List<Block> blocks(List<Block> blocks) {
        List<Block> out = new ArrayList<>(blocks.size());
        for (Block block : blocks) {
            out.add(block(block));
        }
        return out;
    }

    private static Block block(Block block) {
        return switch (block) {
            case Block.Paragraph paragraph ->
                    paragraph
                            .withInlines(InlineParser.parseText(paragraph.rawText(), paragraph.textStart()))
                            .withMeta(meta(paragraph.meta()));
            case Block.Heading heading ->
                    heading
                            .withTitle(InlineParser.parse(heading.titleRaw(), heading.titleStart()))
                            .withMeta(meta(heading.meta()));
            case Block.Delimited delimited ->
                    delimited.withBlocks(blocks(delimited.blocks())).withMeta(meta(delimited.meta()));
            case Block.ListBlock list ->
                    list.withItems(list.items().stream().map(InlinePass::listItem).toList())
                            .withMeta(meta(list.meta()));
            case Block.DList list ->
                    list.withItems(list.items().stream().map(InlinePass::dlistItem).toList())
                            .withMeta(meta(list.meta()));
            default -> block;
        };
    }

    private static ListItem listItem(ListItem item) {
        return item.withPrincipalInlines(
                        InlineParser.parseText(item.rawPrincipal(), item.principalStart()))
                .withAttachments(attachments(item.attachments()));
    }

    private static DListItem dlistItem(DListItem item) {
        List<String> terms = item.terms();
        List<Integer> starts = item.termStarts();
        List<List<Inline>> parsed = new ArrayList<>(terms.size());
        for (int i = 0; i < terms.size(); i++) {
            int start = i < starts.size() ? starts.get(i) : InlineParser.NO_SOURCE;
            parsed.add(InlineParser.parse(terms.get(i), start));
        }
        return item.withInlines(
                        parsed, InlineParser.parseText(item.rawPrincipal(), item.principalStart()))
                .withAttachments(attachments(item.attachments()));
    }

    private static List<Attachment> attachments(List<Attachment> attachments) {
        if (attachments.isEmpty()) {
            return attachments;
        }
        return attachments.stream().map(a -> a.withBlock(block(a.block()))).toList();
    }

    /** Block titles are inline content too: {@code .A *bold* title}. */
    private static BlockMeta meta(BlockMeta meta) {
        if (meta.title() == null) {
            return meta;
        }
        List<MetaLine> lines = new ArrayList<>(meta.lines().size());
        for (MetaLine line : meta.lines()) {
            lines.add(
                    line instanceof MetaLine.TitleLine title
                            ? title.withInlines(InlineParser.parse(title.title(), title.titleStart()))
                            : line);
        }
        return new BlockMeta(meta.gapBefore(), lines);
    }
}
