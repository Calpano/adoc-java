package com.calpano.adoc.js.jre;

import com.calpano.adoc.js.Host;

/** Stands for that of {@code java.util.regex}, as far as it is used. */
public final class Matcher implements MatchResult {

    private final Pattern pattern;
    private final String text;
    private String[] match;
    private int start;
    /** Where to look next; -1 when there is nothing more to find. */
    private int next;

    Matcher(Pattern pattern, String text) {
        this.pattern = pattern;
        this.text = text;
    }

    public boolean find() {
        if (next < 0 || next > text.length()) {
            match = null;
            return false;
        }
        NativeRegExp regex = pattern.searching(text);
        regex.lastIndex = next;
        return found(regex.exec(text));
    }

    public boolean find(int from) {
        next = from;
        return find();
    }

    /** Whether there is a match at the start of the region. */
    public boolean lookingAt() {
        NativeRegExp regex = pattern.sticky(text);
        regex.lastIndex = next;
        return found(regex.exec(text));
    }

    public boolean matches() {
        NativeRegExp regex = pattern.whole(text);
        regex.lastIndex = 0;
        return found(regex.exec(text));
    }

    private boolean found(String[] result) {
        match = result;
        if (result == null) {
            next = -1;
            return false;
        }
        start = Host.matchIndex(result);
        // After an empty match, the next one is further on.
        next = result[0].isEmpty() ? start + 1 : start + result[0].length();
        return true;
    }

    /** Only the start counts, as it is the end of the text wherever this is used. */
    public Matcher region(int from, int to) {
        next = from;
        return this;
    }

    public Matcher useTransparentBounds(boolean b) {
        return this;
    }

    public Matcher useAnchoringBounds(boolean b) {
        return this;
    }

    public MatchResult toMatchResult() {
        Matcher result = new Matcher(pattern, text);
        result.match = match;
        result.start = start;
        return result;
    }

    private String[] match() {
        if (match == null) {
            throw new IllegalStateException("no match");
        }
        return match;
    }

    @Override
    public int start() {
        match();
        return start;
    }

    @Override
    public int end() {
        return start + match()[0].length();
    }

    @Override
    public String group() {
        return match()[0];
    }

    @Override
    public String group(int group) {
        String[] groups = match();
        if (group >= groups.length) {
            throw new IndexOutOfBoundsException("no group " + group);
        }
        // What did not take part is undefined, which equals null for Java.
        String value = groups[group];
        return value == null ? null : value;
    }

    @Override
    public int groupCount() {
        return match().length - 1;
    }

    public String replaceAll(String replacement) {
        return replace(replacement, true);
    }

    public String replaceFirst(String replacement) {
        return replace(replacement, false);
    }

    private String replace(String replacement, boolean all) {
        next = 0;
        if (!find()) {
            return text;
        }
        boolean literal = replacement.indexOf('$') < 0 && replacement.indexOf('\\') < 0;
        StringBuilder out = new StringBuilder();
        int at = 0;
        do {
            out.append(text, at, start());
            out.append(literal ? replacement : expanded(replacement));
            at = end();
        } while (all && find());
        return out.append(text, at, text.length()).toString();
    }

    private String expanded(String replacement) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < replacement.length(); i++) {
            char c = replacement.charAt(i);
            if (c == '\\') {
                out.append(replacement.charAt(++i));
            } else if (c == '$') {
                String value = group(replacement.charAt(++i) - '0');
                out.append(value == null ? "" : value);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    public static String quoteReplacement(String text) {
        return text.replace("\\", "\\\\").replace("$", "\\$");
    }
}
