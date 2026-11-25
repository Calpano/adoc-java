package com.calpano.adoc.diagram;

import java.io.IOException;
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
        String dot = source.requiredCommand("dot", "graphvizdot", "dot");
        List<String> command = new ArrayList<>(List.of(dot, "-T" + format));
        if (source.attr("layout") != null) {
            command.add("-K" + source.attr("layout"));
        }
        Disk.Result result = Disk.run(command, source.baseDir(), Map.of(), Disk.utf8(code));
        if (result.status() != 0) {
            throw new IOException("dot failed: " + result.messages());
        }
        return result.out();
    }
}
