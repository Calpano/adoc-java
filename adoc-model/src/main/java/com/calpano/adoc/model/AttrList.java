package com.calpano.adoc.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A parsed block attribute list, the {@code [...]} line above a block.
 *
 * <p>{@link #raw()} is the text between the brackets, verbatim, and is what the generator emits
 * for a node that came from source. It is the carrier for every spelling deviation the attribute
 * list allows: shorthand versus named form, quoting style, ordering and spacing. The parsed views
 * ({@link #positional()}, {@link #named()}, {@link #id()}, {@link #roles()}, {@link #options()})
 * are what semantic consumers read.
 */
public record AttrList(
        String raw,
        List<String> positional,
        Map<String, String> named,
        String id,
        List<String> roles,
        List<String> options) {

    public AttrList {
        positional = List.copyOf(positional);
        // Not Map.copyOf: its order differs from one run of the JVM to the next.
        named = Collections.unmodifiableMap(new LinkedHashMap<>(named));
        roles = List.copyOf(roles);
        options = List.copyOf(options);
    }

    /** The block style, i.e. the first positional attribute, or {@code null}. */
    public String style() {
        return positional.isEmpty() ? null : positional.get(0);
    }

    public static AttrList parse(String raw) {
        List<String> positional = new ArrayList<>();
        Map<String, String> named = new LinkedHashMap<>();
        List<String> roles = new ArrayList<>();
        List<String> options = new ArrayList<>();
        String id = null;

        for (String entry : splitTopLevel(raw)) {
            String e = entry.trim();
            if (e.isEmpty()) {
                positional.add("");
                continue;
            }
            int eq = indexOfUnquoted(e, '=');
            if (eq > 0) {
                String name = e.substring(0, eq).trim();
                String value = unquote(e.substring(eq + 1).trim());
                switch (name) {
                    case "id" -> id = value;
                    case "role" -> {
                        for (String r : value.split("\\s+")) {
                            if (!r.isEmpty()) {
                                roles.add(r);
                            }
                        }
                    }
                    case "opts", "options" -> {
                        for (String o : value.split("[,\\s]+")) {
                            if (!o.isEmpty()) {
                                options.add(o);
                            }
                        }
                    }
                    default -> named.put(name, value);
                }
            } else if (positional.isEmpty() && hasShorthand(e)) {
                // First positional may carry shorthand: style#id.role%option
                Shorthand sh = parseShorthand(e);
                if (!sh.style.isEmpty()) {
                    positional.add(sh.style);
                }
                if (sh.id != null) {
                    id = sh.id;
                }
                roles.addAll(sh.roles);
                options.addAll(sh.options);
            } else {
                positional.add(unquote(e));
            }
        }
        return new AttrList(raw, positional, named, id, roles, options);
    }

    /** What a {@link Part} of the raw list is. */
    public enum PartKind {
        /** A positional attribute; the first is the style. */
        POSITIONAL,
        /** The id of the shorthand, {@code #id}. */
        ID,
        /** A role of the shorthand, {@code .role}. */
        ROLE,
        /** An option of the shorthand, {@code %option}. */
        OPTION,
        /** The name of a named attribute. */
        KEY,
        /** The value of a named attribute, without its quotes. */
        VALUE
    }

    /**
     * Where one part of {@link #raw()} lies, as {@link #parse(String)} reads it.
     *
     * @param key the name of the attribute a {@code KEY} or {@code VALUE} belongs to, else {@code null}
     * @param index the position of a {@code POSITIONAL}, counted as {@link #positional()} counts, else -1
     * @param start the offset in {@link #raw()} where the part starts
     * @param end the offset in {@link #raw()} where it ends, exclusive
     */
    public record Part(PartKind kind, String key, int index, int start, int end) {}

    /** The parts of {@link #raw()}, located, in the order they are written. */
    public List<Part> parts() {
        List<Part> parts = new ArrayList<>();
        int positional = 0;
        for (int[] range : entries(raw)) {
            int s = range[0];
            int e = range[1];
            while (s < e && Character.isWhitespace(raw.charAt(s))) {
                s++;
            }
            while (e > s && Character.isWhitespace(raw.charAt(e - 1))) {
                e--;
            }
            String entry = raw.substring(s, e);
            if (entry.isEmpty()) {
                positional++;
                continue;
            }
            int eq = indexOfUnquoted(entry, '=');
            if (eq > 0) {
                int keyEnd = s + eq;
                while (keyEnd > s && Character.isWhitespace(raw.charAt(keyEnd - 1))) {
                    keyEnd--;
                }
                String key = raw.substring(s, keyEnd);
                parts.add(new Part(PartKind.KEY, key, -1, s, keyEnd));
                int valueStart = s + eq + 1;
                while (valueStart < e && Character.isWhitespace(raw.charAt(valueStart))) {
                    valueStart++;
                }
                int[] value = unquoted(valueStart, e);
                parts.add(new Part(PartKind.VALUE, key, -1, value[0], value[1]));
            } else if (positional == 0 && hasShorthand(entry)) {
                int i = s;
                while (i < e && "#.%".indexOf(raw.charAt(i)) < 0) {
                    i++;
                }
                if (i > s) {
                    parts.add(new Part(PartKind.POSITIONAL, null, positional++, s, i));
                }
                while (i < e) {
                    char marker = raw.charAt(i++);
                    int from = i;
                    while (i < e && "#.%".indexOf(raw.charAt(i)) < 0) {
                        i++;
                    }
                    if (i > from) {
                        PartKind kind = marker == '#' ? PartKind.ID : marker == '.' ? PartKind.ROLE : PartKind.OPTION;
                        parts.add(new Part(kind, null, -1, from, i));
                    }
                }
            } else {
                int[] value = unquoted(s, e);
                parts.add(new Part(PartKind.POSITIONAL, null, positional++, value[0], value[1]));
            }
        }
        return parts;
    }

    /** The range between {@code start} and {@code end} without enclosing quotes, as {@link #unquote} drops them. */
    private int[] unquoted(int start, int end) {
        if (end - start >= 2
                && (raw.charAt(start) == '"' || raw.charAt(start) == '\'')
                && raw.charAt(end - 1) == raw.charAt(start)) {
            return new int[] {start + 1, end - 1};
        }
        return new int[] {start, end};
    }

    private record Shorthand(String style, String id, List<String> roles, List<String> options) {}

    private static boolean hasShorthand(String e) {
        return e.indexOf('#') >= 0 || e.indexOf('.') >= 0 || e.indexOf('%') >= 0;
    }

    private static Shorthand parseShorthand(String e) {
        StringBuilder style = new StringBuilder();
        String id = null;
        List<String> roles = new ArrayList<>();
        List<String> options = new ArrayList<>();
        int i = 0;
        while (i < e.length() && "#.%".indexOf(e.charAt(i)) < 0) {
            style.append(e.charAt(i++));
        }
        while (i < e.length()) {
            char marker = e.charAt(i++);
            StringBuilder value = new StringBuilder();
            while (i < e.length() && "#.%".indexOf(e.charAt(i)) < 0) {
                value.append(e.charAt(i++));
            }
            String v = value.toString();
            if (v.isEmpty()) {
                continue;
            }
            switch (marker) {
                case '#' -> id = v;
                case '.' -> roles.add(v);
                case '%' -> options.add(v);
                default -> throw new IllegalStateException("unreachable");
            }
        }
        return new Shorthand(style.toString(), id, roles, options);
    }

    /** Splits on commas that are not inside quotes. */
    private static List<String> splitTopLevel(String raw) {
        List<String> parts = new ArrayList<>();
        for (int[] range : entries(raw)) {
            parts.add(raw.substring(range[0], range[1]));
        }
        return parts;
    }

    /** The ranges between the commas that are not inside quotes; none for an empty list. */
    private static List<int[]> entries(String raw) {
        List<int[]> ranges = new ArrayList<>();
        if (raw.isEmpty()) {
            return ranges;
        }
        int start = 0;
        char quote = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                if (c == quote && (i == 0 || raw.charAt(i - 1) != '\\')) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == ',') {
                ranges.add(new int[] {start, i});
                start = i + 1;
            }
        }
        ranges.add(new int[] {start, raw.length()});
        return ranges;
    }

    private static int indexOfUnquoted(String s, char target) {
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == target) {
                return i;
            }
        }
        return -1;
    }

    private static String unquote(String s) {
        if (s.length() >= 2
                && (s.charAt(0) == '"' || s.charAt(0) == '\'')
                && s.charAt(s.length() - 1) == s.charAt(0)) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
