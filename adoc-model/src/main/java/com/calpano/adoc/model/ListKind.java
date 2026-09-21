package com.calpano.adoc.model;

/** Whether a list is ordered or unordered. Matches the ASG {@code variant} field. */
public enum ListKind {
    UNORDERED("unordered"),
    ORDERED("ordered");

    private final String asgName;

    ListKind(String asgName) {
        this.asgName = asgName;
    }

    public String asgName() {
        return asgName;
    }
}
