package com.calpano.adoc.model;

/**
 * A metadata line above a block: an attribute list, a block title, or an anchor.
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
    record TitleLine(String raw, String title, SourceSpan span) implements MetaLine {}

    /** {@code [[id]]} or {@code [[id,reftext]]} */
    record AnchorLine(String raw, String id, String reftext, SourceSpan span) implements MetaLine {}
}
