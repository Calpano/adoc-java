package com.calpano.adoc.model;

import java.util.List;

/**
 * A metadata line above a block: an attribute list, a block title, an anchor, or a blank line
 * between them and the block.
 *
 * <p>{@code raw} is the whole line without its terminator, so the generator can re-emit the exact
 * spelling ({@code [#id]} versus {@code [id="id"]}, spacing, quoting).
 */
public sealed interface MetaLine {

    String raw();

    SourceSpan span();

    /** {@code [style#id.role%opt,name=value]} */
    record AttrLine(String raw, AttrList attrs, SourceSpan span) implements MetaLine {}

    /** {@code .Block title} */
    record TitleLine(String raw, String title, List<Inline> inlines, SourceSpan span)
            implements MetaLine {

        public TitleLine {
            inlines = List.copyOf(inlines);
        }

        public TitleLine(String raw, String title, SourceSpan span) {
            this(raw, title, List.of(), span);
        }

        /** The absolute offset {@code title} starts at: just past the leading {@code .}. */
        public int titleStart() {
            return span == null ? -1 : span.start() + 1;
        }

        public TitleLine withInlines(List<Inline> parsed) {
            return new TitleLine(raw, title, parsed, span);
        }
    }

    /** {@code [[id]]} or {@code [[id,reftext]]} */
    record AnchorLine(String raw, String id, String reftext, SourceSpan span) implements MetaLine {}

    /**
     * A blank line after a metadata line. AsciiDoc reads over blank lines from metadata to the
     * block it belongs to: {@code [NOTE]}, a blank line, and a paragraph make an admonition.
     * {@code raw} is the line as written, blanks and all.
     */
    record BlankLine(String raw, SourceSpan span) implements MetaLine {}
}
