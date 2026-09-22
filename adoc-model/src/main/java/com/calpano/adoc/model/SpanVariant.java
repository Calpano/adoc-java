package com.calpano.adoc.model;

/**
 * The kind of a formatted inline span.
 *
 * <p>The ASG keeps this as a {@code variant} field rather than a distinct node name, which is why
 * new span syntax is parser work and not a new node type. The official schema's variant enum is
 * {@code strong}, {@code emphasis}, {@code code} and {@code mark}; monospace is therefore spelled
 * {@code code} there, and subscript and superscript are missing altogether, which
 * {@link #isNormative()} records and {@code spec/asg-ext.schema.json} fills in.
 */
public enum SpanVariant {
    STRONG('*', "strong", true),
    EMPHASIS('_', "emphasis", true),
    MONOSPACE('`', "code", true),
    MARK('#', "mark", true),
    SUBSCRIPT('~', "subscript", false),
    SUPERSCRIPT('^', "superscript", false);

    private final char mark;
    private final String asgName;
    private final boolean normative;

    SpanVariant(char mark, String asgName, boolean normative) {
        this.mark = mark;
        this.asgName = asgName;
        this.normative = normative;
    }

    /** The character that delimits this span in source. */
    public char mark() {
        return mark;
    }

    /** The {@code variant} value this span is written as in the graph. */
    public String asgName() {
        return asgName;
    }

    /**
     * Whether the <em>normative</em> schema admits this variant.
     *
     * <p>Subscript and superscript do not appear in its enum -- {@code strong}, {@code emphasis},
     * {@code code}, {@code mark} -- although Asciidoctor renders both and documents both. We emit
     * them under the names {@code spec/asg-ext.schema.json} adds, rather than emitting a null
     * variant that validates against nothing at all.
     */
    public boolean isNormative() {
        return normative;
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
