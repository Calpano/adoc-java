package com.calpano.adoc.model;

import java.util.List;

/**
 * A half-open range of character offsets into a source buffer.
 *
 * <p>Offsets, not line/column: offsets are what the splicing generator needs. The 1-based,
 * end-inclusive line/column pairs the ASG requires are derived at the edge by {@link LineIndex}.
 *
 * <p>Usually the buffer is the document's own. Content pulled in by an {@code include::} is
 * measured against the file it came from, and says so through {@link #included()}; the schema
 * reports that as {@code location[].file}. A span with no {@code included} belongs to the
 * document being processed.
 */
public record SourceSpan(int start, int end, Included included) {

    public SourceSpan {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("invalid span [" + start + ", " + end + ")");
        }
    }

    /** A span in the document's own buffer, which is nearly all of them. */
    public SourceSpan(int start, int end) {
        this(start, end, null);
    }

    /**
     * Where an included span's offsets are measured.
     *
     * @param file the include stack, outermost first, as {@code location[].file} reports it
     * @param lines the line index of that file's text, so the offsets can be converted
     */
    public record Included(List<String> file, LineIndex lines) {

        public Included {
            file = List.copyOf(file);
        }
    }

    public int length() {
        return end - start;
    }

    public boolean isEmpty() {
        return end == start;
    }

    /** The smallest span covering both. */
    public SourceSpan union(SourceSpan other) {
        return new SourceSpan(
                Math.min(start, other.start), Math.max(end, other.end), included);
    }

    public String of(String source) {
        return source.substring(start, end);
    }

    /** The same range, measured against an included file rather than the document. */
    public SourceSpan in(Included origin) {
        return new SourceSpan(start, end, origin);
    }
}
