package com.calpano.adoc.model;

/**
 * A half-open range of character offsets into the normalised source buffer.
 *
 * <p>Offsets, not line/column: offsets are what the splicing generator needs. The 1-based,
 * end-inclusive line/column pairs the ASG requires are derived at the edge by
 * {@code LineIndex}.
 */
public record SourceSpan(int start, int end) {

    public SourceSpan {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("invalid span [" + start + ", " + end + ")");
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
        return new SourceSpan(Math.min(start, other.start), Math.max(end, other.end));
    }

    public String of(String source) {
        return source.substring(start, end);
    }
}
