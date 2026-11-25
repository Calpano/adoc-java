package com.calpano.adoc.portabletext;

import com.calpano.adoc.portabletext.InlineWriting.Care;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Writes a table. */
final class TableWriting {

    private final Writing writing;
    private final ObjectNode table;
    private final String separator;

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
        String cols = "cols=\"" + (table.get("alignment") instanceof List<?> alignment && alignment.size() == columns
                ? alignment.stream().map(it -> "center".equals(it) ? "^" : "right".equals(it) ? ">" : "<")
                        .collect(Collectors.joining(","))
                : columns == 1 ? "1" : columns + "*") + "\"";
        return writing.titled(table, separator + "===\n" + body + "\n" + separator + "===", options + "," + cols);
    }

    /** @param adoc whether to have AsciiDoc in all cells, rather than where it is needed */
    private String body(List<ObjectNode> rows, int header, Care care, boolean adoc) {
        List<String> lines = new ArrayList<>();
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

    private String cell(ObjectNode cell, boolean head, Care care, boolean adoc) {
        List<Node> value = cell.nodes("value");
        int columns = cell.integer("colSpan", 1);
        int rows = cell.integer("rowSpan", 1);
        String span = columns > 1 || rows > 1
                ? (columns > 1 ? columns : "") + (rows > 1 ? "." + rows : "") + "+" : "";
        boolean plain = !value.isEmpty() && value.stream().allMatch(it -> it instanceof Block block && !block.isListItem()
                && block.styleOrNormal().equals("normal") && block.more().isEmpty());
        String text;
        String style = "";
        boolean empty = plain && value.size() == 1
                && com.calpano.portabletext.PortableText.toPlainText((Block) value.getFirst()).isEmpty()
                && ((Block) value.getFirst()).children().size() <= 1;
        if (empty && !adoc) {
            text = "";
        } else if (head || plain && !adoc) {
            text = value.stream().filter(Block.class::isInstance).map(it -> writing.plain((Block) it, care))
                    .collect(Collectors.joining("\n\n"));
        } else {
            style = "a";
            text = writing.inTable(value);
        }
        return span + style + separator + (style.isEmpty() ? "" : "\n") + text.replace(separator, "\\" + separator);
    }
}
