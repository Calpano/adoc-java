package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * How far our HTML is Asciidoctor's, over the documents of Asciidoctor's own test suite.
 *
 * <p>{@code scripts/sync-asciidoctor.sh} makes the corpus. {@code main} is the version we track,
 * {@code release} the reference, and we can be either. What does not match yet is listed in
 * {@code asciidoctor/known-failures-*.txt}, and that list must be exact: a case that starts to fail
 * is a regression, and one that starts to pass has to be taken off. Run with
 * {@code -Dcorpus.update=true} to take passing cases off; a list never grows that way.
 *
 * <p>{@code target/asciidoctor-scoreboard-*.txt} says where we stand. "Same text" there ignores all
 * markup, and is a hint about what is missing rather than a claim of compatibility.
 */
class AsciidoctorCorpusTest {

    private static final Path UPSTREAM = Path.of("..", "upstream", "asciidoctor");
    private static final Path KNOWN = Path.of("src", "test", "resources", "asciidoctor");
    private static final boolean UPDATE = Boolean.getBoolean("corpus.update");

    /** A directory to write what differs to, for a look at it. */
    private static final String DUMP = System.getProperty("corpus.dump");

    private static final Map<String, Asciidoctor.Version> VERSIONS = Map.of(
            "main", Asciidoctor.Version.MAIN,
            "release", Asciidoctor.Version.V2_0,
            "manpage-main", Asciidoctor.Version.MAIN,
            "manpage-release", Asciidoctor.Version.V2_0,
            "docbook-main", Asciidoctor.Version.MAIN,
            "docbook-release", Asciidoctor.Version.V2_0,
            "next", Asciidoctor.Version.NEXT);

    private record Case(String key, String source, JsonNode options, String dir, String expected,
            List<String> expectedLog) {}

    private static final String HOME = System.getProperty("user.home");

    /** The corpus was rendered by a user whose home is here. */
    @BeforeAll
    static void sameHome() {
        System.setProperty("user.home", "/home/user");
    }

    @AfterAll
    static void ownHome() {
        System.setProperty("user.home", HOME);
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "release", "docbook-main", "docbook-release", "manpage-main", "manpage-release"})
    void matchesAsciidoctor(String version) throws IOException {
        List<Case> cases = cases(version);
        assertThat(cases).as("the corpus is not silently empty").hasSizeGreaterThan(2000);

        TreeSet<String> failing = new TreeSet<>();
        List<String> crashed = new ArrayList<>();
        Map<String, int[]> board = new TreeMap<>();
        for (Case c : cases) {
            String ours;
            try {
                ours = convert(c, version);
            } catch (RuntimeException | StackOverflowError broken) {
                ours = "";
                crashed.add(c.key() + ": " + broken);
            }
            int[] row = board.computeIfAbsent(c.key().split("/", 2)[0], k -> new int[3]);
            row[0]++;
            if (DUMP != null) {
                dump(version, c, ours);
            }
            if (ours.strip().equals(c.expected().strip())) {
                row[1]++;
            } else {
                failing.add(c.key());
            }
            if (text(ours).equals(text(c.expected()))) {
                row[2]++;
            }
        }
        Files.writeString(Path.of("target", "asciidoctor-scoreboard-" + version + ".txt"), print(board));
        assertThat(crashed).as("no input may crash us").isEmpty();

        Path file = KNOWN.resolve("known-failures-" + version + ".txt");
        TreeSet<String> known =
                Files.isRegularFile(file) ? new TreeSet<>(Files.readAllLines(file)) : failing;
        if (UPDATE) {
            TreeSet<String> left = new TreeSet<>(known);
            left.retainAll(failing);
            Files.createDirectories(KNOWN);
            Files.writeString(file, left.isEmpty() ? "" : String.join("\n", left) + "\n");
            known = left;
        }
        TreeSet<String> regressed = new TreeSet<>(failing);
        regressed.removeAll(known);
        TreeSet<String> fixed = new TreeSet<>(known);
        fixed.removeAll(failing);
        assertThat(regressed).as("matched %s before, and no longer do", version).isEmpty();
        assertThat(fixed).as("match %s now: run with -Dcorpus.update=true", version).isEmpty();
    }

    private static void dump(String version, Case c, String ours) throws IOException {
        if (ours.strip().equals(c.expected().strip())) {
            return;
        }
        Path dir = Files.createDirectories(Path.of(DUMP, version));
        String name = c.key().replace('/', '~');
        Files.writeString(
                dir.resolve(name.length() > 200 ? name.substring(0, 200) : name),
                c.source() + "\n=== " + c.options() + "\n--- theirs\n" + c.expected().strip() + "\n--- ours\n"
                        + ours.strip() + "\n");
    }

    private static List<Case> cases(String version) throws IOException {
        List<Case> cases = new ArrayList<>();
        ObjectMapper mapper = new ObjectMapper();
        List<Path> files;
        try (Stream<Path> list = Files.list(UPSTREAM.resolve("corpus"))) {
            files = list.sorted().toList();
        }
        for (Path file : files) {
            String group = file.getFileName().toString().replace(".json", "");
            for (JsonNode node : mapper.readTree(file.toFile())) {
                String format = version.contains("-") ? version.substring(0, version.indexOf('-')) : "main";
                JsonNode html = node.has(version) ? node.get(version) : node.path(format);
                if (html.isArray()) {
                    cases.add(new Case(
                            group + "/" + node.get("name").asString(),
                            lines(node.get("source")),
                            node.path("options"),
                            node.path("dir").asString("."),
                            lines(html),
                            log(node, version)));
                }
            }
        }
        return cases;
    }

    private static List<String> log(JsonNode node, String version) {
        JsonNode log = node.path("main-log");
        for (String name : List.of(version.substring(version.indexOf('-') + 1), version)) {
            log = node.has(name + "-log") ? node.get(name + "-log") : log;
        }
        List<String> messages = new ArrayList<>();
        log.forEach(message -> messages.add(message.asString()));
        return messages;
    }

    /** What Asciidoctor has to say about the same documents, at every level and in the same order. */
    @ParameterizedTest
    @ValueSource(strings = {"main", "release", "docbook-main", "docbook-release", "manpage-main", "manpage-release"})
    void saysWhatAsciidoctorSays(String version) throws IOException {
        String base = UPSTREAM.toAbsolutePath().normalize().toString();
        Map<String, List<String>> theirs = new TreeMap<>();
        Map<String, List<String>> ours = new TreeMap<>();
        for (Case c : cases(version)) {
            List<String> log = new ArrayList<>();
            convert(c, version, message -> log.add(message.toString().replace(base, "{base}")));
            if (!log.isEmpty()) {
                ours.put(c.key(), log);
            }
            if (!c.expectedLog().isEmpty()) {
                theirs.put(c.key(), c.expectedLog());
            }
        }
        assertThat(theirs).as("the corpus is not silently empty").hasSizeGreaterThan(100);
        assertThat(ours).isEqualTo(theirs);
    }

    /** The agreed changes touch few documents; what else they change would be an accident. */
    @Test
    void nextDiffersOnlyWhereAgreed() throws IOException {
        TreeSet<String> different = new TreeSet<>();
        for (Case c : cases("main")) {
            if (!convert(c, "next").strip().equals(c.expected().strip())) {
                different.add(c.key());
            }
        }
        assertThat(different).containsExactlyElementsOf(Files.readAllLines(KNOWN.resolve("next-differs.txt")));
    }

    private static String convert(Case c, String version) {
        return convert(c, version, null);
    }

    private static String convert(Case c, String version, Consumer<Asciidoctor.Message> log) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        // What the corpus was rendered with: a fixed home, and no stylesheet inside the page.
        boolean page = c.options().path("standalone").asBoolean(false)
                || c.options().path("header_footer").asBoolean(false);
        boolean linkcss = false;
        for (Map.Entry<String, JsonNode> entry : c.options().path("attributes").properties()) {
            linkcss |= entry.getKey().startsWith("linkcss");
            JsonNode value = entry.getValue();
            attributes.put(
                    entry.getKey(),
                    value.isNull() ? null
                            : value.isBoolean() ? (Object) value.asBoolean()
                                    : value.isInt() ? (Object) value.asInt() : value.asString());
        }
        if (page && !linkcss) {
            attributes.put("linkcss", "");
        }
        JsonNode doctype = c.options().path("doctype");
        JsonNode backend = c.options().path("backend");
        return Asciidoctor.convert(
                c.source(),
                Asciidoctor.Options.defaults()
                        .withAttributes(attributes)
                        .withSafeLevel(c.options().path("safe").asInt(Asciidoctor.SafeMode.SECURE.level()))
                        .withStandalone(page)
                        .withBaseDir(UPSTREAM.resolve(c.dir()))
                        .withDoctype(doctype.isMissingNode() ? null : doctype.asString())
                        .withBackend(version.startsWith("docbook")
                                ? "docbook5" : version.startsWith("manpage") ? "manpage" : backend.isMissingNode() ? null : backend.asString())
                        .withNow(Instant.EPOCH)
                        .withVersion(VERSIONS.get(version))
                        .withLog(log));
    }

    private static String text(String html) {
        return html.replaceAll("(?s)<(style|script)\\b.*?</\\1>", " ")
                .replaceAll("(?s)<[^>]*>", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static String lines(JsonNode array) {
        List<String> lines = new ArrayList<>();
        array.forEach(line -> lines.add(line.asString()));
        return String.join("\n", lines);
    }

    private static String print(Map<String, int[]> board) {
        StringBuilder out = new StringBuilder(
                String.format("%-28s %6s %10s %10s%n", "group", "cases", "identical", "same text"));
        int[] sum = new int[3];
        board.forEach((group, row) -> {
            out.append(String.format("%-28s %6d %10d %10d%n", group, row[0], row[1], row[2]));
            for (int i = 0; i < 3; i++) {
                sum[i] += row[i];
            }
        });
        out.append(String.format("%-28s %6d %10d %10d%n", "TOTAL", sum[0], sum[1], sum[2]));
        return out.toString();
    }
}
