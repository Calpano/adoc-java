package com.calpano.adoc.portabletext;

import com.calpano.adoc.portabletext.InlineWriting.Care;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Writes a table. */
final class TableWriting {

    private final Writing writing;
    private final ObjectNode table;
    private final String separator;
    /** The color that cells are in now. */
    private String color;
    private static final java.util.Map<String, String> MARKS =
            java.util.Map.of("strong", "strong", "emphasis", "em", "monospaced", "code");
    private static final java.util.Map<String, String> LETTERS =
            java.util.Map.of("strong", "s", "emphasis", "e", "monospaced", "m", "header", "h");

    TableWriting(Writing writing, ObjectNode table) {
        this.writing = writing;
        this.table = table;
        separator = writing.isInTable() ? "!" : "|";
    }

    List<Supplier<List<String>>> ways() {
        List<ObjectNode> rows = table.objects("rows");
        int header = table.integer("headerRows", 0);
        int footer = table.integer("footerRows", 0);
        int columns = rows.isEmpty() ? 0 : rows.getFirst().objects("cells").stream()
                .mapToInt(cell -> Math.max(1, cell.integer("colSpan", 1))).sum();
        if (rows.isEmpty() && header == 0 && footer == 0) {
            return List.of(() -> writing.titled(table, separator + "===\n" + separator + "===", ""));
        }
        if (columns == 0 || header < 0 || header > 1 || footer < 0 || footer > 1) {
            return List.of();
        }
        String options = (header == 1 ? "%header" : "") + (footer == 1 ? "%footer" : "");
        List<Supplier<List<String>>> all = new ArrayList<>();
        for (Care care : List.of(Care.PLAIN, Care.EVERYTHING)) {
            for (boolean adoc : new boolean[] {false, true}) {
                all.add(() -> {
                    String body = body(rows, header, care, adoc);
                    List<String> texts = new ArrayList<>(with(options, columns, body));
                    if (header == 0) {
                        texts.addAll(with("%noheader" + options, columns, body));
                    }
                    return texts;
                });
            }
        }
        return all;
    }

    private List<String> with(String options, int columns, String body) {
        String given = columns(columns);
        String cols = "cols=\"" + (given != null ? given : columns == 1 ? "1" : columns + "*") + "\"";
        return writing.titled(table, separator + "===\n" + body + "\n" + separator + "===", options + "," + cols);
    }

    /** What the columns are like, or {@code null} when they are as they are by default. */
    private String columns(int columns) {
        List<?> align = values("alignment", columns);
        List<?> vertical = values("verticalAlignment", columns);
        List<?> widths = values("widths", columns);
        if (align == null && vertical == null && widths == null) {
            return null;
        }
        List<String> all = new ArrayList<>();
        for (int i = 0; i < columns; i++) {
            String spec = (align == null || widths != null && "left".equals(align.get(i)) ? "" : sign(align.get(i)))
                    + (vertical == null || "top".equals(vertical.get(i)) ? "" : "." + sign(vertical.get(i)));
            Object width = widths == null ? "" : widths.get(i);
            all.add(spec + (width instanceof Number number && number.doubleValue() < 0 ? "~" : width));
        }
        boolean none = all.stream().allMatch(String::isEmpty);
        return none ? null : columns == 1 ? all.getFirst() + "," : String.join(",", all);
    }

    private List<?> values(String name, int columns) {
        return table.get(name) instanceof List<?> list && list.size() == columns ? list : null;
    }

    private static String sign(Object alignment) {
        return switch (String.valueOf(alignment)) {
            case "center", "middle" -> "^";
            case "right", "bottom" -> ">";
            default -> "<";
        };
    }

    /** @param adoc whether to have AsciiDoc in all cells, rather than where it is needed */
    private String body(List<ObjectNode> rows, int header, Care care, boolean adoc) {
        List<String> lines = new ArrayList<>();
        color = null;
        for (int i = 0; i < rows.size(); i++) {
            List<String> cells = new ArrayList<>();
            boolean head = i < header;
            for (ObjectNode cell : rows.get(i).objects("cells")) {
                cells.add(cell(cell, head, care, adoc));
            }
            boolean oneLine = cells.stream().noneMatch(cell -> cell.contains("\n"))
                    && cells.stream().mapToInt(String::length).sum() < 100;
            lines.add(String.join(oneLine ? " " : "\n", cells));
            if (head) {
                lines.add("");
            }
        }
        return String.join("\n", lines);
    }

    private static Block without(Block block, String mark) {
        List<Node> children = new ArrayList<>();
        for (Node child : block.children()) {
            if (child instanceof Span span) {
                children.add(span.withMarks(span.marksOrNone().stream().filter(it -> !it.equals(mark)).toList()));
            } else {
                ObjectNode object = (ObjectNode) child;
                List<String> marks = object.marks().stream().filter(it -> !it.equals(mark)).toList();
                children.add(object.with("marks", marks.isEmpty() ? null : marks));
            }
        }
        return block.withChildren(children);
    }

    private String cell(ObjectNode cell, boolean head, Care care, boolean adoc) {
        List<Node> value = cell.nodes("value");
        int columns = cell.integer("colSpan", 1);
        int rows = cell.integer("rowSpan", 1);
        String span = columns > 1 || rows > 1
                ? (columns > 1 ? columns : "") + (rows > 1 ? "." + rows : "") + "+" : "";
        String given = String.valueOf(cell.string("style"));
        String mark = MARKS.get(given);
        if (mark != null && !head) {
            List<Node> stripped = new ArrayList<>();
            for (Node node : value) {
                stripped.add(node instanceof Block block ? without(block, mark) : node);
            }
            value = stripped;
        }
        boolean plain = !value.isEmpty() && value.stream().allMatch(it -> it instanceof Block block && !block.isListItem()
                && block.styleOrNormal().equals("normal") && block.more().isEmpty());
        String text;
        String style = "";
        String align = (cell.string("align") == null ? "" : sign(cell.string("align")))
                + (cell.string("verticalAlign") == null ? "" : "." + sign(cell.string("verticalAlign")));
        if (given.equals("literal") && value.size() == 1 && value.getFirst() instanceof ObjectNode code
                && code.string("code") != null) {
            return span + align + "l" + separator + code.string("code").replace(separator, "\\" + separator);
        }
        boolean empty = plain && value.size() == 1
                && com.calpano.portabletext.PortableText.toPlainText((Block) value.getFirst()).isEmpty()
                && ((Block) value.getFirst()).children().size() <= 1
                && ((Block) value.getFirst()).children().stream().allMatch(Span.class::isInstance);
        if (empty && !given.equals("asciidoc")) {
            style = LETTERS.getOrDefault(given, "");
            text = "";
        } else if (head || plain && !given.equals("asciidoc") && (!adoc || LETTERS.containsKey(given))) {
            style = head ? "" : LETTERS.getOrDefault(given, "");
            boolean marked = !style.isEmpty() && !style.equals("h");
            List<String> paragraphs = new ArrayList<>();
            for (Node node : value) {
                if (node instanceof Block block) {
                    paragraphs.add(marked ? writing.marked(block, mark, style, separator, care) : writing.plain(block, care));
                }
            }
            text = String.join("\n\n", paragraphs);
        } else {
            style = "a";
            text = writing.inTable(value);
        }
        String background = cell.string("background");
        if (!java.util.Objects.equals(background, color)) {
            text = (background == null ? "{set:cellbgcolor!}\n" : "{set:cellbgcolor:" + background + "}") + text;
            color = background;
        }
        return span + align + style + separator + (style.equals("a") ? "\n" : "") + text.replace(separator, "\\" + separator);
    }
}
