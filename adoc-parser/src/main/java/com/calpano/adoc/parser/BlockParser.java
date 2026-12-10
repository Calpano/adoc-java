package com.calpano.adoc.parser;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.BreakKind;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.DelimiterKind;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.ListKind;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.Source;
import com.calpano.adoc.model.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;

/**
 * The block-level parser.
 *
 * <p>Scannerless and context-sensitive: the meaning of a line depends on where it is read, so
 * there is no token stream and the dispatch order in {@link #parseBlock} is load-bearing. It
 * resolves the ambiguities the way PEG ordered choice does — delimiters before list markers,
 * because {@code ****} is a sidebar and {@code * } is a bullet.
 *
 * <p>The parser never discards input. Every byte ends up in a block, in a metadata line, or in a
 * recorded gap, which is what makes {@code render(parse(s)).equals(s)} hold.
 */
public final class BlockParser {

    private final LineReader reader;
    private final Source source;

    /** The block macros this parse knows; any other name::target[] line is text. */
    private final BlockMacros macros = BlockMacros.current();

    private BlockParser(Source source) {
        this.source = source;
        this.reader = new LineReader(source.text());
    }

    public static Document parse(String raw, String origin) {
        return parse(raw, origin, true);
    }

    /**
     * Parses text that goes into the middle of a document: an include below the header, a table
     * cell. It has no header of its own, so a line below a level-0 title is not an author.
     */
    static Document parseBody(String raw, String origin) {
        return parse(raw, origin, false);
    }

    private static Document parse(String raw, String origin, boolean withHeader) {
        Source source = Source.of(raw, origin);
        BlockParser parser = new BlockParser(source);
        Blocks blocks = withHeader ? parser.parseDocument() : parser.parseBlocks(null);
        Document document =
                new Document(blocks.blocks(), blocks.trailingGap(), source.endsWithNewline(), source);
        return InlinePass.apply(document);
    }

    public static Document parse(String raw) {
        return parse(raw, "<memory>");
    }

    /** A run of blocks plus the whitespace that followed them. */
    private record Blocks(List<Block> blocks, String trailingGap) {}

    /**
     * Parses blocks until {@code stop} matches the next significant line, or until end of input.
     * The gap preceding the stopping line is returned rather than consumed into a block.
     */
    private Blocks parseBlocks(Predicate<Line> stop) {
        List<Block> blocks = new ArrayList<>();
        while (true) {
            String gap = reader.consumeBlankLines();
            if (reader.atEnd() || (stop != null && stop.test(reader.peek()))) {
                return new Blocks(blocks, gap);
            }
            blocks.add(parseBlock(consumeMeta(gap, stop)));
        }
    }

    /** Where in the document header the parser is. */
    private enum Header {
        /** Only attribute entries, comments and conditionals so far. */
        BEFORE_TITLE,
        /** Right below the title: the next line may be the author line. */
        AFTER_TITLE,
        /** Right below the author line: the next line may be the revision line. */
        AFTER_AUTHOR,
        OVER
    }

    /** All blocks of a document, with the author and revision lines of its header recognised. */
    private Blocks parseDocument() {
        List<Block> blocks = new ArrayList<>();
        Header header = Header.BEFORE_TITLE;
        while (true) {
            String gap = reader.consumeBlankLines();
            if (reader.atEnd()) {
                return new Blocks(blocks, gap);
            }
            if (header != Header.BEFORE_TITLE && !gap.isEmpty()) {
                header = Header.OVER; // a blank line ends the header
            }
            Block line = headerLine(header, gap);
            Block block = line == null ? parseBlock(consumeMeta(gap, null)) : line;
            header = after(header, block);
            blocks.add(block);
        }
    }

    private static Header after(Header header, Block block) {
        return switch (block) {
            case Block.AuthorLine ignored -> Header.AFTER_AUTHOR;
            case Block.Heading title
                    when header == Header.BEFORE_TITLE
                            && title.level() == 0
                            && !title.isDiscrete() -> Header.AFTER_TITLE;
            default -> staysInHeader(block) ? header : Header.OVER;
        };
    }

    /** The author or revision line the reader stands at, consumed, or {@code null}. */
    private Block headerLine(Header header, String gap) {
        if (header != Header.AFTER_TITLE && header != Header.AFTER_AUTHOR) {
            return null;
        }
        Line line = reader.peek();
        SourceSpan span = new SourceSpan(line.start(), line.end());
        if (header == Header.AFTER_TITLE
                && (startsParagraph(line) || HeaderLines.looksLikeAuthor(line.text()))) {
            reader.next();
            return new Block.AuthorLine(
                    BlockMeta.gap(gap), line.text(), HeaderLines.authors(line.text()), span);
        }
        if (header == Header.AFTER_AUTHOR && startsParagraph(line)) {
            Block.RevisionLine revision =
                    HeaderLines.revision(BlockMeta.gap(gap), line.text(), span);
            if (revision != null) {
                reader.next();
            }
            return revision;
        }
        return null;
    }

    /** Attribute entries, comments and conditionals may stand anywhere in the header. */
    private static boolean staysInHeader(Block block) {
        return switch (block) {
            case Block.AttributeEntry ignored -> true;
            case Block.LineComment ignored -> true;
            case Block.Delimited delimited -> delimited.kind() == DelimiterKind.COMMENT;
            case Block.Macro macro ->
                    List.of("ifdef", "ifndef", "ifeval", "endif").contains(macro.name());
            default -> false;
        };
    }

    private boolean startsParagraph(Line line) {
        return !startsOtherBlock(line) && !startsIndented(line) && metaLine(line) == null;
    }

    /**
     * Consumes the metadata lines that belong to the next block, and the blank lines among and
     * after them: AsciiDoc reads over those to the block.
     *
     * <p>If no block follows -- the input ends, or {@code stop} closes the enclosing block -- the
     * lines were not metadata after all, so the reader is rewound and they are parsed as ordinary
     * content.
     */
    private BlockMeta consumeMeta(String gapBefore, Predicate<Line> stop) {
        int mark = reader.mark();
        List<MetaLine> lines = new ArrayList<>();
        boolean any = false;
        while (!reader.atEnd()) {
            Line line = reader.peek();
            if (line.isBlank()) {
                if (!any) {
                    break;
                }
                lines.add(new MetaLine.BlankLine(line.text(), new SourceSpan(line.start(), line.end())));
                reader.next();
                continue;
            }
            MetaLine parsed = metaLine(line);
            if (parsed == null) {
                break;
            }
            any = true;
            lines.add(parsed);
            reader.next();
        }
        if (lines.isEmpty()) {
            return BlockMeta.gap(gapBefore);
        }
        if (reader.atEnd() || (stop != null && stop.test(reader.peek()))) {
            reader.reset(mark);
            return BlockMeta.gap(gapBefore);
        }
        return new BlockMeta(gapBefore, lines);
    }

    private MetaLine metaLine(Line line) {
        SourceSpan span = new SourceSpan(line.start(), line.end());
        Matcher anchor = Syntax.ANCHOR_LINE.matcher(line.text());
        if (anchor.matches()) {
            String[] parts = anchor.group(1).split(",", 2);
            return new MetaLine.AnchorLine(
                    line.text(), parts[0].trim(), parts.length > 1 ? parts[1].trim() : null, span);
        }
        if (Syntax.delimiterKind(line) == null) {
            Matcher attrs = Syntax.ATTR_LINE.matcher(line.text());
            if (attrs.matches()) {
                return new MetaLine.AttrLine(
                        line.text(), AttrList.parse(attrs.group(1)), span);
            }
        }
        Matcher title = Syntax.TITLE_LINE.matcher(line.text());
        if (title.matches() && Syntax.delimiterKind(line) == null) {
            return new MetaLine.TitleLine(line.text(), title.group(1), span);
        }
        return null;
    }

    /** Dispatches on the current line. Order matters; see the class comment. */
    private Block parseBlock(BlockMeta meta) {
        if (reader.atEnd()) {
            int at = reader.offset();
            return new Block.Paragraph(meta, List.of(), new SourceSpan(at, at));
        }
        Line line = reader.peek();

        DelimiterKind delimiter = Syntax.delimiterKind(line);
        if (delimiter != null) {
            return parseDelimited(meta, delimiter);
        }
        Matcher heading = Syntax.HEADING.matcher(line.text());
        if (heading.matches()) {
            reader.next();
            return new Block.Heading(
                    meta,
                    heading.group(1).length() - 1,
                    heading.group(1),
                    heading.group(2),
                    heading.group(3),
                    new SourceSpan(line.start(), line.end()));
        }
        if (Syntax.THEMATIC_BREAK.matcher(line.text()).matches()) {
            reader.next();
            return new Block.Break(
                    meta, BreakKind.THEMATIC, line.text(), new SourceSpan(line.start(), line.end()));
        }
        if (Syntax.PAGE_BREAK.matcher(line.text()).matches()) {
            reader.next();
            return new Block.Break(
                    meta, BreakKind.PAGE, line.text(), new SourceSpan(line.start(), line.end()));
        }
        Matcher entry = Syntax.ATTRIBUTE_ENTRY.matcher(line.text());
        if (entry.matches()) {
            reader.next();
            boolean unset = !entry.group(1).isEmpty() || !entry.group(3).isEmpty();
            // A value ending in a backslash continues on the next line. The raw text keeps every
            // line so the entry still round-trips; the value is the lines joined by one space,
            // with the backslashes and the continuation lines' indentation gone. See
            // spec/undecided.adoc#i41 for what Asciidoctor does, which is this.
            StringBuilder raw = new StringBuilder(line.text());
            StringBuilder value = new StringBuilder(entry.group(4).stripLeading());
            int end = line.end();
            while (continues(value) && !reader.atEnd() && !reader.peek().isBlank()) {
                Line next = reader.next();
                raw.append('\n').append(next.text());
                // The backslash goes, and so does the space that usually precedes it: the two
                // lines are joined by exactly one space, never two.
                value.setLength(value.length() - 1);
                while (!value.isEmpty() && Character.isWhitespace(value.charAt(value.length() - 1))) {
                    value.setLength(value.length() - 1);
                }
                value.append(value.isEmpty() ? "" : " ").append(next.text().strip());
                end = next.end();
            }
            return new Block.AttributeEntry(
                    meta,
                    raw.toString(),
                    entry.group(2),
                    value.toString().strip(),
                    unset,
                    new SourceSpan(line.start(), end));
        }
        if (Syntax.isLineComment(line)) {
            reader.next();
            return new Block.LineComment(meta, line.text(), new SourceSpan(line.start(), line.end()));
        }
        Matcher macro = Syntax.BLOCK_MACRO.matcher(line.text());
        if (macro.matches() && macros.knows(macro.group(1))) {
            reader.next();
            return new Block.Macro(
                    meta,
                    line.text(),
                    macro.group(1),
                    macro.group(2),
                    AttrList.parse(macro.group(3)),
                    new SourceSpan(line.start(), line.end()));
        }
        Syntax.ListMarker marker = Syntax.listMarker(line);
        if (marker != null) {
            return parseList(meta, marker);
        }
        if (Syntax.dlistMarker(line) != null) {
            return parseDList(meta);
        }
        // An indented run is a literal block, not a paragraph -- unless an explicit style says
        // what it is, in which case the style wins. See spec/undecided.adoc#i38.
        if (startsIndented(line) && meta.style() == null) {
            return parseLiteral(meta);
        }
        return parseParagraph(meta);
    }

    /** True when a value ends in the backslash that carries it onto the next line. */
    private static boolean continues(CharSequence value) {
        return value.length() > 0 && value.charAt(value.length() - 1) == '\\';
    }

    private static boolean startsIndented(Line line) {
        String text = line.text();
        return !text.isBlank() && (text.startsWith(" ") || text.startsWith("\t"));
    }

    /**
     * An indented literal block: every line to the next blank one, indentation and all.
     *
     * <p>An unindented line does not end it. That is Asciidoctor's answer to the question upstream
     * issue #38 leaves open, and until the issue is settled it is the one we follow.
     */
    private Block parseLiteral(BlockMeta meta) {
        int start = reader.peek().start();
        List<String> lines = new ArrayList<>();
        int end = start;
        while (!reader.atEnd() && !reader.peek().isBlank()) {
            Line line = reader.next();
            lines.add(line.text());
            end = line.end();
        }
        return new Block.Literal(meta, lines, new SourceSpan(start, end));
    }

    private Block parseParagraph(BlockMeta meta) {
        int start = reader.peek().start();
        List<String> lines = new ArrayList<>();
        while (!reader.atEnd()) {
            Line line = reader.peek();
            if (line.isBlank()) {
                break;
            }
            if (!lines.isEmpty() && interruptsParagraph(line)) {
                break;
            }
            // A paragraph that a list item holds ends where the next block is attached.
            if (!lines.isEmpty() && inListItem && Syntax.isContinuation(line)) {
                break;
            }
            lines.add(reader.next().text());
        }
        return new Block.Paragraph(meta, lines, new SourceSpan(start, reader.offset()));
    }

    /**
     * Whether a line ends a paragraph, as Asciidoctor's {@code read_paragraph_lines} decides: a
     * delimiter line, a block attribute line, or a preprocessor directive, which this model keeps
     * as a block of its own. A paragraph that a list item holds also ends at a list marker. A
     * heading, a block macro, an attribute entry or a break goes on as text; so does a comment
     * line, which the paragraph's inline text leaves out.
     */
    private boolean interruptsParagraph(Line line) {
        return endsText(line) || inListItem && startsListItem(line);
    }

    /** Whether a line ends the text of a list item, which runs on through headings and the like. */
    private boolean endsListText(Line line) {
        return endsText(line) || startsListItem(line);
    }

    /**
     * Whether a line ends a paragraph as Asciidoctor reads lines after its preprocessor: a blank
     * line, a delimiter line or a block attribute line.
     */
    static boolean endsParagraph(String text) {
        Line line = new Line(text, 0, text.length(), true);
        return line.isBlank()
                || Syntax.delimiterKind(line) != null
                || Syntax.BLOCK_ATTRIBUTE_LINE.matcher(text).matches();
    }

    private boolean endsText(Line line) {
        return Syntax.delimiterKind(line) != null
                || Syntax.BLOCK_ATTRIBUTE_LINE.matcher(line.text()).matches()
                || isDirective(line);
    }

    private static boolean startsListItem(Line line) {
        return Syntax.listMarker(line) != null || Syntax.dlistMarker(line) != null;
    }

    private static boolean isDirective(Line line) {
        Matcher macro = Syntax.BLOCK_MACRO.matcher(line.text());
        return macro.matches() && BlockMacros.DIRECTIVES.contains(macro.group(1));
    }

    /** Whether a line starts a block other than a paragraph; the header asks it of a would-be author line. */
    private boolean startsOtherBlock(Line line) {
        return Syntax.delimiterKind(line) != null
                || Syntax.BLOCK_ATTRIBUTE_LINE.matcher(line.text()).matches()
                || Syntax.HEADING.matcher(line.text()).matches()
                || Syntax.THEMATIC_BREAK.matcher(line.text()).matches()
                || Syntax.PAGE_BREAK.matcher(line.text()).matches()
                || Syntax.ATTRIBUTE_ENTRY.matcher(line.text()).matches()
                || Syntax.BLOCK_MACRO.matcher(line.text()).matches()
                || Syntax.isLineComment(line)
                || Syntax.listMarker(line) != null
                || Syntax.dlistMarker(line) != null;
    }

    /** Whether the block being parsed is one a list item holds, attached with {@code +}. */
    private boolean inListItem;

    /** The closing delimiters of the compound blocks the parser is inside, innermost first. */
    private final java.util.Deque<Predicate<Line>> enclosing = new java.util.ArrayDeque<>();

    private boolean closesEnclosing(Line line) {
        for (Predicate<Line> closes : enclosing) {
            if (closes.test(line)) {
                return true;
            }
        }
        return false;
    }

    private Block parseDelimited(BlockMeta meta, DelimiterKind kind) {
        Line open = reader.next();
        String token = open.text().strip();
        Predicate<Line> closes = line -> line.text().strip().equals(token);

        List<String> rawLines = new ArrayList<>();
        List<Block.Macro> directives = new ArrayList<>();
        List<Block> blocks = List.of();
        String innerTrailingGap = "";

        // Where the content starts: after the open delimiter's line ending, which is where the
        // reader stands right now. Recorded at the point of decision, not reconstructed later.
        int contentStart = reader.offset();
        // A block ends at its own closing delimiter, or at that of a block around it, as if not
        // closed: AsciiDoc finds the lines of the outer block first.
        Predicate<Line> ends = line -> closes.test(line) || closesEnclosing(line);
        if (kind.isVerbatim()) {
            while (!reader.atEnd() && !ends.test(reader.peek())) {
                Line line = reader.next();
                rawLines.add(line.text());
                Block.Macro directive = directive(line);
                if (directive != null) {
                    directives.add(directive);
                }
            }
        } else {
            enclosing.push(closes);
            boolean outer = inListItem;
            inListItem = false; // inside a delimited block, a + line is text again
            java.util.Deque<String> outerLists = openLists;
            openLists = new java.util.ArrayDeque<>(); // and a list marker starts a list of its own
            try {
                Blocks inner = parseBlocks(ends);
                blocks = inner.blocks();
                innerTrailingGap = inner.trailingGap();
            } finally {
                enclosing.pop();
                inListItem = outer;
                openLists = outerLists;
            }
        }
        // The blank lines before the close delimiter were consumed as the inner trailing gap; they
        // are not content, so they are not in the content span.
        int contentEnd = reader.offset() - innerTrailingGap.length();

        String closeDelimiter = null;
        if (!reader.atEnd() && closes.test(reader.peek())) {
            closeDelimiter = reader.next().text();
        }
        Block.Delimited delimited = new Block.Delimited(
                meta,
                kind,
                open.text(),
                closeDelimiter,
                rawLines,
                blocks,
                innerTrailingGap,
                new SourceSpan(contentStart, Math.max(contentStart, contentEnd)),
                new SourceSpan(open.start(), reader.offset()),
                null,
                directives);
        // A table is kept verbatim like any other verbatim block; what its lines mean is read
        // separately, so the raw lines stay the thing the generator emits.
        return kind == DelimiterKind.TABLE ? delimited.withTable(TableParser.parse(delimited)) : delimited;
    }

    /** The preprocessor directives AsciiDoc runs on any line, a verbatim one too. */
    private static final java.util.Set<String> DIRECTIVES = java.util.Set.of("include", "ifdef", "ifndef", "ifeval", "endif");

    /** A line of a verbatim block as the directive it is, or {@code null}. */
    private static Block.Macro directive(Line line) {
        Matcher macro = Syntax.BLOCK_MACRO.matcher(line.text());
        if (!macro.matches() || !DIRECTIVES.contains(macro.group(1))) {
            return null;
        }
        return new Block.Macro(
                BlockMeta.NONE,
                line.text(),
                macro.group(1),
                macro.group(2),
                AttrList.parse(macro.group(3)),
                new SourceSpan(line.start(), line.end()));
    }

    /**
     * The marker styles of the lists that are open, innermost first. As in Asciidoctor, nesting
     * goes by the order markers appear in, not by their length: a marker of an open list's style
     * returns to that list, and any other marker in a list item starts a list nested in it.
     */
    private java.util.Deque<String> openLists = new java.util.ArrayDeque<>();

    private Block parseList(BlockMeta meta, Syntax.ListMarker first) {
        return parseListAt(meta, first.kind(), Syntax.markerKey(first.marker()), "");
    }

    private Block.ListBlock parseListAt(BlockMeta meta, ListKind kind, String key, String firstGap) {
        openLists.push(key);
        try {
            return listAt(meta, kind, key, firstGap);
        } finally {
            openLists.pop();
        }
    }

    private Block.ListBlock listAt(BlockMeta meta, ListKind kind, String key, String firstGap) {
        int start = reader.peek().start();
        List<ListItem> items = new ArrayList<>();
        String gap = firstGap;
        while (!reader.atEnd()) {
            Syntax.ListMarker marker = Syntax.listMarker(reader.peek());
            if (marker == null || !Syntax.markerKey(marker.marker()).equals(key)) {
                break;
            }
            items.add(parseListItem(gap, marker));
            int mark = reader.mark();
            String next = reader.consumeBlankLines();
            Syntax.ListMarker following = reader.atEnd() ? null : Syntax.listMarker(reader.peek());
            if (following != null && Syntax.markerKey(following.marker()).equals(key)) {
                gap = next;
            } else {
                reader.reset(mark);
                break;
            }
        }
        return new Block.ListBlock(meta, kind, items, new SourceSpan(start, reader.offset()));
    }

    private ListItem parseListItem(String gapBefore, Syntax.ListMarker marker) {
        int start = reader.peek().start();
        List<String> lines = new ArrayList<>();
        lines.add(reader.next().text());
        while (!reader.atEnd()) {
            Line line = reader.peek();
            if (line.isBlank() || Syntax.isContinuation(line) || endsListText(line)) {
                break;
            }
            lines.add(reader.next().text());
        }
        List<Attachment> attachments = parseAttachments();
        return new ListItem(
                gapBefore,
                marker.indent(),
                marker.marker(),
                marker.spaceAfter(),
                lines,
                attachments,
                new SourceSpan(start, reader.offset()));
    }

    /**
     * Blocks attached to a list item: those introduced by a {@code +} continuation line, and
     * nested lists: a list or description list whose marker style no open list has.
     */
    private List<Attachment> parseAttachments() {
        List<Attachment> attachments = new ArrayList<>();
        while (true) {
            int mark = reader.mark();
            String gap = reader.consumeBlankLines();
            if (reader.atEnd()) {
                reader.reset(mark);
                return attachments;
            }
            Line line = reader.peek();
            if (Syntax.isContinuation(line)) {
                String continuation = reader.next().text();
                String innerGap = reader.consumeBlankLines();
                boolean outer = inListItem;
                inListItem = true;
                try {
                    attachments.add(
                            new Attachment(gap, continuation, parseBlock(consumeMeta(innerGap, null))));
                } finally {
                    inListItem = outer;
                }
                continue;
            }
            Syntax.ListMarker nested = Syntax.listMarker(line);
            if (nested != null && !openLists.contains(Syntax.markerKey(nested.marker()))) {
                attachments.add(
                        Attachment.nested(
                                gap,
                                parseListAt(BlockMeta.NONE, nested.kind(), Syntax.markerKey(nested.marker()), "")));
                continue;
            }
            String term = Syntax.dlistMarker(line);
            if (term != null && !openLists.contains(term)) {
                attachments.add(Attachment.nested(gap, parseDList(BlockMeta.NONE)));
                continue;
            }
            reader.reset(mark);
            return attachments;
        }
    }

    private Block parseDList(BlockMeta meta) {
        String key = Syntax.dlistMarker(reader.peek());
        openLists.push(key);
        try {
            return dlist(meta, key);
        } finally {
            openLists.pop();
        }
    }

    private Block dlist(BlockMeta meta, String key) {
        int start = reader.peek().start();
        List<DListItem> items = new ArrayList<>();
        String gap = "";
        while (!reader.atEnd()) {
            String marker = Syntax.dlistMarker(reader.peek());
            if (marker == null || !marker.equals(key)) {
                break;
            }
            items.add(parseDListItem(gap, marker));
            int mark = reader.mark();
            String next = reader.consumeBlankLines();
            String following = reader.atEnd() ? null : Syntax.dlistMarker(reader.peek());
            if (key.equals(following)) {
                gap = next;
            } else {
                reader.reset(mark);
                break;
            }
        }
        return new Block.DList(meta, items, new SourceSpan(start, reader.offset()));
    }

    private DListItem parseDListItem(String gapBefore, String marker) {
        Line first = reader.peek();
        int start = first.start();
        String indent = first.text().substring(0, first.text().length() - first.text().stripLeading().length());
        List<String> lines = new ArrayList<>();
        lines.add(reader.next().text());
        while (!reader.atEnd()) {
            Line line = reader.peek();
            if (line.isBlank() || Syntax.isContinuation(line) || endsListText(line)) {
                break;
            }
            lines.add(reader.next().text());
        }
        List<Attachment> attachments = parseAttachments();
        return new DListItem(
                gapBefore, indent, marker, lines, attachments, new SourceSpan(start, reader.offset()));
    }
}
