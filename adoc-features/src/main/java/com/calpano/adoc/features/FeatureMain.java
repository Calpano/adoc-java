package com.calpano.adoc.features;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Measures files, or all {@code .adoc} files below directories.
 *
 * <pre>
 * java -jar adoc-features.jar [--json] [--from LIST] PATH...
 * </pre>
 *
 * Without {@code --json} it prints each file with the features it uses. With it, it prints the sums: for each
 * feature, how often it occurs and in how many files. {@code --from} reads paths from a file, one per line.
 */
public final class FeatureMain {

    private FeatureMain() {}

    public static void main(String[] args) throws IOException {
        boolean json = false;
        List<Path> files = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--json")) {
                json = true;
            } else if (args[i].equals("--from")) {
                Files.readAllLines(Path.of(args[++i])).stream().filter(it -> !it.isBlank()).forEach(paths::add);
            } else {
                paths.add(args[i]);
            }
        }
        for (String arg : paths) {
            {
                Path path = Path.of(arg);
                if (Files.isDirectory(path)) {
                    try (Stream<Path> walk = Files.walk(path)) {
                        walk.filter(it -> it.toString().endsWith(".adoc") && Files.isRegularFile(it)).sorted()
                                .forEach(files::add);
                    }
                } else {
                    files.add(path);
                }
            }
        }
        Map<String, int[]> sums = new LinkedHashMap<>();
        FeatureScan.FEATURES.forEach(it -> sums.put(it, new int[2]));
        List<String> unreadable = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Path file : files) {
            String source;
            try {
                source = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                unreadable.add(file.toString());
                continue;
            }
            Map<String, Integer> found = FeatureScan.scan(source, file.toAbsolutePath().getParent());
            if (found.remove(FeatureScan.FAILED) != null) {
                failed.add(file.toString());
            }
            found.forEach((id, n) -> {
                sums.get(id)[0] += n;
                sums.get(id)[1]++;
            });
            if (!json) {
                System.out.println(file + "\t" + found);
            }
        }
        if (json) {
            StringBuilder out = new StringBuilder("{\"files\":" + files.size() + ",\"unreadable\":" + unreadable.size()
                    + ",\"failed\":" + failed.size() + ",\"features\":[");
            String separator = "";
            for (Map.Entry<String, int[]> entry : sums.entrySet()) {
                out.append(separator).append("\n{\"id\":\"").append(entry.getKey()).append("\",\"count\":")
                        .append(entry.getValue()[0]).append(",\"files\":").append(entry.getValue()[1]).append('}');
                separator = ",";
            }
            System.out.println(out.append("]}"));
            failed.forEach(it -> System.err.println("the engine failed on " + it));
        }
    }
}
