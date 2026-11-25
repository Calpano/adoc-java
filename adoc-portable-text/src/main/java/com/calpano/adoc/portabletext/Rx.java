package com.calpano.adoc.portabletext;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Regular expressions by their text, each compiled once. */
final class Rx {

    private static final Map<String, Pattern> PATTERNS = new HashMap<>();

    private Rx() {}

    private static synchronized Pattern pattern(String regex) {
        return PATTERNS.computeIfAbsent(regex, Pattern::compile);
    }

    /** Whether all of the text matches. */
    static boolean matches(String text, String regex) {
        return pattern(regex).matcher(text).matches();
    }

    /** The text with all that matches replaced. */
    static String replace(String text, String regex, String by) {
        return pattern(regex).matcher(text).replaceAll(by);
    }

    static boolean isLetter(char c) {
        return c < 128 ? c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' : matches(String.valueOf(c), "\\p{L}");
    }

    static boolean isLetterOrDigit(char c) {
        return c < 128 ? isLetter(c) || c >= '0' && c <= '9' : matches(String.valueOf(c), "[\\p{L}\\p{Nd}]");
    }
}
