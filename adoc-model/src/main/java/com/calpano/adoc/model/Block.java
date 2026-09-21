package com.calpano.adoc.model;

import java.util.List;

/**
 * A block-level node.
 *
 * <p>Every block carries a {@link BlockMeta} holding the exact whitespace and metadata lines that
 * precede it, and a {@link SourceSpan} when it came from source. Together these make the model a
 * superset of the ASG: nothing between the start and end of a block is discarded.
 */
public sealed interface Block extends Node
        permits Block.Paragraph,
                Block.Heading,
                Block.Delimited,
                Block.ListBlock,
                Block.DList,
                Block.AttributeEntry,
                Block.LineComment,
                Block.Break,
                Block.Macro {

    BlockMeta meta();

    /** A run of contiguous non-blank lines. */
    record Paragraph(BlockMeta meta, List<String> lines, SourceSpan span) implements Block {
        public Paragraph {
            lines = List.copyOf(lines);
        }

        public String text() {
            return String.join("\n", lines);
        }
    }

    /**
     * A section title or discrete heading. {@code level} is 0 for the document title
     * ({@code = Title}), 1 for {@code == Title}, and so on.
     */
    record Heading(
            BlockMeta meta,
            int level,
            String marker,
            String spaceAfterMarker,
            String titleRaw,
            SourceSpan span)
            implements Block {

        public boolean isDiscrete() {
            return meta.hasStyle("discrete") || meta.hasStyle("float");
        }
    }

    /**
     * A delimited block.
     *
     * <p>Verbatim kinds keep their content as {@code rawLines}; compound kinds parse it into
     * {@code blocks}. {@code openDelimiter} and {@code closeDelimiter} are stored verbatim because
     * delimiter length is significant: it is what makes nesting of same-kind blocks possible, and
     * it is an explicit topic of a specification decision record. A {@code null} close delimiter
     * means the block was left unterminated at end of input.
     */
    record Delimited(
            BlockMeta meta,
            DelimiterKind kind,
            String openDelimiter,
            String closeDelimiter,
            List<String> rawLines,
            List<Block> blocks,
            String innerTrailingGap,
            SourceSpan span)
            implements Block {

        public Delimited {
            rawLines = List.copyOf(rawLines);
            blocks = List.copyOf(blocks);
        }

        public boolean isTerminated() {
            return closeDelimiter != null;
        }
    }

    /** An ordered or unordered list. */
    record ListBlock(BlockMeta meta, ListKind kind, List<ListItem> items, SourceSpan span)
            implements Block {
        public ListBlock {
            items = List.copyOf(items);
        }

        /** The marker of the first item, which the ASG reports for the list as a whole. */
        public String marker() {
            return items.isEmpty() ? "" : items.get(0).marker();
        }
    }

    /** A description list. */
    record DList(BlockMeta meta, List<DListItem> items, SourceSpan span) implements Block {
        public DList {
            items = List.copyOf(items);
        }

        public String marker() {
            return items.isEmpty() ? "" : items.get(0).marker();
        }
    }

    /** {@code :name: value}, {@code :name!:} or {@code :!name:} */
    record AttributeEntry(
            BlockMeta meta, String raw, String name, String value, boolean unset, SourceSpan span)
            implements Block {}

    /** A {@code //} line comment. Invisible to the ASG, mandatory for round-tripping. */
    record LineComment(BlockMeta meta, String raw, SourceSpan span) implements Block {}

    /** A thematic ({@code '''}) or page ({@code <<<}) break. */
    record Break(BlockMeta meta, BreakKind kind, String raw, SourceSpan span) implements Block {}

    /** A block macro line: {@code image::target[attrs]}, {@code include::...}, {@code ifdef::...} */
    record Macro(
            BlockMeta meta,
            String raw,
            String name,
            String target,
            AttrList attrs,
            SourceSpan span)
            implements Block {}
}
