package com.calpano.adoc.asciidoctor;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code attribute_list.rb}: the inside of {@code [...]}. */
final class AttributeList {

    private static final Pattern BLANK = Pattern.compile("[ \\t]+");
    private static final Pattern NAME = Pattern.compile(Rx.W + "[" + Rx.WORD + "\\-]*");
    private static final Pattern NAME_20 = Pattern.compile(Rx.W + "[" + Rx.WORD + "\\-.]*");
    private static final Pattern TO_DELIMITER = Rx.rx(".*?(?=[ \\t]*(,|$))");
    private static final Pattern DELIMITER = Rx.rx("[ \\t]*(,|$)");
    private static final Pattern TO_QUOT = Rx.rx(".*?[^\\\\](?=\")");
    private static final Pattern TO_APOS = Rx.rx(".*?[^\\\\](?=')");

    private final String source;
    private final Node block;
    private final boolean v20;
    private int at;
    private Attrs attributes;

    AttributeList(String source, Node block, boolean v20) {
        this.v20 = v20;
        this.source = source;
        this.block = block;
    }

    Attrs parse(List<String> positional) {
        if (attributes != null) {
            return attributes;
        }
        attributes = new Attrs();
        int index = 0;
        while (parseAttribute(index, positional)) {
            if (at >= source.length()) {
                break;
            }
            scan(DELIMITER);
            index++;
        }
        return attributes;
    }

    static void rekey(Attrs attributes, String... names) {
        for (int i = 0; i < names.length; i++) {
            Object value = attributes.get(String.valueOf(i + 1));
            if (names[i] != null && value != null) {
                attributes.put(names[i], value);
            }
        }
    }

    private String scan(Pattern pattern) {
        Matcher m = pattern.matcher(source);
        m.region(at, source.length()).useTransparentBounds(true).useAnchoringBounds(false);
        if (!m.lookingAt()) {
            return null;
        }
        at = m.end();
        return m.group();
    }

    private int skipBlank() {
        String blank = scan(BLANK);
        return blank == null ? 0 : blank.length();
    }

    private char next() {
        return at < source.length() ? source.charAt(at++) : 0;
    }

    private boolean parseAttribute(int index, List<String> positional) {
        boolean more = true;
        boolean singleQuoted = false;
        skipBlank();
        String name;
        String value = null;
        char first = at < source.length() ? source.charAt(at) : 0;
        if (first == '"') {
            at++;
            name = value('"');
        } else if (first == '\'') {
            at++;
            name = value('\'');
            singleQuoted = !name.startsWith("'");
        } else {
            name = scan(v20 ? NAME_20 : NAME);
            int skipped = name == null ? 0 : skipBlank();
            if (at >= source.length()) {
                if (name == null && !Str.rstrip(source).endsWith(",")) {
                    return false;
                }
                more = false;
            } else {
                char c = next();
                if (c == ',') {
                    at--;
                } else if (name != null) {
                    if (c == '=') {
                        skipBlank();
                        if (at >= source.length()) {
                            value = "";
                        } else {
                            c = next();
                            if (c == '"') {
                                value = value('"');
                            } else if (c == '\'') {
                                value = value('\'');
                                singleQuoted = !value.startsWith("'");
                            } else if (c == ',') {
                                value = "";
                                at--;
                            } else {
                                value = c + toDelimiter();
                                if (value.equals("None")) {
                                    return true;
                                }
                            }
                        }
                    } else {
                        name = name + " ".repeat(skipped) + c + toDelimiter();
                    }
                } else {
                    name = c + toDelimiter();
                }
            }
        }
        if (value != null) {
            if (name.equals("options") || name.equals("opts")) {
                for (String option : Str.split(value.contains(",") ? value.replace(" ", "") : value, ",")) {
                    if (!option.isEmpty()) {
                        attributes.put(option + "-option", "");
                    }
                }
            } else if (singleQuoted && block != null && !name.equals("title") && !name.equals("reftext")) {
                attributes.put(name, block.applySubs(value));
            } else {
                attributes.put(name, value);
            }
        } else {
            if (singleQuoted && block != null) {
                name = block.applySubs(name);
            }
            if (name != null && index < positional.size() && positional.get(index) != null) {
                attributes.put(positional.get(index), name);
            }
            attributes.put(String.valueOf(index + 1), name);
        }
        return more;
    }

    private String value(char quote) {
        if (at < source.length() && source.charAt(at) == quote) {
            at++;
            return "";
        }
        String value = scan(quote == '"' ? TO_QUOT : TO_APOS);
        if (value == null) {
            return quote + toDelimiter();
        }
        at++;
        return value.replace("\\" + quote, String.valueOf(quote));
    }

    private String toDelimiter() {
        String text = scan(TO_DELIMITER);
        return text == null ? "" : text;
    }
}
