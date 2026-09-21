package com.calpano.adoc.model;

/**
 * The kind of a formatted inline span.
 *
 * <p>The ASG keeps this as a {@code variant} field rather than a distinct node name, which is why
 * new span syntax is parser work and not a new node type. The official schema's variant enum is
 * {@code strong}, {@code emphasis}, {@code code} and {@code mark}; monospace is therefore spelled
 * {@code code} there, and subscript and superscript have no graph shape at all, which is what a
 * {@code null} {@link #asgName()} records.
 */
public enum SpanVariant {
    STRONG('*', "strong"),
    EMPHASIS('_', "emphasis"),
    MONOSPACE('`', "code"),
    MARK('#', "mark"),
    SUBSCRIPT('~', null),
    SUPERSCRIPT('^', null);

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

    /** The schema's {@code variant} value, or {@code null} when the ASG has no shape for it. */
    public String asgName() {
        return asgName;
    }

    /** Whether the official graph can represent this span at all. */
    public boolean hasAsgShape() {
        return asgName != null;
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
