package com.calpano.adoc.portabletext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** The line above a block, or the part of a macro, that says what its attributes are. */
final class AttributeLine {

    private static final Pattern SHORT = Pattern.compile("[^\\s.#%,\"'\\[\\]{}=]+");
    private static final Pattern POSITIONAL = Pattern.compile("[^.#%,\"'\\[\\]{}=]+");
    private static final Pattern REFERENCE = Pattern.compile("\\{(?=\\w)");

    private AttributeLine() {}

    /**
     * The line, with its end, or nothing when there is nothing to say.
     *
     * @param given what starts it: a style, and behind commas what else there is
     */
    static String of(String given, String anchor, Map<String, Object> attributes) {
        String[] parts = given.split(",", 2);
        String style = attributes.get("style") instanceof String own ? own : parts[0];
        StringBuilder first = new StringBuilder();
        List<String> named = new ArrayList<>();
        if (parts.length > 1) {
            named.add(parts[1]);
        }
        String option = "";
        if (style.startsWith("%")) {
            option = style;
            style = "";
        } else if (parts[0].startsWith("%")) {
            option = parts[0];
        }
        first.append(POSITIONAL.matcher(style).matches() || style.isEmpty() ? style : quote(style));
        boolean single = !style.contains(" ");
        String before = "";
        if (anchor != null) {
            if (single && SHORT.matcher(anchor).matches()) {
                first.append('#').append(anchor);
            } else {
                before = "[[" + anchor + "]]\n";
            }
        }
        if (attributes.get("role") instanceof String role) {
            List<String> roles = List.of(role.split(" ", -1));
            if (single && roles.stream().allMatch(it -> SHORT.matcher(it).matches())) {
                roles.forEach(it -> first.append('.').append(it));
            } else {
                named.add("role=" + quote(role));
            }
        }
        first.append(single ? option : "");
        if (!single && !option.isEmpty()) {
            named.add("opts=" + quote(option.substring(1).replace('%', ',')));
        }
        if (attributes.get("options") instanceof String options) {
            List<String> all = List.of(options.split(","));
            if (single && all.stream().allMatch(it -> SHORT.matcher(it).matches())) {
                all.forEach(it -> first.append('%').append(it));
            } else {
                named.add("opts=" + quote(options));
            }
        }
        attributes.forEach((name, value) -> {
            if (!List.of("style", "role", "options").contains(name)) {
                named.add(name + "=" + (value instanceof String text ? quote(text) : String.valueOf(value)));
            }
        });
        String positional = first.toString();
        if (positional.isEmpty() && named.isEmpty()) {
            return before;
        }
        return before + "[" + positional + (positional.isEmpty() || named.isEmpty() ? "" : ",") + String.join(",", named) + "]\n";
    }

    /** The named attributes of a macro. */
    static List<String> named(Map<String, Object> attributes) {
        List<String> named = new ArrayList<>();
        attributes.forEach((name, value) -> named.add((name.equals("options") ? "opts" : name) + "=" + macroQuote(String.valueOf(value))));
        return named;
    }

    static String macroQuote(String value) {
        return Rx.matches(value, "[\\w.%-]+") ? value : "\"" + value.replace("\"", "\\\"").replace("]", "\\]") + "\"";
    }

    static String quote(String value) {
        return "\"" + REFERENCE.matcher(value).replaceAll("\\\\{").replace("\"", "\\\"") + "\"";
    }
}
