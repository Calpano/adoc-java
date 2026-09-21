package com.calpano.adoc.parser;

/**
 * One source line.
 *
 * @param text the line without its terminator
 * @param start offset of the first character
 * @param end offset just past the terminator, or past the last character at end of input
 * @param terminated whether the line ended with a newline
 */
record Line(String text, int start, int end, boolean terminated) {

    boolean isBlank() {
        return text.isBlank();
    }

    /** The line including its terminator, exactly as it appears in the buffer. */
    String raw() {
        return terminated ? text + "\n" : text;
    }
}
