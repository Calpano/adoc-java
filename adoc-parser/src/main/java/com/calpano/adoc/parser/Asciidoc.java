package com.calpano.adoc.parser;

import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Entry point for parsing AsciiDoc. */
public final class Asciidoc {

    private Asciidoc() {}

    public static Document parse(String source) {
        return BlockParser.parse(source);
    }

    public static Document parse(String source, String origin) {
        return BlockParser.parse(source, origin);
    }

    public static Document parse(Path file) throws IOException {
        return BlockParser.parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    /**
     * Parses inline content on its own: what the TCK's {@code inline} request type asks for, and
     * what a caller building a document in code needs to turn a string into inline nodes.
     *
     * <p>Offsets are relative to {@code text}, so the nodes' spans index the string passed in. A
     * single trailing newline is dropped: it terminates the line rather than belonging to the
     * inline content, and the TCK's inline fixtures are written with one.
     */
    public static List<Inline> inlines(String text) {
        if (text == null) {
            return List.of();
        }
        String body = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        return InlineParser.parse(body, 0);
    }
}
