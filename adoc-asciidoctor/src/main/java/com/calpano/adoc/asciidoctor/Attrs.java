package com.calpano.adoc.asciidoctor;

import java.util.LinkedHashMap;
import java.util.Map;

/** Attributes by name; positional ones are named by their number. Values may be {@code null}. */
final class Attrs extends LinkedHashMap<String, Object> {

    Attrs() {}

    Attrs(Map<String, Object> other) {
        super(other);
    }

    /** The value as text, or {@code null} when there is none. */
    String str(String name) {
        Object value = get(name);
        return value == null ? null : value.toString();
    }

    String str(String name, String fallback) {
        Object value = get(name);
        return value == null ? fallback : value.toString();
    }

    boolean has(String name) {
        return containsKey(name);
    }

    /** Ruby's {@code ||=}. */
    Object orSet(String name, Object value) {
        Object present = get(name);
        if (present == null || Boolean.FALSE.equals(present)) {
            put(name, value);
            return value;
        }
        return present;
    }
}
