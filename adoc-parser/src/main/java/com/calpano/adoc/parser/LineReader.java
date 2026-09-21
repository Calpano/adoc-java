package com.calpano.adoc.parser;

import java.util.ArrayList;
import java.util.List;

/** A cursor over the lines of an LF-normalised buffer, with mark and reset. */
final class LineReader {

    private final List<Line> lines;
    private int index;

    LineReader(String normalised) {
        this.lines = split(normalised);
    }

    private static List<Line> split(String text) {
        List<Line> lines = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int newline = text.indexOf('\n', start);
            if (newline < 0) {
                lines.add(new Line(text.substring(start), start, text.length(), false));
                break;
            }
            lines.add(new Line(text.substring(start, newline), start, newline + 1, true));
            start = newline + 1;
        }
        return lines;
    }

    boolean atEnd() {
        return index >= lines.size();
    }

    /** The current line, or {@code null} at end of input. */
    Line peek() {
        return atEnd() ? null : lines.get(index);
    }

    Line peek(int ahead) {
        int at = index + ahead;
        return at >= lines.size() ? null : lines.get(at);
    }

    Line next() {
        return lines.get(index++);
    }

    int mark() {
        return index;
    }

    void reset(int mark) {
        index = mark;
    }

    /** The offset the cursor sits at, i.e. the start of the next line, or end of input. */
    int offset() {
        return atEnd()
                ? (lines.isEmpty() ? 0 : lines.get(lines.size() - 1).end())
                : lines.get(index).start();
    }

    /** Consumes blank lines and returns their exact text. */
    String consumeBlankLines() {
        StringBuilder gap = new StringBuilder();
        while (!atEnd() && peek().isBlank()) {
            gap.append(next().raw());
        }
        return gap.toString();
    }
}
