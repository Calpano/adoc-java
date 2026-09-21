package com.calpano.adoc.model;

/**
 * Inline content.
 *
 * <p>Only {@link Text} exists so far. The block parser keeps a block's principal content as raw
 * lines; the inline parser (milestone M4) will populate the rest of this hierarchy.
 */
public sealed interface Inline extends Node {

    /** A run of plain text. Multi-line text is one node whose value contains the newlines. */
    record Text(String value, SourceSpan span) implements Inline {}
}
