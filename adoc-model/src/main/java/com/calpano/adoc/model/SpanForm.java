package com.calpano.adoc.model;

/**
 * How a span was delimited: {@code *bold*} against {@code **bold**}.
 *
 * <p>A deviation the ASG happens to keep, as the {@code form} field, so it needs no separate
 * syntax record.
 */
public enum SpanForm {
    /** A single delimiter, valid only at a word boundary: {@code *bold*}. */
    CONSTRAINED("constrained"),
    /** A doubled delimiter, valid anywhere, including inside a word: {@code **bold**}. */
    UNCONSTRAINED("unconstrained");

    private final String asgName;

    SpanForm(String asgName) {
        this.asgName = asgName;
    }

    public String asgName() {
        return asgName;
    }
}
