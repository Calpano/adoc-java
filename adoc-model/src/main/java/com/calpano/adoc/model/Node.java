package com.calpano.adoc.model;

import java.util.Optional;

/** A node of the document model. */
public sealed interface Node permits Block, Inline {

    /** Where this node came from, or {@code null} if it was built programmatically. */
    SourceSpan span();

    default Optional<SourceSpan> sourceSpan() {
        return Optional.ofNullable(span());
    }

    /** True when this node originates from parsed source and may be spliced verbatim. */
    default boolean isFromSource() {
        return span() != null;
    }
}
