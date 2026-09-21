package com.calpano.adoc.model;

/**
 * How an inline passthrough was written. The forms differ in which later substitutions they
 * suppress, which is why the spelling has to survive parsing.
 */
public enum PassthroughForm {
    /** {@code +text+} */
    SINGLE,
    /** {@code ++text++} */
    DOUBLE,
    /** {@code +++text+++} */
    TRIPLE,
    /** {@code pass:[text]} */
    MACRO
}
