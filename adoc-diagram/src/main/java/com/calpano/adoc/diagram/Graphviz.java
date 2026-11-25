package com.calpano.adoc.diagram;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Draws with the {@code dot} command. */
final class Graphviz implements Drawer {

    @Override
    public List<String> formats() {
        return List.of("png", "svg");
    }

    @Override
    public Map<String, String> options(Source source) {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("layout", source.attr("layout"));
        return options;
    }

    @Override
    public String prepare(Source source, String code) {
        return code;
    }

    @Override
    public byte[] draw(Source source, String code, String format) throws IOException {
        Path dot = source.command("dot", "graphvizdot", "dot");
        if (dot == null) {
            throw new IOException("Could not find the 'dot' executable in PATH; add it to the PATH or specify its location "
                    + "using the 'graphvizdot' document attribute");
        }
        Path image = Files.createTempFile("dot", "." + format);
        Path messages = Files.createTempFile("dot", ".log");
        try {
            List<String> command = new ArrayList<>(List.of(dot.toString(), "-o" + image, "-T" + format));
            if (source.attr("layout") != null) {
                command.add("-K" + source.attr("layout"));
            }
            Process process = new ProcessBuilder(command)
                    .directory(source.baseDir().toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(messages.toFile())
                    .start();
            try (OutputStream in = process.getOutputStream()) {
                in.write(code.getBytes(StandardCharsets.UTF_8));
            }
            if (process.waitFor() != 0) {
                throw new IOException("dot failed: " + Files.readString(messages));
            }
            return Files.readAllBytes(image);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } finally {
            Files.deleteIfExists(image);
            Files.deleteIfExists(messages);
        }
    }
}
