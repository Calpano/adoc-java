package com.calpano.adoc.model;

import java.util.ArrayList;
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
        named = Map.copyOf(named);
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
        if (raw.isEmpty()) {
            return parts;
        }
        StringBuilder current = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quote != 0) {
                current.append(c);
                if (c == quote && (i == 0 || raw.charAt(i - 1) != '\\')) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                current.append(c);
            } else if (c == ',') {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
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
