package com.calpano.adoc.features;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Anonymizes sets of files into a directory, and checks that each still uses the features it used.
 *
 * <pre>
 * java ... AnonymizeCorpus OUT_DIR MAPPING_FILE NAME=LIST...
 * </pre>
 *
 * Each {@code NAME=LIST} names a set and a file that lists its paths, one per line. The files of a set are
 * written to {@code OUT_DIR/NAME/0001.adoc}, and so on, in the order of the list. {@code MAPPING_FILE} records which
 * original each one is: keep it out of anything published.
 *
 * <p>Both the original and its anonymized copy are measured from the same empty directory, so that neither gets
 * anything from the files it includes. A file whose features differ is reported, with what it lost and gained; the
 * exit code is 1 if any does.
 */
public final class AnonymizeCorpus {

    private AnonymizeCorpus() {}

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args[0]);
        Path mapping = Path.of(args[1]);
        Path empty = Files.createTempDirectory("anonymize-base");
        List<String> map = new ArrayList<>();
        int differ = 0;
        for (int a = 2; a < args.length; a++) {
            String name = args[a].substring(0, args[a].indexOf('='));
            List<String> paths = Files.readAllLines(Path.of(args[a].substring(name.length() + 1))).stream()
                    .filter(it -> !it.isBlank()).toList();
            Path dir = Files.createDirectories(out.resolve(name));
            int same = 0;
            for (int i = 0; i < paths.size(); i++) {
                Path file = Path.of(paths.get(i));
                if (!Files.isRegularFile(file)) {
                    // A list names files elsewhere on disk, which may have moved since.
                    System.out.println("MISSING\t" + name + "/" + String.format("%04d.adoc", i + 1) + "\t" + file);
                    continue;
                }
                String source = Files.readString(file, StandardCharsets.UTF_8);
                Anonymizer.Result result = Anonymizer.run(source);
                String anonymized = result.text();
                if (result.misplaced() + result.overlapping() > 0) {
                    System.out.println("MODEL\t" + name + "/" + String.format("%04d.adoc", i + 1) + "\t" + file
                            + "\tmisplaced " + result.misplaced() + "\toverlapping " + result.overlapping());
                }
                String target = String.format("%04d.adoc", i + 1);
                Files.writeString(dir.resolve(target), anonymized, StandardCharsets.UTF_8);
                map.add(name + "/" + target + "\t" + file);
                Map<String, Integer> before = FeatureScan.scan(source, empty);
                Map<String, Integer> after = FeatureScan.scan(anonymized, empty);
                if (before.keySet().equals(after.keySet())) {
                    same++;
                } else {
                    differ++;
                    TreeSet<String> lost = new TreeSet<>(before.keySet());
                    lost.removeAll(after.keySet());
                    TreeSet<String> gained = new TreeSet<>(after.keySet());
                    gained.removeAll(before.keySet());
                    System.out.println("DIFFERS\t" + name + "/" + target + "\t" + file + "\tlost " + lost
                            + "\tgained " + gained);
                }
            }
            System.out.println(name + ": " + paths.size() + " files, " + same + " with the same features");
        }
        Files.write(mapping, map, StandardCharsets.UTF_8);
        System.exit(differ == 0 ? 0 : 1);
    }
}
