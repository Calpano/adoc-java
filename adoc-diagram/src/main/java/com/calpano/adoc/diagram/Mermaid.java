package com.calpano.adoc.diagram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Draws with the {@code mmdc} command of Mermaid, which draws in a browser. */
final class Mermaid implements Drawer {

    @Override
    public List<String> formats() {
        return List.of("png", "svg");
    }

    @Override
    public Map<String, String> options(Source source) {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("css", source.attr("css"));
        options.put("gantt_config", either(source, "ganttconfig", "gantt-config"));
        options.put("seq_config", either(source, "sequenceconfig", "sequence-config"));
        for (String name : List.of("width", "height", "scale", "theme", "background", "config")) {
            options.put(name, source.attr(name));
        }
        options.put("puppeteer_config", either(source, "puppeteerconfig", "puppeteer-config"));
        return options;
    }

    private static String either(Source source, String name, String other) {
        String value = source.attr(name);
        return value != null ? value : source.attr(other);
    }

    @Override
    public String prepare(Source source, String code) {
        return code;
    }

    /** The scale is the drawing's, and so not that of the image. */
    @Override
    public boolean scales() {
        return true;
    }

    @Override
    public byte[] draw(Source source, String code, String format) throws IOException {
        Map<String, String> options = options(source);
        String scale = options.get("scale");
        if (scale != null && !scale.matches("[0-9]+")) {
            throw new IOException("Mermaid only supports integer scale factors: " + scale);
        }
        String mmdc = source.requiredCommand("mmdc", "mmdc");
        String dir = source.baseDir();
        String input = Disk.temporary(".mmd");
        String output = Disk.temporary("." + format);
        String config = Disk.temporary(".json");
        try {
            Disk.write(input, Disk.utf8(code));
            List<String> command = new ArrayList<>(List.of(mmdc, "-i", input, "-o", output));
            add(command, "--cssFile", path(dir, options.get("css")));
            add(command, "--theme", options.get("theme"));
            add(command, "--width", options.get("width"));
            add(command, "--height", options.get("height"));
            add(command, "--scale", scale);
            String background = options.get("background");
            add(command, "--backgroundColor", background == null || background.startsWith("#") ? background : "#" + background);
            String gantt = options.get("gantt_config");
            String sequence = options.get("seq_config");
            if (options.get("config") != null) {
                add(command, "--configFile", path(dir, options.get("config")));
            } else if (gantt != null || sequence != null) {
                List<String> parts = new ArrayList<>();
                if (gantt != null) {
                    parts.add("\"gantt\": " + Disk.text(path(dir, gantt)));
                }
                if (sequence != null) {
                    parts.add("\"sequence\": " + Disk.text(path(dir, sequence)));
                }
                Disk.write(config, Disk.utf8("{" + String.join(",", parts) + "}"));
                add(command, "--configFile", config);
            }
            add(command, "--puppeteerConfigFile", path(dir, options.get("puppeteer_config")));
            Disk.Result result =
                    Disk.run(command, dir, Map.of("NODE_OPTIONS", "--unhandled-rejections=strict"), new byte[0]);
            byte[] image = Disk.read(output);
            if (result.status() != 0 || image.length == 0) {
                String said = Disk.fromUtf8(result.out()).strip();
                throw new IOException("mmdc failed: " + (said.isEmpty() ? result.messages().strip() : said));
            }
            return image;
        } finally {
            Disk.delete(input);
            Disk.delete(output);
            Disk.delete(config);
        }
    }

    private static String path(String dir, String path) {
        return path == null ? null : Disk.resolve(dir, path);
    }

    private static void add(List<String> command, String option, String value) {
        if (value != null) {
            command.add(option);
            command.add(value);
        }
    }
}
