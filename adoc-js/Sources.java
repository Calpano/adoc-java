import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Copies the engine's sources for J2CL: {@code java Sources.java MAIN OVERLAY JS OUT}.
 *
 * <p>J2CL has no regular expressions, paths or instants, so what is imported of these comes from
 * {@code com.calpano.adoc.js.jre} instead. Files in the overlay replace those of the same name. Files that the
 * engine reads from its jar become a class with their text. The sources of this module are copied too.
 */
public class Sources {

    private static final Map<String, String> IMPORTS = Map.of(
            "java.util.regex.", "com.calpano.adoc.js.jre.",
            "java.nio.file.Path", "com.calpano.adoc.js.jre.Path",
            "java.nio.charset.CharacterCodingException", "com.calpano.adoc.js.jre.CharacterCodingException",
            "java.time.Instant", "com.calpano.adoc.js.jre.Instant");

    public static void main(String[] args) throws IOException {
        Path main = Path.of(args[0]);
        Path overlay = Path.of(args[1]);
        Path js = Path.of(args[2]);
        Path out = Path.of(args[3]);
        Path engine = Path.of("com/calpano/adoc/asciidoctor");
        Files.createDirectories(out.resolve(engine));
        try (var files = Files.list(main.resolve("java").resolve(engine))) {
            for (Path file : files.toList()) {
                Path replaced = overlay.resolve(engine).resolve(file.getFileName());
                String source = Files.readString(Files.exists(replaced) ? replaced : file);
                for (var it : IMPORTS.entrySet()) {
                    source = source.replace(it.getKey(), it.getValue());
                }
                write(out.resolve(engine).resolve(file.getFileName()), withoutJava21(source));
            }
        }
        try (var files = Files.walk(js)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Path copy = out.resolve(js.relativize(file));
                Files.createDirectories(copy.getParent());
                write(copy, Files.readString(file));
            }
        }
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

    /** What came into the libraries after those that J2CL has. */
    private static String withoutJava21(String source) {
        return source
                .replaceAll("([A-Za-z][\\w.]*)\\.(getFirst|getLast|removeFirst|removeLast)\\(\\)",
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
        if (!Files.exists(file) || !Files.readString(file).equals(text)) {
            Files.writeString(file, text);
        }
    }
}
