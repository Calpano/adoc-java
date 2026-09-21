package com.calpano.adoc.model;

/** Thematic or page break. Matches the ASG {@code variant} field of a {@code break} node. */
public enum BreakKind {
    THEMATIC("thematic"),
    PAGE("page");

    private final String asgName;

    BreakKind(String asgName) {
        this.asgName = asgName;
    }

    public String asgName() {
        return asgName;
    }
}
