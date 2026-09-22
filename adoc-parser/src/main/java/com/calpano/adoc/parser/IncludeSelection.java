package com.calpano.adoc.parser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The part of an included file that {@code tag=}, {@code tags=} or {@code lines=} asks for.
 *
 * <p>Without this, {@code include::part.adoc[tag=usage]} included the whole file. Not an error, not
 * a warning -- just the wrong content, quietly, in a hundred documents of the corpus. Selecting
 * nothing would have been safer than selecting everything.
 *
 * <p>The rules are Asciidoctor's, because the specification says nothing about either attribute
 * yet:
 *
 * <ul>
 *   <li>a region runs from a line containing {@code tag::name[]} to one containing
 *       {@code end::name[]}, and the marker lines themselves are never included;
 *   <li>regions may nest and may repeat; every run of a named tag is taken;
 *   <li>{@code tags=} takes a list separated by {@code ;} or {@code ,}. A leading {@code !}
 *       excludes, {@code *} means every tagged region, and {@code **} means the whole file with
 *       the markers removed;
 *   <li>{@code lines=} takes 1-based line numbers and ranges: {@code 1..3}, {@code 5}, and
 *       {@code 10..-1} for "to the end", again separated by {@code ;} or {@code ,}.
 * </ul>
 *
 * <p>When both are given, Asciidoctor honours {@code lines} and ignores {@code tags}, and so do we.
 */
final class IncludeSelection {

    private static final Pattern TAG_DIRECTIVE =
            Pattern.compile("\\b(tag|end)::([^\\[]*)\\[\\]\\s*$");

    private IncludeSelection() {}

    /**
     * The selected text.
     *
     * @param text the whole included file
     * @param lines the {@code lines=} attribute, or {@code null}
     * @param tags the {@code tags=} attribute, or {@code tag=}, or {@code null}
     * @param warn where to report a selector that matched nothing, which is almost always a typo
     * @return the selection, or the whole text when nothing was asked for
     */
    static String select(String text, String lines, String tags, Consumer<String> warn) {
        if (lines != null && !lines.isBlank()) {
            return byLines(text, lines, warn);
        }
        if (tags != null && !tags.isBlank()) {
            return byTags(text, tags, warn);
        }
        return text;
    }

    private static String byLines(String text, String spec, Consumer<String> warn) {
        List<String> source = List.of(text.split("\n", -1));
        // A trailing newline leaves an empty last element that is not a line of the file.
        int count = source.size() - (text.endsWith("\n") ? 1 : 0);
        List<String> out = new ArrayList<>();
        for (String entry : spec.split("[;,]")) {
            String range = entry.strip();
            if (range.isEmpty()) {
                continue;
            }
            int from;
            int to;
            int dots = range.indexOf("..");
            try {
                if (dots < 0) {
                    from = to = Integer.parseInt(range);
                } else {
                    from = Integer.parseInt(range.substring(0, dots).strip());
                    int end = Integer.parseInt(range.substring(dots + 2).strip());
                    to = end < 0 ? count : end; // -1 means "to the end of the file"
                }
            } catch (NumberFormatException malformed) {
                warn.accept("include lines= is not a number or range: " + range);
                continue;
            }
            for (int line = Math.max(1, from); line <= Math.min(count, to); line++) {
                out.add(source.get(line - 1));
            }
        }
        if (out.isEmpty()) {
            warn.accept("include lines=" + spec + " selected nothing");
        }
        return join(out);
    }

    private static String byTags(String text, String spec, Consumer<String> warn) {
        Set<String> wanted = new LinkedHashSet<>();
        Set<String> unwanted = new LinkedHashSet<>();
        boolean all = false;
        boolean everything = false;
        for (String entry : spec.split("[;,]")) {
            String tag = entry.strip();
            if (tag.isEmpty()) {
                continue;
            }
            if (tag.equals("**")) {
                everything = true;
            } else if (tag.equals("*")) {
                all = true;
            } else if (tag.startsWith("!")) {
                unwanted.add(tag.substring(1));
            } else {
                wanted.add(tag);
            }
        }

        List<String> open = new ArrayList<>();
        List<String> out = new ArrayList<>();
        boolean matchedAny = false;
        for (String line : text.split("\n", -1)) {
            Matcher marker = TAG_DIRECTIVE.matcher(line);
            if (marker.find()) {
                String name = marker.group(2);
                if ("tag".equals(marker.group(1))) {
                    open.add(name);
                    if (wanted.contains(name) || all) {
                        matchedAny = true;
                    }
                } else {
                    open.remove(name);
                }
                continue; // a marker line is never content
            }
            boolean inWanted = everything
                    || (all && !open.isEmpty())
                    || open.stream().anyMatch(wanted::contains);
            boolean inUnwanted = open.stream().anyMatch(unwanted::contains);
            // With only exclusions given, everything outside them is wanted.
            if (wanted.isEmpty() && !all && !everything) {
                inWanted = true;
            }
            if (inWanted && !inUnwanted) {
                out.add(line);
            }
        }
        if (!matchedAny && !everything && !wanted.isEmpty()) {
            warn.accept("include tags=" + spec + " matched no region");
        }
        return join(out);
    }

    /**
     * Re-indents included text to {@code indent} spaces.
     *
     * <p>The block's own indentation is removed and the requested amount put back, so
     * {@code indent=0} turns a run pulled out of a source file into ordinary unindented lines --
     * which is the point of it: an indented run would otherwise be a literal block by accident.
     * Blank lines stay blank rather than becoming a line of spaces.
     */
    static String reindent(String text, String indent, Consumer<String> warn) {
        int width;
        try {
            width = Integer.parseInt(indent.strip());
        } catch (NumberFormatException notANumber) {
            warn.accept("include indent= is not a number: " + indent);
            return text;
        }
        if (width < 0) {
            return text;
        }
        List<String> source = List.of(text.split("\n", -1));
        int common = Integer.MAX_VALUE;
        for (String line : source) {
            if (!line.isBlank()) {
                common = Math.min(common, line.length() - line.stripLeading().length());
            }
        }
        if (common == Integer.MAX_VALUE) {
            return text;
        }
        String prefix = " ".repeat(width);
        List<String> out = new ArrayList<>(source.size());
        for (String line : source) {
            out.add(line.isBlank() ? "" : prefix + line.substring(common));
        }
        return join(out);
    }

    private static String join(List<String> lines) {
        if (lines.isEmpty()) {
            return "";
        }
        // Drop a trailing empty element so the result ends in exactly one newline.
        List<String> trimmed = new ArrayList<>(lines);
        while (!trimmed.isEmpty() && trimmed.get(trimmed.size() - 1).isEmpty()) {
            trimmed.remove(trimmed.size() - 1);
        }
        return trimmed.isEmpty() ? "" : String.join("\n", trimmed) + "\n";
    }
}
