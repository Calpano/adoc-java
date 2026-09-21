package com.calpano.adoc.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts character offsets into the 1-based line/column pairs the ASG reports.
 *
 * <p>The model stores offsets because that is what splicing needs; the ASG wants line and column,
 * with an <em>inclusive</em> end column. Converting here, at the edge, keeps that off-by-one in
 * exactly one place.
 */
public final class LineIndex {

    private final String text;
    private final int[] lineStarts;

    private LineIndex(String text, int[] lineStarts) {
        this.text = text;
        this.lineStarts = lineStarts;
    }

    public static LineIndex of(String text) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        int[] array = new int[starts.size()];
        for (int i = 0; i < array.length; i++) {
            array[i] = starts.get(i);
        }
        return new LineIndex(text, array);
    }

    /** A 1-based line and column. */
    public record Position(int line, int col) {}

    public Position positionOf(int offset) {
        int bounded = Math.max(0, Math.min(offset, Math.max(0, text.length() - 1)));
        int low = 0;
        int high = lineStarts.length - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (lineStarts[mid] <= bounded) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return new Position(low + 1, bounded - lineStarts[low] + 1);
    }

    /** The start position of a span. */
    public Position start(SourceSpan span) {
        return positionOf(span.start());
    }

    /**
     * The end position of a span, as the ASG wants it: the last character the node actually
     * occupies, with trailing newlines excluded, and the column inclusive.
     */
    public Position end(SourceSpan span) {
        int last = span.end() - 1;
        while (last > span.start() && last < text.length() && text.charAt(last) == '\n') {
            last--;
        }
        return positionOf(last);
    }
}
