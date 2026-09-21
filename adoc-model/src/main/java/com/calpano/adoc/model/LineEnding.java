package com.calpano.adoc.model;

/**
 * The line ending a document uses.
 *
 * <p>Decision: round-trip is byte-exact <em>modulo line endings</em>. Source is normalised to LF
 * before parsing, so every span indexes a single, uniform buffer; the document's dominant ending
 * is recorded here and re-applied when generating.
 */
public enum LineEnding {
    LF("\n"),
    CRLF("\r\n");

    private final String text;

    LineEnding(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }

    /** The ending that occurs most often in {@code raw}; LF on a tie or when there are none. */
    public static LineEnding detect(String raw) {
        int crlf = 0;
        int lf = 0;
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) == '\n') {
                if (i > 0 && raw.charAt(i - 1) == '\r') {
                    crlf++;
                } else {
                    lf++;
                }
            }
        }
        return crlf > lf ? CRLF : LF;
    }

    /** Converts every CRLF and lone CR to LF. */
    public static String normalise(String raw) {
        if (raw.indexOf('\r') < 0) {
            return raw;
        }
        return raw.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** Applies this ending to LF-normalised text. */
    public String apply(String normalised) {
        return this == LF ? normalised : normalised.replace("\n", "\r\n");
    }
}
