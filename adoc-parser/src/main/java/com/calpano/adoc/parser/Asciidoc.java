package com.calpano.adoc.parser;

import com.calpano.adoc.model.Document;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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
}
