import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Copies the engine's sources for J2CL: {@code java Sources.java MODULES OVERLAYS JS OUT}, with
 * directories separated by commas.
 *
 * <p>J2CL has no regular expressions, paths or instants, so what is imported of these comes from
 * {@code com.calpano.adoc.js.jre} instead. Files in an overlay replace those of the same name. Files that the
 * engine reads from its jar become a class with their text. The sources of this module are copied too.
 */
public class Sources {

    private static final Map<String, String> IMPORTS = Map.of(
            "java.util.regex.", "com.calpano.adoc.js.jre.",
            "java.nio.file.Path", "com.calpano.adoc.js.jre.Path",
            "java.nio.charset.CharacterCodingException", "com.calpano.adoc.js.jre.CharacterCodingException",
            "java.time.Instant", "com.calpano.adoc.js.jre.Instant");

    public static void main(String[] args) throws IOException {
        List<Path> modules = Stream.of(args[0].split(",")).map(Path::of).toList();
        List<Path> overlays = Stream.of(args[1].split(",")).map(Path::of).toList();
        List<Path> own = Stream.of(args[2].split(",")).map(Path::of).toList();
        Path out = Path.of(args[3]);
        Path engine = Path.of("com/calpano/adoc/asciidoctor");
        Path highlight = Path.of("com/calpano/adoc/highlight");
        for (Path module : modules) {
            Path java = module.resolve("java");
            for (Path file : files(java)) {
                Path name = java.relativize(file);
                // Of the highlighter, only what does not depend on TM4E.
                if (overlays.stream().noneMatch(it -> Files.exists(it.resolve(name))) && (!name.startsWith(highlight) || name.endsWith("Scopes.java"))) {
                    write(out.resolve(name), translated(Files.readString(file)));
                }
            }
        }
        for (Path overlay : overlays) {
            for (Path file : files(overlay)) {
                write(out.resolve(overlay.relativize(file)), translated(Files.readString(file)));
            }
        }
        for (Path js : own) {
            for (Path file : files(js)) {
                write(out.resolve(js.relativize(file)), Files.readString(file));
            }
        }
        Path main = modules.getFirst();
        StringBuilder resources = new StringBuilder("package com.calpano.adoc.asciidoctor;\n\n/** Made by Sources. */\n"
                + "final class Resources {\n\n    private Resources() {}\n\n    static String get(String name) {\n        switch (name) {\n");
        for (String name : List.of("asciidoctor-default.css", "asciidoctor-2.0.css")) {
            String text = Files.readString(main.resolve("resources").resolve(engine).resolve(name));
            resources.append("            case \"").append(name).append("\":\n                return ");
            // A constant may not be longer than 65,535 bytes.
            for (int i = 0; i < text.length(); i += 8000) {
                resources.append(i == 0 ? "" : "\n                        + ")
                        .append(quoted(text.substring(i, Math.min(text.length(), i + 8000))));
            }
            resources.append(";\n");
        }
        resources.append("            default:\n                throw new IllegalArgumentException(name);\n        }\n    }\n}\n");
        write(out.resolve(engine).resolve("Resources.java"), resources.toString());
    }

    private static List<Path> files(Path dir) throws IOException {
        try (var files = Files.walk(dir)) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    private static String translated(String source) {
        for (var it : IMPORTS.entrySet()) {
            source = source.replace(it.getKey(), it.getValue());
        }
        return withoutJava21(source);
    }

    /** What came into the libraries after those that J2CL has. */
    private static String withoutJava21(String source) {
        return source
                .replaceAll("(?<![\\w.])([A-Z][\\w.]*)\\.class::isInstance", "it -> it instanceof $1")
                .replaceAll("(?<![\\w.])([A-Z][\\w.]*)\\.class::cast", "it -> ($1) it")
                .replaceAll("([A-Za-z][\\w.]*(?:\\((?:\"\\w+\")?\\))?)\\.(getFirst|getLast|removeFirst|removeLast)\\(\\)",
                        "com.calpano.adoc.js.jre.Lists.$2($1)")
                .replaceAll("\\.addFirst\\(", ".add(0, ")
                .replaceAll("\\.toList\\(\\)", ".collect(java.util.stream.Collectors.toList())");
    }

    private static String quoted(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            out.append(switch (c) {
                case '"' -> "\\\"";
                case '\\' -> "\\\\";
                case '\n' -> "\\n";
                default -> c < 127 ? String.valueOf(c) : String.format("\\u%04x", (int) c);
            });
        }
        return out.append('"').toString();
    }

    /** Only when it differs, so that what is built from it is kept. */
    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        if (!Files.exists(file) || !Files.readString(file).equals(text)) {
            Files.writeString(file, text);
        }
    }
}
