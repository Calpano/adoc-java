package com.calpano.adoc.asciidoctor;

/** Writes nodes in some format. */
interface Converter {

    /** A whole document, with what is around its content. */
    String document(Document node);

    /** The content of a document. */
    String embedded(Document node);

    /** A block, or {@code null} where the format has nothing for it. */
    String block(Block node);

    String inline(Inline node);
}
