package com.calpano.adoc.asciidoctor;

import com.calpano.adoc.js.Host;
import com.calpano.adoc.js.jre.NativeMap;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Attributes by name, as in the engine, in one map of JavaScript's, which is in order too. A {@code LinkedHashMap}
 * has two of them and an object per entry, and every node has attributes. There is no map while there are none.
 */
public final class Attrs extends AbstractMap<String, Object> {

    private NativeMap map;

    public Attrs() {}

    public Attrs(Map<String, ?> other) {
        if (other instanceof Attrs attrs) {
            map = attrs.map == null ? null : new NativeMap(attrs.map);
        } else {
            putAll(other);
        }
    }

    @Override
    public Object get(Object name) {
        Object value = map == null ? null : map.get(name);
        // What is not there is undefined, which equals null for Java.
        return value == null ? null : value;
    }

    @Override
    public Object put(String name, Object value) {
        if (map == null) {
            map = new NativeMap();
        }
        Object old = get(name);
        map.set(name, value);
        return old;
    }

    @Override
    public boolean containsKey(Object name) {
        return map != null && map.has(name);
    }

    @Override
    public Object remove(Object name) {
        Object old = get(name);
        if (map != null) {
            map.delete(name);
        }
        return old;
    }

    @Override
    public void clear() {
        map = null;
    }

    @Override
    public int size() {
        return map == null ? 0 : map.size;
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public Set<Map.Entry<String, Object>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public int size() {
                return Attrs.this.size();
            }

            @Override
            public Iterator<Map.Entry<String, Object>> iterator() {
                return new Entries();
            }
        };
    }

    /** Over the names that were there at the start. */
    private final class Entries implements Iterator<Map.Entry<String, Object>> {

        private final String[] names = map == null ? new String[0] : Host.names(map);
        private int next;

        @Override
        public boolean hasNext() {
            return next < names.length;
        }

        @Override
        public Map.Entry<String, Object> next() {
            String name = names[next++];
            return new SimpleEntry<>(name, Attrs.this.get(name)) {
                @Override
                public Object setValue(Object value) {
                    Attrs.this.put(name, value);
                    return super.setValue(value);
                }
            };
        }

        @Override
        public void remove() {
            Attrs.this.remove(names[next - 1]);
        }
    }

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
