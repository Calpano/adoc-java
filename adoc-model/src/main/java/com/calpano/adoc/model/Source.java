package com.calpano.adoc.model;

/**
 * The normalised source a document was parsed from.
 *
 * <p>{@link #text()} is LF-normalised; every {@link SourceSpan} in the model indexes it.
 * A document built programmatically has no source.
 */
public record Source(String text, LineEnding lineEnding, String origin) {

    public static Source of(String raw, String origin) {
        return new Source(LineEnding.normalise(raw), LineEnding.detect(raw), origin);
    }

    public static Source of(String raw) {
        return of(raw, "<memory>");
    }

    public boolean endsWithNewline() {
        return text.endsWith("\n");
    }
}
