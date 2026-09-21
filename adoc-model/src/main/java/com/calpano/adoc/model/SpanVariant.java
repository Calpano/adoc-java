package com.calpano.adoc.model;

/**
 * The kind of a formatted inline span.
 *
 * <p>The ASG keeps this as a {@code variant} field rather than a distinct node name, which is why
 * new span syntax is parser work and not a new node type.
 */
public enum SpanVariant {
    STRONG('*', "strong"),
    EMPHASIS('_', "emphasis"),
    MONOSPACE('`', "monospace"),
    MARK('#', "mark"),
    SUBSCRIPT('~', "subscript"),
    SUPERSCRIPT('^', "superscript");

    private final char mark;
    private final String asgName;

    SpanVariant(char mark, String asgName) {
        this.mark = mark;
        this.asgName = asgName;
    }

    /** The character that delimits this span in source. */
    public char mark() {
        return mark;
    }

    public String asgName() {
        return asgName;
    }

    /** The variant a given delimiter opens, or {@code null} if the character delimits nothing. */
    public static SpanVariant ofMark(char mark) {
        for (SpanVariant variant : values()) {
            if (variant.mark == mark) {
                return variant;
            }
        }
        return null;
    }

    /**
     * Whether this span has a constrained form. Subscript and superscript are unconstrained only:
     * a single {@code ~} or {@code ^} pair matches anywhere, as in {@code H~2~O}.
     */
    public boolean hasConstrainedForm() {
        return this != SUBSCRIPT && this != SUPERSCRIPT;
    }
}
