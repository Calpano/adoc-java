package com.calpano.adoc.highlight;

import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.portabletext.highlight.jvm.TextMate;

/** Highlights the source code of a document with {@link TextMate}, also where the document asks for Rouge. */
public final class TextMateExtension implements Extensions.Provider {

    private final TextMate highlighter = new TextMate();

    @Override
    public String name() {
        return "textmate";
    }

    @Override
    public void register(Extensions extensions) {
        extensions.highlighter("rouge", highlighter);
        extensions.highlighter("textmate", highlighter);
    }
}
