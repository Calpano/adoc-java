package com.calpano.adoc.js.jre;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stands for that of {@code java.util.regex}, over JavaScript's own.
 *
 * <p>The syntax is nearly the same, but not what it means: which characters are space, where a line ends, and what
 * a reference to a group says that took no part. So a pattern is written anew, in up to two ways: for a text that
 * is one line, where the ends of lines are those of the text, which is fast, and for any text.
 */
public final class Pattern {

    public static final int UNIX_LINES = 1;
    public static final int MULTILINE = 8;
    public static final int DOTALL = 32;

    private static final String SPACE = "\\t\\n\\v\\f\\r ";
    private static final NativeRegExp LINE_END = new NativeRegExp("[\\n\\r\\u2028\\u2029]", "");
    private static final NativeRegExp OTHER_LINE_END = new NativeRegExp("[\\r\\u2028\\u2029]|\\n$", "");

    /** How a text is as to its lines. */
    private static final int ONE_LINE = 0;
    private static final int LINES = 1;
    private static final int ANY = 2;

    private final String source;
    private final int flags;
    /** For each kind of text, those that search, that match at a place, and that match the whole. */
    private final NativeRegExp[] compiled = new NativeRegExp[9];
    private final boolean anchored;

    private Pattern(String source, int flags) {
        this.source = source;
        this.flags = flags;
        anchored = hasAnchor(source);
    }

    public static Pattern compile(String regex) {
        return compile(regex, 0);
    }

    public static Pattern compile(String regex, int flags) {
        return new Pattern(regex, flags);
    }

    public static String quote(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append("^$\\.*+?()[]{}|/".indexOf(c) >= 0 ? "\\" : "").append(c);
        }
        return out.toString();
    }

    public Matcher matcher(CharSequence text) {
        return new Matcher(this, text.toString());
    }

    public String[] split(String text) {
        List<String> parts = new ArrayList<>();
        Matcher m = matcher(text);
        int at = 0;
        while (m.find()) {
            parts.add(text.substring(at, m.start()));
            at = m.end();
        }
        parts.add(text.substring(at));
        while (parts.size() > 1 && parts.get(parts.size() - 1).isEmpty()) {
            parts.remove(parts.size() - 1);
        }
        return parts.toArray(new String[0]);
    }

    public Map<String, Integer> namedGroups() {
        Map<String, Integer> names = new HashMap<>();
        int groups = 0;
        boolean inClass = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '[' || c == ']') {
                inClass = c == '[';
            } else if (c == '(' && !inClass) {
                boolean named = source.startsWith("(?<", i) && source.charAt(i + 3) != '=' && source.charAt(i + 3) != '!';
                if (named || !source.startsWith("(?", i)) {
                    groups++;
                }
                if (named) {
                    names.put(source.substring(i + 3, source.indexOf('>', i)), groups);
                }
            }
        }
        return names;
    }

    public String pattern() {
        return source;
    }

    /** The text that was asked about last, as one is looked at with many patterns. */
    private static String lastText = "";

    private static int lastKind = ONE_LINE;

    private int kind(String text) {
        if (!anchored) {
            return ONE_LINE;
        }
        if (!text.equals(lastText)) {
            lastKind = !LINE_END.test(text) ? ONE_LINE : OTHER_LINE_END.test(text) ? ANY : LINES;
            lastText = text;
        }
        return lastKind;
    }

    private NativeRegExp get(int kind, int use) {
        int at = kind * 3 + use;
        NativeRegExp regex = compiled[at];
        if (regex == null) {
            String translated = new Translation(kind).toString();
            if (use == 2) {
                translated = "(?<![^])(?:" + translated + ")(?![^])";
            }
            regex = new NativeRegExp(translated, (use == 0 ? "g" : "y") + "u" + (kind == LINES ? "m" : ""));
            compiled[at] = regex;
        }
        return regex;
    }

    NativeRegExp searching(String text) {
        return get(kind(text), 0);
    }

    NativeRegExp sticky(String text) {
        return get(kind(text), 1);
    }

    NativeRegExp whole(String text) {
        return get(kind(text), 2);
    }

    private static boolean hasAnchor(String source) {
        boolean inClass = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\') {
                i++;
                // The ends of the text are written otherwise with lines in it.
                if (!inClass && i < source.length() && "AZz".indexOf(source.charAt(i)) >= 0) {
                    return true;
                }
            } else if (c == '[') {
                inClass = true;
            } else if (c == ']') {
                inClass = false;
            } else if (!inClass && (c == '^' || c == '$')) {
                return true;
            }
        }
        return false;
    }

    /** Java's pattern as JavaScript's. */
    private final class Translation {

        private final int kind;
        private final StringBuilder out = new StringBuilder();
        private int at;

        Translation(int kind) {
            this.kind = kind;
            boolean inClass = false;
            boolean braces = false;
            while (at < source.length()) {
                char c = source.charAt(at++);
                if (c == '\\') {
                    escape(source.charAt(at++), inClass);
                } else if (inClass) {
                    inClass = c != ']';
                    // Without a v flag a bracket in brackets is one, but with a u flag it need not be escaped.
                    out.append(c);
                } else if (c == '[') {
                    inClass = true;
                    out.append(c);
                    if (at < source.length() && source.charAt(at) == '^') {
                        out.append('^');
                        at++;
                    }
                } else if (c == '.') {
                    out.append((flags & DOTALL) != 0 ? "[^]" : "[^\\n]");
                } else if (c == '^') {
                    lineStart();
                } else if (c == '$') {
                    lineEnd();
                } else if (c == '{') {
                    braces = true;
                    out.append(c);
                } else if (c == ']' || c == '}') {
                    // One that closes nothing is one, but has to be escaped here.
                    out.append(c == '}' && braces ? "" : "\\").append(c);
                    braces = false;
                } else {
                    out.append(c);
                }
            }
        }

        private void lineStart() {
            if ((flags & MULTILINE) == 0) {
                out.append("(?<![^])");
            } else {
                out.append(kind == ANY ? "(?:(?<![^])|(?<=\\n)(?=[^]))" : "^");
            }
        }

        private void lineEnd() {
            if ((flags & MULTILINE) == 0) {
                out.append(kind == ONE_LINE ? "$" : "(?=\\n?(?![^]))");
            } else {
                out.append(kind == ANY ? "(?![^\\n])" : "$");
            }
        }

        private void escape(char c, boolean inClass) {
            switch (c) {
                case 's' -> out.append(inClass ? SPACE : "[" + SPACE + "]");
                case 'S' -> {
                    if (inClass) {
                        throw new IllegalArgumentException("not in a class: " + source);
                    }
                    out.append("[^" + SPACE + "]");
                }
                case 'A' -> out.append(kind == ONE_LINE ? "^" : "(?<![^])");
                case 'z' -> out.append(kind == ONE_LINE ? "$" : "(?![^])");
                case 'Z' -> out.append(kind == ONE_LINE ? "$" : "(?=\\n?(?![^]))");
                case 'p' -> {
                    int end = source.indexOf('}', at);
                    String name = source.substring(at + 1, end);
                    out.append("\\p{").append(name.equals("IsAlphabetic") ? "Alphabetic" : name).append('}');
                    at = end + 1;
                }
                case 'x', 'u', 'd', 'D', 'w', 'W', 'b', 'B', 'n', 't', 'r', 'f' -> out.append('\\').append(c);
                default -> {
                    if (c >= '1' && c <= '9') {
                        reference(c);
                    } else if ("^$\\.*+?()[]{}|/".indexOf(c) >= 0 || inClass && c == '-') {
                        out.append('\\').append(c);
                    } else {
                        out.append(c);
                    }
                }
            }
        }

        /**
         * A group that took no part matches nothing in Java and the empty text here. There is one pattern in which
         * that makes a difference: whose group is empty, and only there to be asked whether it took part.
         */
        private void reference(char group) {
            if (group == '2' && source.contains("&lt;()|")) {
                out.append("(?<=&lt;\\\\?(?:https?|file|ftp|irc):\\/\\/)");
            } else {
                out.append('\\').append(group);
            }
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }
}
