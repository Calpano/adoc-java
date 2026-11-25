package com.calpano.adoc.diagram;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.sourceforge.plantuml.BlockUml;
import net.sourceforge.plantuml.BlockUmlBuilder;
import net.sourceforge.plantuml.FileFormat;
import net.sourceforge.plantuml.FileFormatOption;
import net.sourceforge.plantuml.TitledDiagram;
import net.sourceforge.plantuml.core.Diagram;
import net.sourceforge.plantuml.core.UmlSource;
import net.sourceforge.plantuml.dot.GraphvizRuntimeEnvironment;
import net.sourceforge.plantuml.dot.GraphvizUtils;
import net.sourceforge.plantuml.error.PSystemError;
import net.sourceforge.plantuml.preproc.Defines;
import net.sourceforge.plantuml.security.SFile;

/** Draws with PlantUML, in this process. Lays out with Graphviz where there is one, or else with Smetana. */
final class PlantUml implements Drawer {

    /** PlantUML keeps some of its settings for all threads. */
    private static final Object LOCK = new Object();

    static {
        if (System.getProperty("java.awt.headless") == null) {
            System.setProperty("java.awt.headless", "true");
        }
    }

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

    @Override
    public String prepare(Source source, String code) throws IOException {
        String whole = code.contains("@start") && code.contains("@end")
                ? code
                : "@start" + tag + "\n" + code + "\n@end" + tag;
        String preprocess = source.attr("preprocess");
        if (preprocess != null && !preprocess.equals("true")) {
            return whole;
        }
        List<String> out = new ArrayList<>();
        synchronized (LOCK) {
            try {
                for (Diagram diagram : diagrams(source, whole, config(source), source.baseDir())) {
                    check("preprocessing", diagram);
                    UmlSource lines = diagram.getSource();
                    if (lines != null) {
                        lines.iterator2().forEachRemaining(line -> out.add(line.getString()));
                    }
                }
            } finally {
                System.clearProperty("plantuml.include.path");
            }
        }
        return out.isEmpty() ? "@startuml\n@enduml" : String.join("\n", out);
    }

    private static List<String> config(Source source) throws IOException {
        String given = source.documentAttr("plantumlconfig");
        given = given == null ? source.attr("config") : given;
        return given == null ? List.of() : Files.readAllLines(source.baseDir().resolve(given));
    }

    private static List<Diagram> diagrams(Source source, String code, List<String> config, Path dir) throws IOException {
        String includes = source.attr("includedir");
        if (includes != null) {
            System.setProperty("plantuml.include.path", source.baseDir().resolve(includes).toString());
        }
        List<Diagram> diagrams = new ArrayList<>();
        for (BlockUml block : new BlockUmlBuilder(
                        config,
                        StandardCharsets.UTF_8,
                        Defines.createEmpty(),
                        new StringReader(code),
                        new SFile(dir.toString()),
                        "<input>")
                .getBlockUmls()) {
            diagrams.add(block.getDiagram());
        }
        if (diagrams.isEmpty()) {
            throw new IOException("PlantUML preprocessing failed: No @startuml found");
        }
        return diagrams;
    }

    private static void check(String step, Diagram diagram) throws IOException {
        if (diagram instanceof PSystemError) {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            diagram.exportDiagram(text, 0, new FileFormatOption(FileFormat.UTXT));
            // Later versions say more than what is wrong, above it.
            String all = text.toString(StandardCharsets.UTF_8);
            String reason = all.substring(Math.max(0, all.indexOf("[From ")));
            throw new IOException("PlantUML " + step + " failed: "
                    + reason.lines().map(String::stripTrailing).collect(Collectors.joining("\n")));
        }
    }

    @Override
    public byte[] draw(Source source, String code, String format) throws IOException {
        Map<String, String> options = options(source);
        List<String> config = new ArrayList<>();
        if (options.containsKey("theme")) {
            config.add("!theme " + options.get("theme"));
        }
        String preprocess = source.attr("preprocess");
        boolean prepared = preprocess == null || preprocess.equals("true");
        if (!prepared) {
            config.addAll(config(source));
        }
        Path dot = options.containsKey("smetana") ? null : source.command("dot", "graphvizdot", "dot");
        synchronized (LOCK) {
            GraphvizUtils.setLocalImageLimit(Integer.parseInt(options.get("size_limit")));
            GraphvizRuntimeEnvironment.getInstance().setDotExecutable(dot == null ? null : dot.toString());
            try {
                for (Diagram diagram : diagrams(source, code, config, source.baseDir())) {
                    check("image generation", diagram);
                    if (dot == null && diagram instanceof TitledDiagram titled) {
                        titled.setUseSmetana(true);
                    }
                    if (diagram.getNbImages() > 0) {
                        ByteArrayOutputStream image = new ByteArrayOutputStream();
                        diagram.exportDiagram(image, 0, new FileFormatOption(switch (format) {
                            case "png" -> FileFormat.PNG;
                            case "svg" -> FileFormat.SVG;
                            case "atxt" -> FileFormat.ATXT;
                            default -> FileFormat.UTXT;
                        }));
                        return image.toByteArray();
                    }
                }
                return new byte[0];
            } finally {
                System.clearProperty("plantuml.include.path");
                GraphvizUtils.removeLocalLimitSize();
            }
        }
    }
}
