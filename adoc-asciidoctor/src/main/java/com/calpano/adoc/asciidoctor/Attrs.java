package com.calpano.adoc.asciidoctor;

import java.util.LinkedHashMap;
import java.util.Map;

/** Attributes by name; positional ones are named by their number. Values may be {@code null}. */
public final class Attrs extends LinkedHashMap<String, Object> {

    public Attrs() {}

    public Attrs(Map<String, ?> other) {
        super(other);
    }

    /** The value as text, or {@code null} when there is none. */
    public String str(String name) {
        Object value = get(name);
        return value == null ? null : value.toString();
    }

    public String str(String name, String fallback) {
        Object value = get(name);
        return value == null ? fallback : value.toString();
    }

    public boolean has(String name) {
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
