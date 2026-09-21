package com.calpano.adoc.model;

/** The three spellings of an inline macro, of which only links use all three. */
public enum MacroForm {
    /** {@code name:target[attrs]} — the explicit macro form. */
    MACRO,
    /** {@code https://example.org[label]} — a bare URL carrying an attribute list. */
    URL,
    /** {@code https://example.org} — a bare URL, autolinked. */
    AUTOLINK
}
