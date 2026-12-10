package com.calpano.adoc.parser;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The markers of a tagged region, {@code tag::name[]} and {@code end::name[]}, which an include
 * with {@code tag=name} selects by. They may stand on any line of any file, behind whatever
 * comment the language has; to the file they are in, they are text.
 */
public final class TagMarkers {

    private static final Pattern TAG_DIRECTIVE = Pattern.compile("\\b(tag|end)::([^\\[]*)\\[\\]\\s*$");

    private TagMarkers() {}

    /**
     * A marker on a line.
     *
     * @param end whether it closes the region
     * @param name the region's name
     * @param nameStart where on the line the name starts
     * @param nameEnd where on the line it ends
     */
    public record Marker(boolean end, String name, int nameStart, int nameEnd) {}

    /** The marker on this line, or {@code null}. */
    public static Marker find(String line) {
        Matcher marker = TAG_DIRECTIVE.matcher(line);
        if (!marker.find()) {
            return null;
        }
        return new Marker("end".equals(marker.group(1)), marker.group(2), marker.start(2), marker.end(2));
    }
}
