package com.calpano.adoc.parser;

import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.model.TableStructure.CellStyle;
import com.calpano.adoc.model.TableStructure.HAlign;
import com.calpano.adoc.model.TableStructure.RowVariant;
import com.calpano.adoc.model.TableStructure.TableCell;
import com.calpano.adoc.model.TableStructure.TableColumn;
import com.calpano.adoc.model.TableStructure.TableFormat;
import com.calpano.adoc.model.TableStructure.TableRow;
import com.calpano.adoc.model.TableStructure.VAlign;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a table's raw lines as columns, rows and cells.
 *
 * <p>The rules are in {@code spec/table.adoc}, which is written from what Asciidoctor 2.0.26 does,
 * because the draft ASG schema defines no table at all. The four that shape this code:
 *
 * <ul>
 *   <li>a row is not a line. Cells are taken in source order and wrapped into rows of the column
 *       count, so one line can produce several rows and one cell can span several lines;
 *   <li>the column count comes from {@code cols}, or else from the first line that carries cells;
 *   <li>the first row is a header when the options say so, or when a blank line follows it;
 *   <li>structure is resolved before inline markup, so a separator inside backticks still ends a
 *       cell, and {@code \} is the only way to write a literal one.
 * </ul>
 *
 * <p>A cell's specifier -- {@code 2+}, {@code .3+}, {@code h}, {@code a} -- is written <em>before</em>
 * the separator that opens the cell, so it arrives as the tail of the previous cell's text. It
 * counts as a specifier only when it stands alone after whitespace, which is what keeps the {@code
 * d} at the end of a sentence from turning the next cell into a styled one.
 *
 * <p>Nothing here may lose input: the block keeps its raw lines and the generator emits those, so a
 * misreading shows up as a wrong graph, never as a damaged document.
 */
final class TableParser {

    /** A specifier, whole: {@code 2.3+^.^a}. Every part is optional, but it may not be empty. */
    private static final Pattern SPEC =
            Pattern.compile("^(?:(\\d+)?(?:\\.(\\d+))?\\+)?([<^>])?(?:\\.([<^>]))?([a-z])?$");

    /** One entry of a {@code cols} attribute: {@code 3*}, {@code 2}, {@code ^.>2m}. */
    private static final Pattern COL_SPEC =
            Pattern.compile("^(?:(\\d+)\\*)?([<^>])?(?:\\.([<^>]))?(\\d+%?|~)?([a-z])?$");

    private final Block.Delimited block;
    private final AttrList attrs;
    private final TableFormat format;
    private final String separator;

    private TableParser(Block.Delimited block) {
        this.block = block;
        AttrList declared = block.meta().attrs();
        this.attrs = declared == null ? AttrList.parse("") : declared;
        this.format = format(block, attrs);
        String override = attrs.named().get("separator");
        this.separator = override != null && !override.isEmpty()
                ? override
                : defaultSeparator(block, format);
    }

    /** The table this block's raw lines describe. */
    static TableStructure parse(Block.Delimited block) {
        return new TableParser(block).build();
    }

    private TableStructure build() {
        Scan scan = scan();
        List<TableColumn> columns = declaredColumns();
        if (columns.isEmpty()) {
            columns = impliedColumns(scan.firstRowWidth);
        }
        return new TableStructure(format, separator, columns, group(scan, columns));
    }

    /** Every cell, in source order, plus the two facts that only the scan can know. */
    private record Scan(List<Cell> cells, int firstRowWidth, int blankAfter) {}

    /**
     * Reads every cell, and works out how wide the first row is.
     *
     * <p>A row is not a line, and the first row is not the first line: a line that <em>opens</em>
     * with the separator starts a new row, and a line that does not is a continuation of the cell
     * still open. So {@code | line one} followed by {@code line two | b} is one row of two cells,
     * while {@code | a | b} followed by {@code | c | d} is two rows of two -- and both tables have
     * two columns.
     */
    private Scan scan() {
        List<Cell> cells = new ArrayList<>();
        int firstRowWidth = 0;
        int blankAfter = -1;
        int offset = block.contentSpan().start();
        Cell open = null;

        for (String line : block.rawLines()) {
            if (line.isBlank()) {
                if (blankAfter < 0 && !cells.isEmpty()) {
                    blankAfter = width(cells);
                }
                if (firstRowWidth == 0 && !cells.isEmpty()) {
                    firstRowWidth = width(cells);
                }
                if (open != null) {
                    open.append("");
                }
                offset += line.length() + 1;
                continue;
            }
            if (format != TableFormat.PSV) {
                // One line, one row: these formats have no leading separator and no specifiers,
                // so a line cannot continue the cell above it.
                int before = cells.size();
                for (Field field : fields(line)) {
                    Cell cell = new Cell(Spec.plain(), offset + field.start());
                    List<Integer> at = new ArrayList<>();
                    for (int k : field.at()) {
                        at.add(offset + k);
                    }
                    cell.append(field.text(), at);
                    cell.endsAt(offset + field.end());
                    cells.add(cell);
                }
                if (firstRowWidth == 0 && cells.size() > before) {
                    firstRowWidth = cells.size() - before;
                }
                offset += line.length() + 1;
                continue;
            }
            if (firstRowWidth == 0 && !cells.isEmpty() && line.stripLeading().startsWith(separator)) {
                firstRowWidth = width(cells); // this line opens the second row, so the first is done
            }
            open = cut(line, offset, cells, open);
            offset += line.length() + 1;
        }
        return new Scan(cells, firstRowWidth == 0 ? width(cells) : firstRowWidth, blankAfter);
    }

    /**
     * Cuts one line at unescaped separators, opening a cell at each and giving what precedes it to
     * the cell that is still open.
     *
     * @return the cell left open at the end of the line, which a later line may continue
     */
    private Cell cut(String line, int lineStart, List<Cell> cells, Cell open) {
        StringBuilder pending = new StringBuilder();
        // Where each character of pending is in the source: an escape drops a character.
        List<Integer> pendingAt = new ArrayList<>();
        int i = 0;
        boolean cutAnything = false;
        while (i < line.length()) {
            if (line.charAt(i) == '\\' && line.startsWith(separator, i + 1)) {
                pending.append(separator); // escaped: the backslash goes, the separator stays
                for (int k = 0; k < separator.length(); k++) {
                    pendingAt.add(lineStart + i + 1 + k);
                }
                i += 1 + separator.length();
                continue;
            }
            if (!line.startsWith(separator, i)) {
                pending.append(line.charAt(i));
                pendingAt.add(lineStart + i);
                i++;
                continue;
            }
            // A separator. What precedes it is the previous cell's text, minus a trailing
            // specifier, which belongs to the cell this separator opens.
            String text = pending.toString();
            int specAt = specStart(text);
            Spec spec = Spec.of(text.substring(specAt));
            if (open != null) {
                open.append(text.substring(0, specAt), pendingAt.subList(0, specAt));
                // The cell ends where its text does: at this separator, minus any specifier that
                // belongs to the next cell. Without this a cell closed by a separator kept the
                // zero-length span it was created with.
                open.endsAt(lineStart + i - (text.length() - specAt));
            }
            open = new Cell(spec, lineStart + i + separator.length());
            cells.add(open);
            cutAnything = true;
            pending.setLength(0);
            pendingAt.clear();
            i += separator.length();
        }
        if (open != null) {
            // The tail of the line, and for a continuation line the whole of it.
            if (cutAnything) {
                open.append(pending.toString(), pendingAt);
            } else {
                List<Integer> lineAt = new ArrayList<>();
                for (int k = 0; k < line.length(); k++) {
                    lineAt.add(lineStart + k);
                }
                open.append(line, lineAt);
            }
            open.endsAt(lineStart + line.length());
        }
        return open;
    }

    /**
     * One line of a csv, dsv or tsv table, cut into fields.
     *
     * <p>Only csv has quoting: a field wrapped in double quotes may contain the separator, and a
     * doubled quote inside one is a literal quote.
     */
    /**
     * One field of a line: its text, where on the line it starts and ends, and where on the line
     * each character of its text is, since quoting drops characters.
     */
    private record Field(String text, int start, int end, int[] at) {}

    private List<Field> fields(String line) {
        List<Field> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        List<Integer> at = new ArrayList<>();
        int start = 0;
        boolean quoted = false;
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (format == TableFormat.CSV && c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    at.add(i + 1);
                    i += 2;
                    continue;
                }
                quoted = !quoted;
                i++;
                continue;
            }
            if (!quoted && line.startsWith(separator, i)) {
                out.add(new Field(current.toString(), start, i, at.stream().mapToInt(Integer::intValue).toArray()));
                current.setLength(0);
                at.clear();
                i += separator.length();
                start = i;
                continue;
            }
            current.append(c);
            at.add(i);
            i++;
        }
        out.add(new Field(current.toString(), start, line.length(), at.stream().mapToInt(Integer::intValue).toArray()));
        return out;
    }

    /**
     * Where a trailing cell specifier begins, or the length of the text when there is none.
     *
     * <p>A specifier stands alone: it is the last whitespace-separated token, and it has to match
     * the specifier grammar completely. {@code a b 2+} ends in a specifier; {@code the word end}
     * does not, even though {@code d} would be a style letter on its own.
     */
    private static int specStart(String text) {
        int from = text.length();
        while (from > 0 && !Character.isWhitespace(text.charAt(from - 1))) {
            from--;
        }
        String candidate = text.substring(from);
        return candidate.isEmpty() || !Spec.isSpec(candidate) ? text.length() : from;
    }

    /** The columns {@code cols} declares, or nothing when it declares none. */
    private List<TableColumn> declaredColumns() {
        String cols = attrs.named().get("cols");
        if (cols == null || cols.isBlank()) {
            return List.of();
        }
        List<TableColumn> declared = new ArrayList<>();
        List<Double> widths = new ArrayList<>();
        if (cols.strip().matches("\\d+")) {
            // `cols="3"` is three default columns, not one column of width 3. Only `cols="1,2"`
            // and friends are widths, because there a width is the only thing a number can be.
            return impliedColumns(Integer.parseInt(cols.strip()));
        }
        // Commas separate the entries; without a comma, semicolons do, as in Asciidoctor.
        for (String entry : cols.split(cols.contains(",") ? "," : ";", -1)) {
            Matcher m = COL_SPEC.matcher(entry.strip());
            if (!m.matches() || entry.isBlank()) {
                continue;
            }
            int repeat = m.group(1) == null ? 1 : Integer.parseInt(m.group(1));
            // A width may carry a percent sign, which changes nothing, or be ~, an automatic one.
            String spelled = m.group(4) == null || m.group(4).equals("~") ? null : m.group(4).replace("%", "");
            double width = spelled == null ? 1 : Double.parseDouble(spelled);
            for (int i = 0; i < repeat; i++) {
                widths.add(width);
                declared.add(new TableColumn(
                        width,
                        0,
                        halign(m.group(2), HAlign.LEFT),
                        valign(m.group(3), VAlign.TOP),
                        m.group(5) == null ? null : CellStyle.of(m.group(5).charAt(0))));
            }
        }
        return withPercentages(declared, widths);
    }

    /** Columns for a table that declared none: equal widths, one per cell of the first line. */
    private List<TableColumn> impliedColumns(int count) {
        List<TableColumn> implied = new ArrayList<>();
        List<Double> widths = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            implied.add(new TableColumn(1, 0, HAlign.LEFT, VAlign.TOP, null));
            widths.add(1d);
        }
        return withPercentages(implied, widths);
    }

    /**
     * Fills in each column's share of the table width, as Asciidoctor computes it: rounded to four
     * decimal places, with the last column taking whatever is left so that they total 100.
     * {@code cols="1,2"} gives 33.3333 and 66.6667, and {@code cols="3*"} gives 33.3333, 33.3333
     * and 33.3334.
     */
    private static List<TableColumn> withPercentages(List<TableColumn> columns, List<Double> widths) {
        double total = widths.stream().mapToDouble(Double::doubleValue).sum();
        List<TableColumn> out = new ArrayList<>(columns.size());
        double assigned = 0;
        for (int i = 0; i < columns.size(); i++) {
            double percent;
            if (i == columns.size() - 1) {
                percent = round(100 - assigned);
            } else {
                percent = round(total == 0 ? 0 : widths.get(i) * 100 / total);
                assigned += percent;
            }
            TableColumn c = columns.get(i);
            out.add(new TableColumn(c.width(), percent, c.halign(), c.valign(), c.style()));
        }
        return out;
    }

    private static double round(double value) {
        return Math.round(value * 10_000d) / 10_000d;
    }

    /** Wraps the cells into rows of the column count, and says which rows are head and foot. */
    private List<TableRow> group(Scan scan, List<TableColumn> columns) {
        int width = Math.max(1, columns.size());
        boolean header = attrs.options().contains("header")
                || "header".equals(attrs.named().get("options"))
                || (scan.blankAfter == width && !attrs.options().contains("noheader"));
        boolean footer = attrs.options().contains("footer")
                || "footer".equals(attrs.named().get("options"));

        List<List<Cell>> grouped = new ArrayList<>();
        List<Cell> current = new ArrayList<>();
        int taken = 0;
        // A cell spanning rows occupies its column in the rows below, so those rows are written
        // with fewer cells. Carry that debt forward.
        int carried = 0;
        for (Cell cell : scan.cells) {
            current.add(cell);
            taken += cell.spec.colspan();
            if (taken + carried >= width) {
                grouped.add(current);
                carried = 0;
                for (Cell written : current) {
                    if (written.spec.rowspan() > 1) {
                        carried += written.spec.colspan() * (written.spec.rowspan() - 1);
                    }
                }
                current = new ArrayList<>();
                taken = 0;
            }
        }
        if (!current.isEmpty()) {
            grouped.add(current); // a short final row: kept, where Asciidoctor drops it
        }

        List<TableRow> rows = new ArrayList<>(grouped.size());
        for (int i = 0; i < grouped.size(); i++) {
            RowVariant variant = RowVariant.BODY;
            if (i == 0 && header) {
                variant = RowVariant.HEAD;
            } else if (footer && i == grouped.size() - 1 && grouped.size() > 1) {
                variant = RowVariant.FOOT;
            }
            List<Cell> row = grouped.get(i);
            List<TableCell> built = new ArrayList<>(row.size());
            int column = 0;
            for (Cell cell : row) {
                built.add(cell.build(columns, column));
                column += cell.spec.colspan();
            }
            rows.add(new TableRow(
                    variant,
                    built,
                    new SourceSpan(row.get(0).start, Math.max(row.get(0).start, last(row).end))));
        }
        return rows;
    }

    private static Cell last(List<Cell> cells) {
        return cells.get(cells.size() - 1);
    }

    /** How many columns the cells so far occupy, spans counted. */
    private static int width(List<Cell> cells) {
        int width = 0;
        for (Cell cell : cells) {
            width += cell.spec.colspan();
        }
        return width;
    }

    /**
     * The format: what {@code format=} says, or else what the delimiter line implies. {@code ,===}
     * is csv and {@code :===} is dsv; {@code |===} and the nested {@code !===} are both psv, and
     * differ only in which character separates their cells.
     */
    private static TableFormat format(Block.Delimited block, AttrList attrs) {
        TableFormat named = TableFormat.named(attrs.named().get("format"));
        if (named != null) {
            return named;
        }
        return switch (block.openDelimiter().strip().charAt(0)) {
            case ',' -> TableFormat.CSV;
            case ':' -> TableFormat.DSV;
            default -> TableFormat.PSV;
        };
    }

    /** The separator this table actually uses, before {@code separator=} gets a say. */
    private static String defaultSeparator(Block.Delimited block, TableFormat format) {
        char delimiter = block.openDelimiter().strip().charAt(0);
        // A nested table is written with ! instead of |, so that it can sit inside an a| cell.
        return format == TableFormat.PSV && delimiter == '!' ? "!" : format.separator();
    }

    private static HAlign halign(String token, HAlign fallback) {
        if (token == null) {
            return fallback;
        }
        return switch (token) {
            case "^" -> HAlign.CENTER;
            case ">" -> HAlign.RIGHT;
            default -> HAlign.LEFT;
        };
    }

    private static VAlign valign(String token, VAlign fallback) {
        if (token == null) {
            return fallback;
        }
        return switch (token) {
            case "^" -> VAlign.MIDDLE;
            case ">" -> VAlign.BOTTOM;
            default -> VAlign.TOP;
        };
    }

    /** What the characters before a separator said about the cell it opens. */
    private record Spec(int colspan, int rowspan, HAlign halign, VAlign valign, CellStyle style) {

        private static final Spec PLAIN = new Spec(1, 1, null, null, null);

        static Spec plain() {
            return PLAIN;
        }

        static boolean isSpec(String candidate) {
            Matcher m = SPEC.matcher(candidate);
            if (!m.matches()) {
                return false;
            }
            boolean anything = m.group(1) != null || m.group(2) != null || m.group(3) != null
                    || m.group(4) != null || m.group(5) != null || candidate.endsWith("+");
            // A lone letter is a specifier only if it names a style; otherwise it is a word.
            return anything && (m.group(5) == null || CellStyle.of(m.group(5).charAt(0)) != null);
        }

        static Spec of(String text) {
            if (text.isEmpty()) {
                return PLAIN;
            }
            Matcher m = SPEC.matcher(text);
            if (!m.matches()) {
                return PLAIN;
            }
            return new Spec(
                    m.group(1) == null ? 1 : Integer.parseInt(m.group(1)),
                    m.group(2) == null ? 1 : Integer.parseInt(m.group(2)),
                    TableParser.halign(m.group(3), null),
                    TableParser.valign(m.group(4), null),
                    m.group(5) == null ? null : CellStyle.of(m.group(5).charAt(0)));
        }
    }

    /** A cell being built: its specifier, and text that later lines may still add to. */
    private static final class Cell {
        private final Spec spec;
        private final int start;
        private final StringBuilder text = new StringBuilder();
        /** Where each character of {@code text} is in the source, or -1 where that is not known. */
        private final List<Integer> at = new ArrayList<>();
        /** Whether {@code at} was kept for all of the text; a csv field's quoting is not. */
        private boolean located = true;
        private int end;

        Cell(Spec spec, int start) {
            this.spec = spec;
            this.start = start;
            this.end = start;
        }

        void append(String more) {
            // A blank line adds no text whose place could be lost; anything else does.
            located &= more.isEmpty();
            append(more, List.of());
        }

        void append(String more, List<Integer> offsets) {
            if (!text.isEmpty() || !more.isEmpty()) {
                if (!text.isEmpty()) {
                    text.append('\n');
                    // The line break before the line this text is on.
                    at.add(!offsets.isEmpty() ? offsets.get(0) - 1 : at.isEmpty() ? -1 : at.get(at.size() - 1) + 1);
                }
                text.append(more);
                if (offsets.size() == more.length()) {
                    at.addAll(offsets);
                } else {
                    located = false;
                    for (int k = 0; k < more.length(); k++) {
                        at.add(-1);
                    }
                }
            }
        }

        /**
         * Maps a span in the cell's content, which starts {@code skip} characters into its text,
         * to where that text is in the source; {@code null} when it is not known.
         */
        private SourceSpan locate(SourceSpan span, int skip) {
            if (span == null || span.included() != null) {
                return span;
            }
            int from = skip + span.start();
            int to = skip + span.end();
            if (from < 0 || to < from || at.isEmpty()) {
                return null;
            }
            int start = position(from);
            int end = to > from ? position(to - 1) + 1 : start;
            if (start < 0 || end < start) {
                return null;
            }
            // What was parsed may end in a line break added after the text; the cell ends first.
            int limit = Math.max(this.end, at.get(at.size() - 1) + 1);
            return new SourceSpan(Math.min(start, limit), Math.min(end, limit));
        }

        /** Where the character at {@code p} of the text is in the source; past the text, after its end. */
        private int position(int p) {
            if (p < at.size()) {
                return at.get(p);
            }
            return at.get(at.size() - 1) + 1 + (p - at.size());
        }

        void endsAt(int offset) {
            end = Math.max(end, offset);
        }

        TableCell build(List<TableColumn> columns, int column) {
            TableColumn owner = column < columns.size() ? columns.get(column) : null;
            CellStyle style = spec.style() != null ? spec.style() : owner == null ? null : owner.style();
            String raw = text.toString();
            // Leading whitespace is content in a literal cell and noise everywhere else.
            String content = style == CellStyle.LITERAL ? raw.stripTrailing() : raw.strip();
            int skip = style == CellStyle.LITERAL ? 0 : raw.length() - raw.stripLeading().length();
            // An empty cell has nothing to point at. A trailing one -- the cell after the last
            // separator on a line -- would otherwise start at the newline, which belongs to the
            // next line, and its end-inclusive boundary would land on the line before its start.
            // Put it on its own separator instead, where a reader would say it is.
            int from = start;
            int to = Math.max(start, end);
            if (from == to && from > 0) {
                from = to = from - 1;
            }
            SourceSpan span = new SourceSpan(from, to);
            return new TableCell(
                    spec.colspan(),
                    spec.rowspan(),
                    spec.halign() != null ? spec.halign() : owner == null ? HAlign.LEFT : owner.halign(),
                    spec.valign() != null ? spec.valign() : owner == null ? VAlign.TOP : owner.valign(),
                    style,
                    content,
                    style == CellStyle.ASCIIDOC ? List.<Inline>of() : inlines(content, skip),
                    style == CellStyle.ASCIIDOC ? nested(content, skip) : List.<Block>of(),
                    span);
        }

        /**
         * The content parsed as inline text. Its spans say where in the source each node is, past
         * leading blanks and dropped escapes; where that is not known, the content's start is
         * taken for the text's, as before.
         */
        private List<Inline> inlines(String content, int skip) {
            if (!located) {
                return InlineParser.parse(content, start + skip);
            }
            return Spans.mapInlines(InlineParser.parse(content, 0), s -> locate(s, skip));
        }

        /**
         * An {@code a|} cell holds a whole document, which may contain another table. Its spans
         * are mapped to the source as well, so they are not relative to the cell.
         */
        private List<Block> nested(String content, int skip) {
            if (content.isEmpty()) {
                return List.of();
            }
            List<Block> blocks = BlockParser.parseBody(content + "\n", "<memory>").blocks();
            return located ? blocks.stream().map(b -> Spans.map(b, s -> locate(s, skip))).toList() : blocks;
        }
    }
}
