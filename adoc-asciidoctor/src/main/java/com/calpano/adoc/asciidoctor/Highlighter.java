package com.calpano.adoc.asciidoctor;

import java.util.List;

/** Finds the tokens of source code, for {@code :source-highlighter:}. */
public interface Highlighter {

    /**
     * A piece of a line.
     *
     * @param kind what it is, as a class of Pygments and Rouge such as {@code k} for a keyword, or
     *     {@code null} for nothing in particular
     */
    record Token(String kind, String text) {}

    /**
     * The tokens of each line, which together are the source.
     *
     * @param language what the document calls the language, or {@code null}
     */
    List<List<Token>> tokens(String source, String language);

    /** The CSS of a style, for {@code pre.rouge}, or {@code null} when there is no such style. */
    String stylesheet(String style);
}
