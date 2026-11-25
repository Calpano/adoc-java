package com.calpano.adoc.model;

import java.util.function.UnaryOperator;

/**
 * One author of a document, in the parts the ASG's {@code author} node names.
 *
 * @param address an email address or a URL, whichever stood between the angle brackets
 */
public record Author(
        String fullname,
        String initials,
        String firstname,
        String middlename,
        String lastname,
        String address) {

    /** The same author with {@code change} applied to every part that is there. */
    public Author map(UnaryOperator<String> change) {
        return new Author(
                apply(change, fullname),
                apply(change, initials),
                apply(change, firstname),
                apply(change, middlename),
                apply(change, lastname),
                apply(change, address));
    }

    private static String apply(UnaryOperator<String> change, String part) {
        return part == null ? null : change.apply(part);
    }
}
