package com.calpano.adoc.model;

/** Whether a list is ordered, unordered, or a callout list. Matches the ASG {@code variant} field. */
public enum ListKind {
    UNORDERED("unordered"),
    ORDERED("ordered"),
    /** {@code <1> text}: what the callouts of the verbatim block above mean. */
    CALLOUT("callout");

    private final String asgName;

    ListKind(String asgName) {
        this.asgName = asgName;
    }

    public String asgName() {
        return asgName;
    }
}
