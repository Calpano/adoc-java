package com.calpano.adoc.asciidoctor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code table.rb}. */
public final class Table extends Block {

    final List<Column> columns = new ArrayList<>();
    final List<List<Cell>> head = new ArrayList<>();
    final List<List<Cell>> body = new ArrayList<>();
    final List<List<Cell>> foot = new ArrayList<>();

    /** Whether the first row is a header: {@code IMPLICIT} until that is settled. */
    enum Header {
        NO,
        IMPLICIT,
        /** It was implicit, and turned out not to be one. */
        REVOKED,
        YES
    }

    Header header = Header.NO;

    Table(Node parent, Attrs given) {
        super(parent, "table", "compound");
        int width = 100;
        String declared = given.str("width");
        if (declared != null) {
            width = Str.toInt(declared);
            if ((width > 100 || width < 1) && !(width == 0 && (declared.equals("0") || declared.equals("0%")))) {
                width = 100;
            }
        }
        attributes.put("tablepcwidth", width);
        Object pageWidth = document.attributes.get("pagewidth");
        if (pageWidth != null) {
            attributes.put("tableabswidth", number(width / 100.0 * Str.toDouble(pageWidth)));
        }
        if (given.get("rotate-option") != null) {
            attributes.put("orientation", "landscape");
        }
    }

    public List<Column> columns() {
        return columns;
    }

    public List<List<Cell>> head() {
        return head;
    }

    public List<List<Cell>> body() {
        return body;
    }

    public List<List<Cell>> foot() {
        return foot;
    }

    /** {@code null} when there is no header row to be in. */
    private Header headerRow() {
        return header != Header.NO && header != Header.REVOKED && body.isEmpty() ? header : null;
    }

    private static Object number(double value) {
        // As Ruby truncates to four digits, which forgives what is lost in binary.
        double floor = Math.floor(value * 10000);
        double truncated = (floor + 1) / 10000 > value ? floor / 10000 : (floor + 1) / 10000;
        return truncated == Math.rint(truncated) ? (Object) (int) truncated : (Object) truncated;
    }

    void createColumns(List<Attrs> specs) {
        List<Column> auto = new ArrayList<>();
        int base = 0;
        for (Attrs spec : specs) {
            int width = (Integer) spec.get("width");
            Column column = new Column(this, columns.size(), spec);
            columns.add(column);
            if (width < 0) {
                auto.add(column);
            } else {
                base += width;
            }
        }
        if (!columns.isEmpty()) {
            attributes.put("colcount", columns.size());
            assignColumnWidths(base > 0 || !auto.isEmpty() ? base : null, auto);
        }
    }

    void assignColumnWidths(Integer widthBase, List<Column> auto) {
        BigDecimal total = BigDecimal.ZERO;
        Object width = 0;
        if (widthBase != null) {
            int base = widthBase;
            if (!auto.isEmpty()) {
                Object autowidth = 0;
                if (base > 100) {
                    document.log.warn("total column width must not exceed 100% when using autowidth columns; got " + base
                            + "%");
                } else {
                    autowidth = number((100.0 - base) / auto.size());
                    base = 100;
                }
                for (Column column : auto) {
                    column.attributes.put("width", autowidth);
                    column.attributes.put("autowidth-option", "");
                }
            }
            for (Column column : columns) {
                width = number(Str.toDouble(column.attributes.get("width")) * 100.0 / base);
                column.assignWidth(width);
                total = total.add(new BigDecimal(width.toString()));
            }
        } else {
            width = number(100.0 / columns.size());
            for (Column column : columns) {
                column.assignWidth(width);
                total = total.add(new BigDecimal(width.toString()));
            }
        }
        if (total.compareTo(BigDecimal.valueOf(100)) != 0) {
            BigDecimal rest = BigDecimal.valueOf(100).subtract(total).add(new BigDecimal(width.toString()));
            double value = rest.setScale(4, RoundingMode.HALF_UP).doubleValue();
            columns.getLast().assignWidth(value == Math.rint(value) ? (Object) (int) value : (Object) value);
        }
    }

    void partitionHeaderFooter(Attrs given) {
        int rows = body.size();
        attributes.put("rowcount", rows);
        if (rows > 0) {
            if (header == Header.YES || header == Header.IMPLICIT) {
                List<Cell> first = body.removeFirst();
                first.replaceAll(cell -> cell.reinitialize(true));
                head.add(first);
                rows--;
            } else if (header == Header.REVOKED) {
                header = Header.NO;
                body.getFirst().replaceAll(cell -> cell.reinitialize(false));
            }
        }
        if (rows > 0 && given.get("footer-option") != null) {
            foot.add(body.removeLast());
        }
    }

    public static final class Column extends Node {

        final String style;

        Column(Table table, int index, Attrs given) {
            super(table, "table_column", null);
            style = given.str("style");
            given.put("colnumber", index + 1);
            given.orSet("width", 1);
            if (given.get("halign") == null) {
                given.put("halign", "left");
            }
            if (given.get("valign") == null) {
                given.put("valign", "top");
            }
            attributes.putAll(given);
        }

        void assignWidth(Object percent) {
            Object tableWidth = parent.attributes.get("tableabswidth");
            if (tableWidth != null) {
                attributes.put("colabswidth", number(((Number) percent).doubleValue() / 100.0
                        * ((Number) tableWidth).doubleValue()));
            }
            attributes.put("colpcwidth", percent);
        }

        @Override
        String xreftext(String xrefstyle) {
            return null;
        }
    }

    public static final class Cell extends Block {

        Integer colspan;
        Integer rowspan;
        private String text;
        private Document inner;
        private boolean anchorDeferred;
        private Object[] again;
        /** Where it starts, which for AsciiDoc is after the blank lines. */
        Reader.Cursor cursor;

        Cell(Column column, String source, Attrs spec, Reader.Cursor cursor) {
            super(column, "table_cell", "compound");
            this.cursor = cursor;
            String cellStyle = null;
            boolean inHeader = false;
            if (column != null) {
                Header row = ((Table) column.parent).headerRow();
                inHeader = row != null;
                if (row == Header.IMPLICIT) {
                    cellStyle = column.style != null ? column.style : spec == null ? null : spec.str("style");
                    if ("asciidoc".equals(cellStyle) || "literal".equals(cellStyle)) {
                        again = new Object[] {column, source, spec == null ? null : new Attrs(spec), cursor};
                    }
                    cellStyle = null;
                } else if (!inHeader) {
                    cellStyle = column.style;
                }
                attributes.putAll(column.attributes);
            }
            text = source;
            boolean asciidoc = false;
            boolean literal = false;
            boolean normal = false;
            if (spec != null) {
                if (!spec.isEmpty()) {
                    colspan = (Integer) spec.remove("colspan");
                    rowspan = (Integer) spec.remove("rowspan");
                    if (!inHeader && spec.get("style") != null) {
                        cellStyle = spec.str("style");
                    }
                    attributes.putAll(spec);
                }
                if ("asciidoc".equals(cellStyle)) {
                    asciidoc = true;
                    text = Str.rstrip(text);
                    if (text.startsWith("\n")) {
                        while (text.startsWith("\n")) {
                            text = text.substring(1);
                            this.cursor = this.cursor.advance(1);
                        }
                    } else {
                        text = Str.lstrip(text);
                    }
                } else if ("literal".equals(cellStyle)) {
                    literal = true;
                    text = Str.rstrip(text);
                    while (text.startsWith("\n")) {
                        text = text.substring(1);
                    }
                    if (document.next) {
                        List<String> lines = Str.lines(text);
                        Parser.adjustIndentation(lines, -1, Str.toInt(document.attributes.get("tabsize")));
                        text = String.join("\n", lines);
                    }
                } else {
                    normal = true;
                    text = text == null ? "" : Str.strip(text);
                }
            } else if ("asciidoc".equals(cellStyle)) {
                asciidoc = true;
            }
            if (asciidoc) {
                nested(this.cursor);
                subs = null;
            } else if (literal) {
                contentModel = "verbatim";
                subs = new ArrayList<>(BASIC_SUBS);
            } else {
                if (normal) {
                    if (inHeader) {
                        anchorDeferred = true;
                    } else {
                        catalogAnchor();
                    }
                }
                contentModel = "simple";
                subs = new ArrayList<>(NORMAL_SUBS);
            }
            style = cellStyle;
        }

        private void nested(Reader.Cursor cursor) {
            boolean hadTitle = document.attributes.has("doctitle");
            Object title = document.attributes.remove("doctitle");
            List<String> lines = Str.lines(text);
            if (!lines.isEmpty() && lines.getFirst().contains("::")) {
                // Only this line has not been through the preprocessor.
                String first = lines.getFirst();
                List<String> processed = new PreprocessorReader(document, List.of(first), cursor).readLines();
                if (processed.size() != 1 || !first.equals(processed.getFirst())) {
                    lines.removeFirst();
                    lines.addAll(0, processed);
                }
            }
            inner = new Document(lines, document, cursor);
            if (hadTitle && title != null) {
                document.attributes.put("doctitle", title);
            }
        }

        Cell reinitialize(boolean isHeader) {
            if (isHeader) {
                again = null;
            } else if (again != null) {
                return new Cell((Column) again[0], (String) again[1], (Attrs) again[2], (Reader.Cursor) again[3]);
            } else {
                style = attributes.str("style");
            }
            if (anchorDeferred) {
                anchorDeferred = false;
                catalogAnchor();
            }
            return this;
        }

        private void catalogAnchor() {
            Matcher m = Rx.leadingAnchor(text, document);
            if (m != null) {
                Parser.catalogInlineAnchor(m.group(1), m.group(2), this, cursor);
            }
        }

        /** How many columns it covers. */
        public int colspan() {
            return colspan == null ? 1 : colspan;
        }

        /** How many rows it covers. */
        public int rowspan() {
            return rowspan == null ? 1 : rowspan;
        }

        /** The document in an AsciiDoc cell, or {@code null}. */
        public Document inner() {
            return inner;
        }

        /** The converted text. */
        public String text() {
            return applySubs(text, subs);
        }

        /** The converted paragraphs, or for an AsciiDoc cell the converted document. */
        public List<String> paragraphs() {
            String subbed = text();
            List<String> parts = new ArrayList<>();
            if (text.contains("\n\n")) {
                for (String part : Rx.BLANK_LINE.split(subbed)) {
                    parts.add(quote(part));
                }
            } else if (!subbed.isEmpty()) {
                parts.add(quote(subbed));
            }
            return parts;
        }

        private String quote(String part) {
            return style == null || style.equals("header") ? part : new Inline(parent, "quoted", part, style).convert();
        }

        String nestedContent() {
            return inner.convert();
        }
    }

    /** What {@link Parser} knows while it reads a table. */
    static final class Context {

        private static final Map<String, String> DELIMITERS =
                Map.of("psv", "|", "csv", ",", "dsv", ":", "tsv", "\t", "!sv", "!");

        final Table table;
        final String format;
        final String delimiter;
        private final Pattern delimiterRx;
        private final Reader reader;
        private int colcount;
        String buffer = "";
        private final List<Attrs> cellspecs = new ArrayList<>();
        private boolean cellOpen;
        private final List<Integer> activeRowspans = new ArrayList<>(List.of(0));
        private int columnVisits;
        /** The columns that cells of the rows above reach into, for this row and those below. */
        private final List<BitSet> taken = new ArrayList<>(List.of(new BitSet()));
        private int nextColumn;
        private List<Cell> row = new ArrayList<>();
        private int linenum = -1;
        private final Reader.Cursor start;

        Context(Reader reader, Table table, Attrs attributes) {
            this.reader = reader;
            this.table = table;
            start = reader.mark();
            String xsv = attributes.str("format");
            String psv = table.document.isNested() ? "!sv" : "psv";
            if (xsv == null || !List.of("psv", "csv", "dsv", "tsv").contains(xsv)) {
                if (attributes.has("format")) {
                    reader.log.error(reader.cursorAtPrevLine(), "illegal table format: " + (xsv == null ? "" : xsv));
                }
                format = "psv";
                xsv = psv;
            } else if (xsv.equals("tsv")) {
                format = "csv";
            } else {
                format = xsv;
                xsv = xsv.equals("psv") ? psv : xsv;
            }
            String separator = attributes.str("separator");
            delimiter = Str.empty(separator)
                    ? DELIMITERS.get(xsv)
                    : separator.equals("\\t") ? "\t" : separator;
            delimiterRx = Pattern.compile(Pattern.quote(delimiter));
            colcount = table.columns.isEmpty() ? -1 : table.columns.size();
        }

        Matcher matchDelimiter(String line) {
            return Rx.match(delimiterRx, line);
        }

        void skipPastDelimiter(String pre) {
            buffer = buffer + pre + delimiter;
        }

        void skipPastEscapedDelimiter(String pre) {
            buffer = buffer + Str.chop(pre) + delimiter;
        }

        boolean bufferHasUnclosedQuotes(String append) {
            String record = Str.strip(append == null ? buffer : buffer + append);
            if (record.equals("\"")) {
                return true;
            }
            if (!record.startsWith("\"")) {
                return false;
            }
            boolean trailing = record.endsWith("\"");
            if (trailing && record.endsWith("\"\"") || record.startsWith("\"\"")) {
                String rest = record.replace("\"\"", "");
                return rest.startsWith("\"") && !rest.endsWith("\"");
            }
            return !trailing;
        }

        void pushCellspec(Attrs spec) {
            cellspecs.add(spec == null ? new Attrs() : spec);
        }

        void keepCellOpen() {
            cellOpen = true;
        }

        boolean cellOpen() {
            return cellOpen;
        }

        void closeOpenCell(Attrs next) {
            pushCellspec(next);
            if (cellOpen) {
                closeCell(true);
            }
            linenum++;
        }

        void closeCell(boolean eol) {
            String text;
            Attrs spec;
            int repeat = 1;
            if (format.equals("psv")) {
                text = buffer;
                buffer = "";
                spec = cellspecs.isEmpty() ? null : cellspecs.removeFirst();
                if (spec == null) {
                    reader.log.error(start, "table missing leading separator; recovering automatically");
                    spec = new Attrs();
                } else if (spec.get("repeatcol") != null) {
                    repeat = (Integer) spec.remove("repeatcol");
                }
            } else {
                text = Str.strip(buffer);
                buffer = "";
                spec = null;
                if (format.equals("csv") && text.contains("\"")) {
                    if (text.startsWith("\"") && text.endsWith("\"")) {
                        if (text.length() < 2) {
                            reader.log.error(
                                    reader.cursorAtPrevLine(), "unclosed quote in CSV data; setting cell to empty");
                        }
                        text = text.length() < 2
                                ? ""
                                : Str.squeeze(Str.strip(text.substring(1, text.length() - 1)), '"');
                    } else {
                        text = Str.squeeze(text, '"');
                    }
                }
            }
            for (int i = 1; i <= repeat; i++) {
                Column column;
                nextColumn = taken.getFirst().nextClearBit(nextColumn);
                if (colcount == -1) {
                    column = new Column(table, table.columns.size() + i - 1, new Attrs());
                    table.columns.add(column);
                    if (spec != null && spec.get("colspan") != null) {
                        int extra = (Integer) spec.get("colspan") - 1;
                        int offset = table.columns.size();
                        for (int j = 0; j < extra; j++) {
                            table.columns.add(new Column(table, offset + j, new Attrs()));
                        }
                    }
                } else {
                    int at = table.document.next ? nextColumn : row.size();
                    column = at < table.columns.size() ? table.columns.get(at) : null;
                }
                if (column == null) {
                    // Beyond the last column: the cell is dropped with its row.
                    column = table.columns.getLast();
                }
                Cell cell = new Cell(column, text, spec, reader.cursorBeforeMark());
                reader.mark();
                int width = cell.colspan == null ? 1 : cell.colspan;
                if (cell.rowspan != null && cell.rowspan != 1) {
                    for (int r = 1; r < cell.rowspan; r++) {
                        while (activeRowspans.size() <= r) {
                            activeRowspans.add(0);
                        }
                        activeRowspans.set(r, activeRowspans.get(r) + width);
                        while (taken.size() <= r) {
                            taken.add(new BitSet());
                        }
                        taken.get(r).set(nextColumn, nextColumn + width);
                    }
                }
                columnVisits += width;
                nextColumn += width;
                row.add(cell);
                int status = colcount == -1
                        ? 0
                        : Integer.compare(columnVisits + activeRowspans.getFirst(), colcount);
                if (status > -1 && (colcount != -1 || linenum > 0 || eol && i == repeat)) {
                    if (status > 0) {
                        reader.log.error(cell.cursor, "dropping cell because it exceeds specified number of columns");
                    }
                    closeRow(status > 0);
                }
            }
            cellOpen = false;
        }

        void closeTable() {
            if (columnVisits != 0) {
                reader.log.error(
                        reader.cursorBeforeMark(), "dropping cells from incomplete row detected end of table");
            }
        }

        private void closeRow(boolean drop) {
            if (!drop) {
                table.body.add(row);
            }
            if (colcount == -1) {
                colcount = columnVisits;
            }
            columnVisits = 0;
            row = new ArrayList<>();
            nextColumn = 0;
            taken.removeFirst();
            if (taken.isEmpty()) {
                taken.add(new BitSet());
            }
            activeRowspans.removeFirst();
            if (activeRowspans.isEmpty()) {
                activeRowspans.add(0);
            }
        }
    }

    Map<String, List<List<Cell>>> sectionsOfRows() {
        Map<String, List<List<Cell>>> sections = new LinkedHashMap<>();
        sections.put("head", head);
        sections.put("body", body);
        sections.put("foot", foot);
        return sections;
    }
}
