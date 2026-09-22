package com.calpano.adoc.model;

import java.util.List;

/**
 * What a table's raw lines mean: columns, rows, and the cells in them.
 *
 * <p>A table stays a verbatim delimited block in the model -- its {@link Block.Delimited#rawLines()}
 * are still what the generator re-emits, so the round-trip guarantee is untouched. This is the
 * <em>reading</em> of those lines, attached by the parser, for the two consumers that need to know
 * what a table means rather than how it was typed: the ASG projection and the HTML converter.
 *
 * <p>The shape follows {@code spec/table.adoc}, which is written from Asciidoctor's behaviour
 * because the draft ASG schema defines no table at all.
 *
 * @param format how cells are separated: the delimiter's default, or whatever {@code format=}
 *     overrode it with
 * @param separator the separator actually used, which {@code separator=} may have replaced
 * @param columns one per column; the count governs how cells wrap into rows, and is decided before
 *     any row is read
 * @param rows every row, each knowing whether it is head, body or foot
 */
public record TableStructure(
        TableFormat format, String separator, List<TableColumn> columns, List<TableRow> rows) {

    public TableStructure {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /** How the cells of a row are separated. */
    public enum TableFormat {
        /** Prefix-separated values: the {@code |===} default. */
        PSV("|"),
        /** Comma-separated values: the {@code ,===} default. */
        CSV(","),
        /** Delimiter-separated values: the {@code :===} default. */
        DSV(":"),
        /** Tab-separated values; it has no delimiter form of its own. */
        TSV("\t");

        private final String separator;

        TableFormat(String separator) {
            this.separator = separator;
        }

        /** The separator this format uses when {@code separator=} does not override it. */
        public String separator() {
            return separator;
        }

        /** The format named by a {@code format=} attribute, or {@code null} if it names none. */
        public static TableFormat named(String name) {
            if (name == null) {
                return null;
            }
            for (TableFormat format : values()) {
                if (format.name().equalsIgnoreCase(name)) {
                    return format;
                }
            }
            return null;
        }
    }

    /** Horizontal alignment, from {@code <}, {@code ^} and {@code >}. */
    public enum HAlign {
        LEFT,
        CENTER,
        RIGHT;

        public String asgName() {
            return name().toLowerCase();
        }
    }

    /** Vertical alignment, from {@code .<}, {@code .^} and {@code .>}. */
    public enum VAlign {
        TOP,
        MIDDLE,
        BOTTOM;

        public String asgName() {
            return name().toLowerCase();
        }
    }

    /**
     * A cell style, from the letter before the separator or from the column's own specifier.
     *
     * <p>There is deliberately no {@code VERSE}: {@code v} is widely documented as a cell style and
     * Asciidoctor 2.0.26 does not treat it as one, which {@code spec/table.adoc} records.
     */
    public enum CellStyle {
        ASCIIDOC('a'),
        EMPHASIS('e'),
        HEADER('h'),
        LITERAL('l'),
        MONOSPACED('m'),
        NONE('d'),
        STRONG('s');

        private final char letter;

        CellStyle(char letter) {
            this.letter = letter;
        }

        public char letter() {
            return letter;
        }

        public String asgName() {
            return name().toLowerCase();
        }

        /** The style a letter names, or {@code null} when the letter names none. */
        public static CellStyle of(char letter) {
            for (CellStyle style : values()) {
                if (style.letter == letter) {
                    return style;
                }
            }
            return null;
        }
    }

    /** Which part of the table a row belongs to. */
    public enum RowVariant {
        HEAD,
        BODY,
        FOOT;

        public String asgName() {
            return name().toLowerCase();
        }
    }

    /**
     * One column.
     *
     * @param width the proportional width as declared, 1 when {@code cols} gave none
     * @param percent that width as a percentage of the table, computed the way Asciidoctor computes
     *     it: to six decimal places, with the remainder given to the last column
     * @param style the default style for cells in this column, or {@code null}
     */
    public record TableColumn(
            double width, double percent, HAlign halign, VAlign valign, CellStyle style) {}

    /** One row. {@code cells} holds only the cells written in it; see {@link TableCell#rowspan()}. */
    public record TableRow(RowVariant variant, List<TableCell> cells, SourceSpan span) {
        public TableRow {
            cells = List.copyOf(cells);
        }
    }

    /**
     * One cell.
     *
     * @param colspan how many columns it occupies, 1 unless {@code N+} said otherwise
     * @param rowspan how many rows it occupies, 1 unless {@code .N+} said otherwise
     * @param style its style, or {@code null} when neither the cell nor its column gave one
     * @param text the content as written, with the surrounding whitespace already stripped -- except
     *     in a literal cell, where leading whitespace is significant
     * @param inlines the parsed content of every cell but an {@code a|} one
     * @param blocks the parsed content of an {@code a|} cell, which holds a nested document and may
     *     itself contain a table; empty otherwise
     */
    public record TableCell(
            int colspan,
            int rowspan,
            HAlign halign,
            VAlign valign,
            CellStyle style,
            String text,
            List<Inline> inlines,
            List<Block> blocks,
            SourceSpan span) {

        public TableCell {
            inlines = List.copyOf(inlines);
            blocks = List.copyOf(blocks);
        }

        /** True when this cell holds a nested document rather than inline text. */
        public boolean isAsciiDoc() {
            return style == CellStyle.ASCIIDOC;
        }
    }
}
