package com.calpano.adoc.model;

import java.util.List;

/**
 * Inline content: the nodes the inline parser produces from a block's principal text.
 *
 * <p>Like the block hierarchy this is a superset of the ASG. It keeps the constructs the official
 * graph refuses — attribute references, passthroughs, generic macros, escapes — because those are
 * exactly the ones the processing phase resolves and the generator must be able to write back.
 *
 * <p>Nodes that source cannot be reconstructed from carry their {@code raw} spelling, so a
 * consumer holding only the tree can still emit what was written.
 */
public sealed interface Inline extends Node {

    /** A run of plain text. Multi-line text is one node whose value contains the newlines. */
    record Text(String value, SourceSpan span) implements Inline {}

    /** A formatted span: {@code *strong*}, {@code __emphasis__}, {@code `code`}, {@code H~2~O}. */
    record Span(SpanVariant variant, SpanForm form, List<Inline> inlines, SourceSpan span)
            implements Inline {

        public Span {
            inlines = List.copyOf(inlines);
        }

        /**
         * The delimiter as written: one mark character, or two for the unconstrained form.
         *
         * <p>Subscript and superscript are the exception. They have no constrained form at all, so
         * {@code ~2~} is unconstrained and still written with a single mark; doubling it would
         * produce source that means something else.
         */
        public String marker() {
            boolean doubled = form == SpanForm.UNCONSTRAINED && variant.hasConstrainedForm();
            return String.valueOf(variant.mark()).repeat(doubled ? 2 : 1);
        }
    }

    /**
     * A cross reference: {@code <<id>>}, {@code <<id,text>>}, {@code xref:id[text]}.
     *
     * <p>{@code inlines} is the link text, empty when the source gave none — the processing phase
     * derives it from the target's own title.
     */
    record Ref(String target, RefForm form, List<Inline> inlines, SourceSpan span)
            implements Inline {

        public Ref {
            inlines = List.copyOf(inlines);
        }
    }

    /**
     * An inline macro: {@code link:}, {@code image:}, {@code kbd:}, {@code footnote:}, a bare URL,
     * and anything else spelled {@code name:target[attrs]}.
     *
     * <p>Cross references are not macros here even when written {@code xref:id[]}; they parse to
     * {@link Ref}, because the ASG has a node for them and none for macros in general.
     */
    record Macro(
            String name,
            String target,
            AttrList attrs,
            MacroForm form,
            String raw,
            SourceSpan span)
            implements Inline {

        /** The macro's visible label: the first positional attribute, or {@code null}. */
        public String label() {
            return attrs == null || attrs.positional().isEmpty() ? null : attrs.positional().get(0);
        }
    }

    /** An inline passthrough. {@code value} is the protected text, without its delimiters. */
    record Passthrough(String value, PassthroughForm form, SourceSpan span) implements Inline {}

    /**
     * An unresolved attribute reference, {@code {name}}, kept raw. The ASG wants the substituted
     * value, which only the processing phase can supply.
     */
    record AttributeRef(String name, String raw, SourceSpan span) implements Inline {}

    /** A backslash-escaped markup character: {@code \*} is a literal asterisk. */
    record Escaped(String value, String raw, SourceSpan span) implements Inline {}

    /** A hard line break: a line ending in {@code " +"}. */
    record LineBreak(String raw, SourceSpan span) implements Inline {}
}
