package com.calpano.adoc.asciidoctor;

import com.calpano.adoc.js.Host;
import com.calpano.adoc.js.jre.NativeArray;
import com.calpano.adoc.js.jre.NativeMap;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Attributes by name, as in the engine. A {@code LinkedHashMap} has two maps of JavaScript's and an object per
 * entry, and every node has attributes. This has nothing while there are none, an array of names and values in
 * turns while there are few, and one map, which is in order too, when there are many.
 */
public final class Attrs extends AbstractMap<String, Object> {

    private static final int FEW = 16;

    private NativeArray few;
    private NativeMap map;

    public Attrs() {}

    public Attrs(Map<String, ?> other) {
        if (other instanceof Attrs attrs) {
            few = attrs.few == null ? null : attrs.few.slice();
            map = attrs.map == null ? null : new NativeMap(attrs.map);
        } else {
            putAll(other);
        }
    }

    /** Where a name is in the array, or -1. */
    private int index(Object name) {
        return Host.indexOfEven(few, name);
    }

    @Override
    public Object get(Object name) {
        Object value = null;
        if (few != null) {
            int at = index(name);
            value = at < 0 ? null : few.at(at + 1);
        } else if (map != null) {
            value = map.get(name);
        }
        // What is not there is undefined, which equals null for Java.
        return value == null ? null : value;
    }

    @Override
    public Object put(String name, Object value) {
        Object old = get(name);
        if (map != null) {
            map.set(name, value);
            return old;
        }
        if (few == null) {
            few = new NativeArray();
        }
        int at = index(name);
        if (at >= 0) {
            few.set(at + 1, value);
        } else if (few.length < FEW) {
            few.push(name, value);
        } else {
            map = new NativeMap();
            for (int i = 0; i < few.length; i += 2) {
                map.set(few.at(i), few.at(i + 1));
            }
            few = null;
            map.set(name, value);
        }
        return old;
    }

    @Override
    public boolean containsKey(Object name) {
        return few != null ? index(name) >= 0 : map != null && map.has(name);
    }

    @Override
    public Object remove(Object name) {
        Object old = get(name);
        if (map != null) {
            map.delete(name);
        } else if (few != null) {
            int at = index(name);
            if (at >= 0) {
                few.splice(at, 2);
            }
        }
        return old;
    }

    @Override
    public void clear() {
        few = null;
        map = null;
    }

    @Override
    public int size() {
        return few != null ? few.length / 2 : map == null ? 0 : map.size;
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

        private final String[] names = few != null ? Host.even(few) : map == null ? new String[0] : Host.names(map);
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
