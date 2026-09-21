package com.calpano.adoc.model;

/** The kinds of delimited block, and the character each delimiter line repeats. */
public enum DelimiterKind {
    LISTING('-', 4, true, "listing"),
    LITERAL('.', 4, true, "literal"),
    PASSTHROUGH('+', 4, true, "pass"),
    COMMENT('/', 4, true, "comment"),
    EXAMPLE('=', 4, false, "example"),
    SIDEBAR('*', 4, false, "sidebar"),
    QUOTE('_', 4, false, "quote"),
    /** {@code --}, exactly two dashes; distinguished from LISTING by length. */
    OPEN('-', 2, false, "open"),
    /**
     * {@code |===}. Not a repeated-character delimiter, so it is recognised separately, and the
     * draft ASG schema defines no table shape — the projection refuses it by design.
     */
    TABLE('|', 4, true, "table");

    private final char marker;
    private final int minLength;
    private final boolean verbatim;
    private final String asgName;

    DelimiterKind(char marker, int minLength, boolean verbatim, String asgName) {
        this.marker = marker;
        this.minLength = minLength;
        this.verbatim = verbatim;
        this.asgName = asgName;
    }

    public char marker() {
        return marker;
    }

    public int minLength() {
        return minLength;
    }

    /** True when the content is kept as raw lines rather than parsed into child blocks. */
    public boolean isVerbatim() {
        return verbatim;
    }

    public String asgName() {
        return asgName;
    }

    /**
     * The kind for a delimiter line consisting solely of {@code count} repetitions of
     * {@code marker}, or {@code null} if that is not a delimiter.
     */
    public static DelimiterKind of(char marker, int count) {
        if (marker == '-') {
            return count == 2 ? OPEN : count >= 4 ? LISTING : null;
        }
        for (DelimiterKind kind : values()) {
            if (kind != OPEN && kind.marker == marker && count >= kind.minLength) {
                return kind;
            }
        }
        return null;
    }
}
