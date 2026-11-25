package com.calpano.adoc.diagram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Draws with the {@code plantuml} command, or with Java and what {@code DIAGRAM_PLANTUML_CLASSPATH} says. */
final class PlantUml implements Drawer {

    private final String tag;

    /** @param tag what follows {@code @start}, for code that does not have it */
    PlantUml(String tag) {
        this.tag = tag;
    }

    @Override
    public List<String> formats() {
        return List.of("png", "svg", "txt", "atxt", "utxt");
    }

    @Override
    public Map<String, String> options(Source source) {
        Map<String, String> options = new LinkedHashMap<>();
        String limit = source.attr("size-limit");
        options.put("size_limit", limit == null ? "4096" : limit);
        if (source.option("smetana")) {
            options.put("smetana", "true");
        }
        if (source.attr("theme") != null) {
            options.put("theme", source.attr("theme"));
        }
        return options;
    }

    /** What it includes is not here, so a change in an included file is not noticed. */
    @Override
    public String prepare(Source source, String code) {
        return code.contains("@start") && code.contains("@end") ? code : "@start" + tag + "\n" + code + "\n@end" + tag;
    }

    @Override
    public byte[] draw(Source source, String code, String format) throws IOException {
        Map<String, String> options = options(source);
        List<String> command = new ArrayList<>();
        String classpath = Disk.env("DIAGRAM_PLANTUML_CLASSPATH");
        if (source.command("plantuml", "plantuml") == null && classpath != null) {
            command.add(source.requiredCommand("java", "java"));
            command.addAll(List.of("-Djava.awt.headless=true", "-cp", classpath, "net.sourceforge.plantuml.Run"));
        } else {
            command.add(source.requiredCommand("plantuml", "plantuml"));
        }
        command.addAll(List.of("-pipe", "-charset", "UTF-8", "-t" + (format.equals("atxt") ? "txt" : format.equals("txt")
                ? "utxt" : format)));
        if (options.containsKey("theme")) {
            command.addAll(List.of("-theme", options.get("theme")));
        }
        String config = source.documentAttr("plantumlconfig");
        config = config == null ? source.attr("config") : config;
        if (config != null) {
            command.addAll(List.of("-config", Disk.resolve(source.baseDir(), config)));
        }
        String dot = source.command("dot", "graphvizdot", "dot");
        if (options.containsKey("smetana") || dot == null) {
            command.add("-Playout=smetana");
        } else {
            command.addAll(List.of("-graphvizdot", dot));
        }
        Map<String, String> env = new LinkedHashMap<>();
        env.put("PLANTUML_LIMIT_SIZE", options.get("size_limit"));
        if (source.attr("includedir") != null) {
            env.put("JAVA_TOOL_OPTIONS", "-Dplantuml.include.path=" + Disk.resolve(source.baseDir(), source.attr("includedir")));
        }
        Disk.Result result = Disk.run(command, source.baseDir(), env, Disk.utf8(code));
        if (result.status() != 0) {
            throw new IOException("PlantUML image generation failed: " + result.messages().strip());
        }
        return result.out();
    }
}
