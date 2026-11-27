package com.calpano.adoc.portabletext;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.PortableText;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * AsciiDoc to Portable Text, to AsciiDoc, and to Portable Text again: the two are the same JSON, byte for byte.
 *
 * <p>Real documents are read with {@code -Droundtrip.real=DIR}, or a file that lists one path per line.
 * {@code -Droundtrip.dump=DIR} writes all that differ there.
 */
class RoundTripTest {

    private static final Set<String> SKIPPED = Set.of(
            "node_modules", "target", ".git", ".claude", "upstream", "vendor", "dist", "build", "_site");
    private static final Pattern EXAMPLE = Pattern.compile("(?m)^\\[source,asciidoc]\\n------\\n((?:.*\\n)*?)------\\n");

    /** The JSON of the first reading, and of the reading of what was written for it; equal when all is well. */
    record Trip(String first, String adoc, String second) {
        boolean same() {
            return first.equals(second);
        }
    }

    static Trip trip(String source) {
        List<Node> nodes = read(source);
        String adoc = PortableTextToAdoc.convert(nodes);
        return new Trip(numbered(nodes), adoc, numbered(read(adoc)));
    }

    private static List<Node> read(String adoc) {
        return AdocToPortableText.convert(adoc, AdocToPortableText.Options.defaults().withKeys(Keys.counting()));
    }

    /**
     * The JSON, with keys named {@code n0}, {@code n1}, ... in the order in which they appear.
     *
     * <p>Keys are names that only have to be unique, and reading AsciiDoc makes new ones; an object that is written
     * as JSON keeps the one it had, so the same content can have other names. The marks of a block that name one of
     * its {@code markDefs} are renamed with it, to {@code m0}, {@code m1}, ... in the order of the definitions.
     */
    static String numbered(List<Node> nodes) {
        return Json.write(rename(Json.parse(PortableText.write(nodes)), new int[1], Map.of()));
    }

    /** @param marks the new names of the {@code markDefs} of the block that this is in */
    private static Object rename(Object json, int[] next, Map<String, String> marks) {
        if (json instanceof List<?> list) {
            return list.stream().map(it -> rename(it, next, marks)).toList();
        }
        if (!(json instanceof Map<?, ?> map)) {
            return json;
        }
        Map<String, String> inner = marks;
        if (map.get("markDefs") instanceof List<?> definitions && !definitions.isEmpty()) {
            inner = new LinkedHashMap<>();
            for (Object definition : definitions) {
                if (definition instanceof Map<?, ?> it && it.get("_key") instanceof String key) {
                    inner.putIfAbsent(key, "m" + inner.size());
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = (String) entry.getKey();
            Object value = entry.getValue();
            if ("_key".equals(name)) {
                result.put(name, "n" + next[0]++);
            } else if ("marks".equals(name) && value instanceof List<?> list) {
                Map<String, String> names = inner;
                result.put(name, list.stream().map(it -> names.getOrDefault(it, String.valueOf(it))).toList());
            } else if ("markDefs".equals(name) && value instanceof List<?> definitions) {
                Map<String, String> names = inner;
                result.put(name, definitions.stream().map(it -> it instanceof Map<?, ?> definition
                        ? withKey(rename(definition, next, names), names.get(definition.get("_key"))) : it).toList());
            } else {
                result.put(name, rename(value, next, inner));
            }
        }
        return result;
    }

    private static Object withKey(Object definition, String key) {
        @SuppressWarnings("unchecked")
        Map<String, Object> it = (Map<String, Object>) definition;
        it.put("_key", key);
        return it;
    }

    /** Runs each, and says which do not come back byte for byte. */
    private static List<String> differing(String what, Map<String, String> sources) {
        List<String> bad = new ArrayList<>();
        sources.forEach((name, source) -> {
            Trip trip;
            try {
                trip = trip(source);
            } catch (RuntimeException | StackOverflowError e) {
                bad.add(name + ": " + e);
                return;
            }
            if (!trip.same()) {
                bad.add(name + "\n" + source + "\n--- written\n" + trip.adoc() + "\n--- " + firstDifference(trip.first(), trip.second()));
            }
        });
        System.out.println("round trip, " + what + ": " + sources.size() + " documents, " + bad.size() + " differ");
        String dump = System.getProperty("roundtrip.dump");
        if (dump != null && !bad.isEmpty()) {
            try {
                Files.writeString(Path.of(dump, what.replace(' ', '-') + ".txt"), String.join("\n=======\n", bad));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return bad;
    }

    /** Where the two begin to differ, with a little around it. */
    static String firstDifference(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        int from = Math.max(0, i - 80);
        return "at " + i + "\n" + a.substring(from, Math.min(a.length(), i + 120)) + "\n"
                + b.substring(from, Math.min(b.length(), i + 120));
    }

    private static List<String> shown(List<String> bad) {
        return bad.stream().limit(Integer.getInteger("roundtrip.show", 3)).toList();
    }

    @Test
    @DisplayName("formatting that overlaps comes back with its marks in the same order")
    void overlapping() {
        Map<String, String> sources = new LinkedHashMap<>();
        for (String source : List.of("`_n_G` to line `_n_`, x", "[line-through]#*Fix it.*# *Done.*",
                "link:io/README.adoc[`kbase.io`]`.Tr`", "`x^2^` and ^`y`^ and ~a *b*~ c*", "`*b*`", "*`b`*")) {
            sources.put(source, source);
        }
        assertThat(differing("overlapping", sources)).isEmpty();
    }

    @Test
    @DisplayName("Asciidoctor's own tests come back byte for byte")
    void corpus() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        List<String> all = CorpusTest.sources();
        for (int i = 0; i < all.size(); i++) {
            sources.put("corpus " + i, all.get(i));
        }
        assertThat(shown(differing("corpus", sources))).isEmpty();
    }

    @Test
    @DisplayName("the examples of docs/adoc-features.adoc come back byte for byte")
    void features() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        Matcher matcher = EXAMPLE.matcher(Files.readString(Path.of("..", "docs", "adoc-features.adoc")));
        while (matcher.find()) {
            // Directives are escaped in the list, so that they are shown rather than run.
            sources.put("example " + sources.size(),
                    matcher.group(1).replaceAll("(?m)^\\\\(include|ifdef|ifndef|ifeval|endif)::", "$1::"));
        }
        assertThat(sources).hasSizeGreaterThan(60);
        assertThat(shown(differing("feature examples", sources))).isEmpty();
    }

    @Test
    @DisplayName("made-up AsciiDoc comes back byte for byte")
    void synthetic() {
        long seed = Long.getLong("fuzz.seed", 1);
        int count = Integer.getInteger("fuzz.count", 400);
        Map<String, String> sources = new LinkedHashMap<>();
        for (long s = seed; s < seed + count; s++) {
            // Lines that look like AsciiDoc, and AsciiDoc that is written for made-up Portable Text.
            RandomText text = new RandomText(s);
            Random random = new Random(s);
            StringBuilder lines = new StringBuilder();
            for (int i = random.nextInt(12); i >= 0; i--) {
                lines.append(text.text(true)).append(random.nextInt(3) == 0 ? "\n\n" : "\n");
            }
            sources.put("lines " + s, lines.toString());
            sources.put("written " + s, PortableTextToAdoc.convert(new RandomText(s).nodes(0)));
        }
        assertThat(shown(differing("synthetic", sources))).isEmpty();
    }

    @Test
    @DisplayName("real documents come back byte for byte")
    void real() throws IOException {
        String where = System.getProperty("roundtrip.real");
        Assumptions.assumeTrue(where != null, "-Droundtrip.real=DIR or a list of files");
        Path path = Path.of(where);
        List<Path> files = Files.isDirectory(path) ? adocFiles(path)
                : Files.readAllLines(path).stream().filter(line -> !line.isBlank()).map(Path::of).toList();
        Map<String, String> sources = new LinkedHashMap<>();
        for (Path file : files) {
            try {
                sources.put(file.toString(), Files.readString(file));
            } catch (MalformedInputException e) {
                System.out.println("round trip: not UTF-8, " + file);
            }
        }
        assertThat(shown(differing("real", sources))).isEmpty();
    }

    private static List<Path> adocFiles(Path root) {
        List<Path> files = new ArrayList<>();
        walk(root, files);
        return files.stream().sorted().toList();
    }

    private static void walk(Path dir, List<Path> files) {
        try (Stream<Path> children = Files.list(dir)) {
            for (Path child : children.toList()) {
                if (Files.isSymbolicLink(child)) {
                    continue;
                }
                if (Files.isDirectory(child)) {
                    if (!SKIPPED.contains(child.getFileName().toString())) {
                        walk(child, files);
                    }
                } else if (child.toString().endsWith(".adoc")) {
                    files.add(child);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
