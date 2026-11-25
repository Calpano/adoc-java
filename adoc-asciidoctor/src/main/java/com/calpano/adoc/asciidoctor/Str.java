package com.calpano.adoc.asciidoctor;

import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** What Ruby's String does, where Java's does it differently, and Asciidoctor's helpers. */
final class Str {

    private Str() {}

    static boolean empty(String s) {
        return s == null || s.isEmpty();
    }

    private static boolean space(char c) {
        return c == ' ' || c >= '\t' && c <= '\r' || c == 0;
    }

    static String rstrip(String s) {
        int end = s.length();
        while (end > 0 && space(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }

    static String lstrip(String s) {
        int start = 0;
        while (start < s.length() && space(s.charAt(start))) {
            start++;
        }
        return s.substring(start);
    }

    static String strip(String s) {
        return lstrip(rstrip(s));
    }

    static String chop(String s) {
        return s.isEmpty() ? s : s.substring(0, s.length() - 1);
    }

    static String chomp(String s, String suffix) {
        return s.endsWith(suffix) ? s.substring(0, s.length() - suffix.length()) : s;
    }

    /** {@code split} as Ruby does it: the empty string has no parts, trailing empty ones go. */
    static List<String> split(String s, String separator) {
        List<String> parts = splitAll(s, separator);
        while (!parts.isEmpty() && parts.getLast().isEmpty()) {
            parts.removeLast();
        }
        return parts;
    }

    /** {@code split} with a limit of -1: every part stays. */
    static List<String> splitAll(String s, String separator) {
        if (s.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> parts = new ArrayList<>();
        int at = 0;
        for (int next = s.indexOf(separator); next >= 0; next = s.indexOf(separator, at)) {
            parts.add(s.substring(at, next));
            at = next + separator.length();
        }
        parts.add(s.substring(at));
        return parts;
    }

    static List<String> chars(String s) {
        List<String> chars = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            chars.add(s.substring(i, i + 1));
        }
        return chars;
    }

    static List<String> words(String s) {
        List<String> words = new ArrayList<>();
        for (String word : strip(s).split("[ \\t\\n\\x0B\\f\\r]+")) {
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        return words;
    }

    static List<String> lines(String s) {
        return splitAll(s, "\n");
    }

    static int toInt(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        String s = strip(value.toString());
        int i = 0;
        int sign = 1;
        if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
            sign = s.charAt(i) == '-' ? -1 : 1;
            i++;
        }
        long n = 0;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9' && n < Integer.MAX_VALUE) {
            n = n * 10 + s.charAt(i++) - '0';
        }
        return (int) (sign * Math.min(n, Integer.MAX_VALUE));
    }

    static double toDouble(Object value) {
        java.util.regex.Matcher m =
                Pattern.compile("^\\s*[-+]?\\d+(?:\\.\\d+)?").matcher(value == null ? "" : value.toString());
        return m.find() ? Double.parseDouble(m.group().strip()) : 0;
    }

    static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    static boolean uniform(String s, char c) {
        return count(s, c) == s.length();
    }

    static String squeeze(String s, char c) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) != c || i == 0 || s.charAt(i - 1) != c) {
                out.append(s.charAt(i));
            }
        }
        return out.toString();
    }

    static String firstChar(String s) {
        return s.isEmpty() ? "" : s.substring(0, s.offsetByCodePoints(0, 1));
    }

    static boolean uriish(String s) {
        return s.indexOf(':') >= 0 && Rx.matches(Rx.URI_SNIFF, s);
    }

    static String encodeUriComponent(String s) {
        return Platform.encodeUriComponent(s);
    }

    /** @param v20 whether a dot at the end is an extension, as it is in Asciidoctor 2.0 */
    static boolean hasExtname(String path, boolean v20) {
        int idx = path.lastIndexOf('.');
        return idx >= 0 && (v20 || idx + 1 < path.length()) && path.indexOf('/', idx + 1) < 0;
    }

    static String extname(String path, String fallback, boolean v20) {
        return hasExtname(path, v20) ? path.substring(path.lastIndexOf('.')) : fallback;
    }

    static String basename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** The name without its extension. */
    static String stem(String path, boolean v20) {
        String p = path;
        while (p.length() > 1 && p.endsWith("/")) {
            p = chop(p);
        }
        String base = p.substring(p.lastIndexOf('/') + 1);
        String ext = extname(path, "", v20);
        return !ext.isEmpty() && base.endsWith(ext) && !base.equals(ext)
                ? base.substring(0, base.length() - ext.length())
                : base;
    }

    static String dirname(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? "." : idx == 0 ? "/" : path.substring(0, idx);
    }

    private static final String[] ROMAN = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};

    static String toRoman(int value) {
        StringBuilder out = new StringBuilder();
        int rest = value;
        for (int i = 0; i < ROMAN.length; i++) {
            while (rest >= ROMAN_VALUES[i]) {
                out.append(ROMAN[i]);
                rest -= ROMAN_VALUES[i];
            }
        }
        return out.toString();
    }

    static int fromRoman(String roman) {
        int result = 0;
        for (int i = 0; i < roman.length(); i++) {
            int v = romanDigit(roman.charAt(i));
            result += i + 1 < roman.length() && romanDigit(roman.charAt(i + 1)) > v ? -v : v;
        }
        return result;
    }

    private static int romanDigit(char c) {
        return switch (c) {
            case 'I' -> 1;
            case 'V' -> 5;
            case 'X' -> 10;
            case 'L' -> 50;
            case 'C' -> 100;
            case 'D' -> 500;
            default -> 1000;
        };
    }

    static Object nextval(Object current) {
        if (current instanceof Integer i) {
            return i + 1;
        }
        String s = current.toString();
        int n = toInt(s);
        return String.valueOf(n).equals(s) ? (Object) (n + 1) : succ(s);
    }

    /** Ruby's {@code succ} for text: {@code a} to {@code b}, {@code z} to {@code aa}. */
    static String succ(String s) {
        if (s.isEmpty()) {
            return s;
        }
        char[] c = s.toCharArray();
        boolean alnum = false;
        for (char x : c) {
            alnum |= alnum(x);
        }
        if (!alnum) {
            c[c.length - 1]++;
            return new String(c);
        }
        int last = -1;
        for (int i = c.length - 1; i >= 0; i--) {
            if (!alnum(c[i])) {
                if (last < 0) {
                    continue;
                }
                break;
            }
            last = i;
            if (c[i] == 'z') {
                c[i] = 'a';
            } else if (c[i] == 'Z') {
                c[i] = 'A';
            } else if (c[i] == '9') {
                c[i] = '0';
            } else {
                c[i]++;
                return new String(c);
            }
        }
        char carry = c[last] == '0' ? '1' : c[last];
        String t = new String(c);
        return t.substring(0, last) + carry + t.substring(last);
    }

    private static boolean alnum(char x) {
        return x >= 'a' && x <= 'z' || x >= 'A' && x <= 'Z' || x >= '0' && x <= '9';
    }

    private static int at(byte[] data, int index) {
        return index < data.length ? data[index] & 0xFF : -1;
    }

    /** Without a byte order mark, which says what the encoding is. */
    static String decode(byte[] data) throws CharacterCodingException {
        String charset = "UTF-8";
        int skip = 0;
        if (at(data, 0) == 0xFF && at(data, 1) == 0xFE) {
            charset = "UTF-16LE";
            skip = 2;
        } else if (at(data, 0) == 0xFE && at(data, 1) == 0xFF) {
            charset = "UTF-16BE";
            skip = 2;
        } else if (at(data, 0) == 0xEF && at(data, 1) == 0xBB && at(data, 2) == 0xBF) {
            skip = 3;
        }
        return Platform.decode(data, skip, data.length, charset);
    }

    /** Source text as lines, each without trailing whitespace ({@code trim}) or line ending. */
    static List<String> sourceLines(String data, boolean trim) {
        List<String> lines = new ArrayList<>();
        if (empty(data)) {
            return lines;
        }
        String text = data.charAt(0) == '\uFEFF' ? data.substring(1) : data;
        int at = 0;
        while (at < text.length()) {
            int end = text.indexOf('\n', at);
            String line = end < 0 ? text.substring(at) : text.substring(at, end);
            lines.add(trim ? rstrip(line) : chomp(line, "\r"));
            at = end < 0 ? text.length() : end + 1;
        }
        return lines;
    }

    static String rjust(String text, int width) {
        return " ".repeat(Math.max(0, width - text.length())) + text;
    }
}
