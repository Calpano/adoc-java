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
    record Text(String value, SourceSpan span) implements Inline {

        /**
         * What AsciiDoc replaces in this text, located in {@link #value()}: Asciidoctor's table of
         * replacements, such as {@code (C)}, {@code --} and {@code ->}, and character references,
         * such as {@code &copy;} and {@code &#169;}. They are syntax: the text around them is the
         * author's. One with a backslash in front is text.
         */
        public List<Replacement> replacements() {
            List<Replacement> out = new java.util.ArrayList<>();
            java.util.regex.Matcher m = REPLACEMENT.matcher(value);
            while (m.find()) {
                if (m.start() > 0 && value.charAt(m.start() - 1) == '\\') {
                    continue;
                }
                out.add(new Replacement(m.start(), m.end(), m.group()));
            }
            return out;
        }

        /** Asciidoctor's replacements, in the order of its table, and a character reference. */
        private static final java.util.regex.Pattern REPLACEMENT = java.util.regex.Pattern.compile(
                "\\(C\\)|\\(R\\)|\\(TM\\)"
                        + "|(?<=^|\n| )--(?= |\n|$)"
                        + "|(?<=\\w)--(?=\\w)"
                        + "|\\.\\.\\."
                        + "|`'"
                        + "|(?<=[\\p{IsAlphabetic}\\p{IsDigit}])'(?=\\p{IsAlphabetic})"
                        + "|->|=>|<-|<="
                        + "|&(?:[a-zA-Z][a-zA-Z]+\\d{0,2}|#\\d\\d\\d{0,4}|#x[\\da-fA-F][\\da-fA-F][\\da-fA-F]{0,3});");
    }

    /** One replacement in a {@link Text}: where it is in the value, and what was written. */
    record Replacement(int start, int end, String raw) {}

    /**
     * A formatted span: {@code *strong*}, {@code __emphasis__}, {@code `code`}, {@code H~2~O}, and
     * with an attribute list in front, {@code [.underline]#text#}.
     *
     * @param attrs the attribute list in front of the span, or {@code null} when there is none.
     *     The span's source range starts at its {@code [}.
     */
    record Span(SpanVariant variant, SpanForm form, List<Inline> inlines, SourceSpan span, AttrList attrs)
            implements Inline {

        public Span {
            inlines = List.copyOf(inlines);
        }

        /** A span with no attribute list. */
        public Span(SpanVariant variant, SpanForm form, List<Inline> inlines, SourceSpan span) {
            this(variant, form, inlines, span, null);
        }

        /** This span with other content, and everything else kept. */
        public Span withInlines(List<Inline> replacement) {
            return new Span(variant, form, replacement, span, attrs);
        }

        /** This span with another source range. */
        public Span withSpan(SourceSpan replacement) {
            return new Span(variant, form, inlines, replacement, attrs);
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
    record AttributeRef(String name, String raw, SourceSpan span) implements Inline {

        /** The functions an attribute reference may call: {@code {counter:name}} and its siblings. */
        public static final List<String> FUNCTIONS = List.of("counter", "counter2", "set");

        /**
         * The function this reference calls, {@code counter}, {@code counter2} or {@code set}, or
         * {@code null} for a plain reference. With a function, {@link #name()} is everything
         * between the braces, {@code counter:index:1}.
         */
        public String function() {
            int colon = name.indexOf(':');
            return colon > 0 && FUNCTIONS.contains(name.substring(0, colon)) ? name.substring(0, colon) : null;
        }

        /** The attribute this reference reads or sets: {@code index} in {@code {counter:index:1}}. */
        public String attribute() {
            String function = function();
            if (function == null) {
                return name;
            }
            int colon = name.indexOf(':', function.length() + 1);
            return name.substring(function.length() + 1, colon < 0 ? name.length() : colon);
        }

        /** The value a function is given, {@code 1} in {@code {counter:index:1}}, or {@code null}. */
        public String argument() {
            String function = function();
            int colon = function == null ? -1 : name.indexOf(':', function.length() + 1);
            return colon < 0 ? null : name.substring(colon + 1);
        }
    }

    /** A backslash-escaped markup character: {@code \*} is a literal asterisk. */
    record Escaped(String value, String raw, SourceSpan span) implements Inline {}

    /** A hard line break: a line ending in {@code " +"}. */
    record LineBreak(String raw, SourceSpan span) implements Inline {}
}
