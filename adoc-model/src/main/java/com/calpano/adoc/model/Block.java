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
                Block.Literal,
                Block.Heading,
                Block.Delimited,
                Block.ListBlock,
                Block.DList,
                Block.AttributeEntry,
                Block.AuthorLine,
                Block.RevisionLine,
                Block.LineComment,
                Block.Break,
                Block.Macro {

    BlockMeta meta();

    /**
     * A run of contiguous non-blank lines.
     *
     * <p>{@code lines} is the verbatim source and stays the carrier for generation;
     * {@code inlines} is the same text parsed, and is what semantic consumers read. It is empty
     * for a paragraph built in code, and {@link #text()} is then the whole content.
     */
    record Paragraph(BlockMeta meta, List<String> lines, List<Inline> inlines, SourceSpan span)
            implements Block {

        public Paragraph {
            lines = List.copyOf(lines);
            inlines = List.copyOf(inlines);
        }

        public Paragraph(BlockMeta meta, List<String> lines, SourceSpan span) {
            this(meta, lines, List.of(), span);
        }

        public String text() {
            return String.join("\n", lines);
        }

        /** The absolute offset {@link #text()} starts at, or {@code -1} when there is no source. */
        public int textStart() {
            return span == null ? -1 : span.start();
        }

        public Paragraph withInlines(List<Inline> parsed) {
            return new Paragraph(meta, lines, parsed, span);
        }

        public Paragraph withMeta(BlockMeta replacement) {
            return new Paragraph(replacement, lines, inlines, span);
        }
    }

    /**
     * A section title or discrete heading. {@code level} is 0 for the document title
     * ({@code = Title}), 1 for {@code == Title}, and so on.
     */
    /**
     * A run of indented lines: a literal block written without a delimiter.
     *
     * <p>Indentation is the block's, not its content's, so the ASG reports the text with the
     * common leading whitespace removed while {@link #lines()} keeps every byte for the generator.
     * It is verbatim, so nothing in it is parsed as inline markup -- an asterisk in an indented
     * block is an asterisk.
     *
     * <p>The run ends at a blank line and not before: an unindented line in the middle of one is
     * swallowed rather than starting a paragraph, which is
     * <a href="https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-lang/-/issues/38">upstream
     * issue #38</a> and, until it is settled, Asciidoctor's answer.
     */
    record Literal(BlockMeta meta, List<String> lines, SourceSpan span) implements Block {

        public Literal {
            lines = List.copyOf(lines);
        }

        /** The content, with the block's own indentation removed. */
        public String text() {
            int indent = Integer.MAX_VALUE;
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                indent = Math.min(indent, line.length() - line.stripLeading().length());
            }
            if (indent == Integer.MAX_VALUE || indent == 0) {
                return String.join("\n", lines);
            }
            List<String> stripped = new java.util.ArrayList<>(lines.size());
            for (String line : lines) {
                stripped.add(line.length() >= indent ? line.substring(indent) : line.stripLeading());
            }
            return String.join("\n", stripped);
        }

        public Literal withMeta(BlockMeta replacement) {
            return new Literal(replacement, lines, span);
        }
    }

    record Heading(
            BlockMeta meta,
            int level,
            String marker,
            String spaceAfterMarker,
            String titleRaw,
            List<Inline> title,
            SourceSpan span)
            implements Block {

        public Heading {
            title = List.copyOf(title);
        }

        public Heading(
                BlockMeta meta,
                int level,
                String marker,
                String spaceAfterMarker,
                String titleRaw,
                SourceSpan span) {
            this(meta, level, marker, spaceAfterMarker, titleRaw, List.of(), span);
        }

        public boolean isDiscrete() {
            return meta.hasStyle("discrete") || meta.hasStyle("float");
        }

        /** The absolute offset {@code titleRaw} starts at, or {@code -1} without source. */
        public int titleStart() {
            return span == null ? -1 : span.start() + marker.length() + spaceAfterMarker.length();
        }

        public Heading withTitle(List<Inline> parsed) {
            return new Heading(meta, level, marker, spaceAfterMarker, titleRaw, parsed, span);
        }

        public Heading withMeta(BlockMeta replacement) {
            return new Heading(replacement, level, marker, spaceAfterMarker, titleRaw, title, span);
        }

        /**
         * The same heading at another depth, with the marker rebuilt to match.
         *
         * <p>Used by the processing phase for {@code leveloffset}. The marker has to follow the
         * level or the two would disagree, and the marker is what a generator writes.
         */
        public Heading withLevel(int replacement) {
            int level = Math.max(0, replacement);
            return new Heading(
                    meta, level, "=".repeat(level + 1), spaceAfterMarker, titleRaw, title, span);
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
     *
     * @param contentSpan the span of what is between the delimiters, which is not derivable from
     *     {@code span} once metadata lines and delimiter length vary. The ASG reports it as the
     *     location of a verbatim block's text.
     */
    record Delimited(
            BlockMeta meta,
            DelimiterKind kind,
            String openDelimiter,
            String closeDelimiter,
            List<String> rawLines,
            List<Block> blocks,
            String innerTrailingGap,
            SourceSpan contentSpan,
            SourceSpan span,
            TableStructure table)
            implements Block {

        public Delimited {
            rawLines = List.copyOf(rawLines);
            blocks = List.copyOf(blocks);
        }

        /**
         * A table's reading of its own raw lines, or {@code null} for every other kind of block.
         *
         * <p>It is derived, never authoritative: {@link #rawLines()} is what the generator emits,
         * so a table round-trips whatever we made of it. See {@link TableStructure}.
         */
        public TableStructure table() {
            return table;
        }

        /** The same block without the table reading, for the parser to fill in afterwards. */
        public Delimited withTable(TableStructure replacement) {
            return new Delimited(
                    meta, kind, openDelimiter, closeDelimiter, rawLines, blocks, innerTrailingGap,
                    contentSpan, span, replacement);
        }

        public boolean isTerminated() {
            return closeDelimiter != null;
        }

        public Delimited withBlocks(List<Block> replacement) {
            return new Delimited(
                    meta, kind, openDelimiter, closeDelimiter, rawLines, replacement,
                    innerTrailingGap, contentSpan, span, table);
        }

        public Delimited withMeta(BlockMeta replacement) {
            return new Delimited(
                    replacement, kind, openDelimiter, closeDelimiter, rawLines, blocks,
                    innerTrailingGap, contentSpan, span, table);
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

        public ListBlock withItems(List<ListItem> replacement) {
            return new ListBlock(meta, kind, replacement, span);
        }

        public ListBlock withMeta(BlockMeta replacement) {
            return new ListBlock(replacement, kind, items, span);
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

        public DList withItems(List<DListItem> replacement) {
            return new DList(meta, replacement, span);
        }

        public DList withMeta(BlockMeta replacement) {
            return new DList(replacement, items, span);
        }
    }

    /** {@code :name: value}, {@code :name!:} or {@code :!name:} */
    record AttributeEntry(
            BlockMeta meta, String raw, String name, String value, boolean unset, SourceSpan span)
            implements Block {}

    /**
     * The author line of the document header, {@code Kismet R. Lee <kismet@example.org>}.
     *
     * <p>{@code raw} is what the generator emits; {@code authors} is what it says.
     */
    record AuthorLine(BlockMeta meta, String raw, List<Author> authors, SourceSpan span)
            implements Block {
        public AuthorLine {
            authors = List.copyOf(authors);
        }

        public AuthorLine withAuthors(List<Author> replacement) {
            return new AuthorLine(meta, raw, replacement, span);
        }
    }

    /**
     * The revision line below the author line, {@code v1.0, 2026-11-24: First}. Each part is
     * {@code null} when the line does not give it.
     */
    record RevisionLine(
            BlockMeta meta, String raw, String number, String date, String remark, SourceSpan span)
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
