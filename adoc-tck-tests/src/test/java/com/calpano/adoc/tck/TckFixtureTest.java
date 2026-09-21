package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.Processor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Replays the official TCK fixtures in-process.
 *
 * <p>This is the fast inner loop, not the source of truth: conformance is whatever the official
 * Node harness reports (see {@code run-tck.sh}). The fixtures are a gitignored copy staged by
 * {@code scripts/sync-tck.sh} out of the committed {@code upstream/asciidoc-tck}; when they are
 * absent this factory yields a single skipped test rather than failing, so the build stays green
 * on a machine that has never synced them.
 *
 * <p>Known gaps are listed in {@code official-tck/known-failures.txt} and reported as skipped.
 * That file is a ratchet: a fixture that is not listed may not fail, and a listed fixture that
 * starts passing fails the build until it is removed, so the pass count cannot drop.
 *
 * <p>Discovery follows the documented layout: scan {@code tests/} for {@code *-input.adoc}, strip
 * the suffix for the test name, take the directory path as the category, and pair with the sibling
 * {@code *-output.json}.
 */
class TckFixtureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path TCK_TESTS = Path.of("official-tck", "repository", "tests");
    private static final Path KNOWN_FAILURES_FILE = Path.of("official-tck", "known-failures.txt");

    record Fixture(String category, String name, Path input, Path expected) {
        String id() {
            return category + "/" + name;
        }

        boolean isInline() {
            return category.startsWith("inline");
        }
    }

    @TestFactory
    Stream<DynamicTest> officialFixtures() throws IOException {
        List<Fixture> fixtures = discover();
        if (fixtures.isEmpty()) {
            return Stream.of(
                    DynamicTest.dynamicTest(
                            "official TCK not synced - run scripts/sync-tck.sh",
                            () -> org.junit.jupiter.api.Assumptions.assumeTrue(
                                    false, "no fixtures under " + TCK_TESTS.toAbsolutePath())));
        }
        return fixtures.stream().map(f -> DynamicTest.dynamicTest(f.id(), () -> replay(f)));
    }

    private void replay(Fixture fixture) throws IOException {
        boolean known = knownFailures().contains(fixture.id());
        try {
            compare(fixture);
        } catch (AssertionError mismatch) {
            if (!known) {
                throw mismatch;
            }
            Assumptions.abort("known gap, listed in " + KNOWN_FAILURES_FILE + ": " + fixture.id());
        }
        if (known) {
            fail(fixture.id() + " passes now. Remove it from " + KNOWN_FAILURES_FILE
                    + " so it can never silently regress.");
        }
    }

    private void compare(Fixture fixture) throws IOException {
        String source = Files.readString(fixture.input(), StandardCharsets.UTF_8);
        JsonNode expected = MAPPER.readTree(Files.readString(fixture.expected(), StandardCharsets.UTF_8));
        boolean locations = hasLocations(expected);

        JsonNode actual =
                fixture.isInline()
                        ? AsgProjection.inlines(source, Asciidoc.inlines(source), locations)
                        : AsgProjection.document(resolved(fixture, source), locations);

        // Fixture key order varies, so compare structurally, never by string equality.
        assertThat(actual).isEqualTo(expected);
    }

    /**
     * Parsed and then processed, exactly as the adapter does it: the graph the TCK compares is the
     * resolved document, so the replay has to resolve too or it is testing something else.
     */
    private static com.calpano.adoc.model.Document resolved(Fixture fixture, String source) {
        return Processor.run(
                        Asciidoc.parse(source, fixture.input().toString()),
                        Processor.Options.defaults())
                .document();
    }

    /** The gaps we already know about, by fixture id; blank lines and {@code #} comments ignored. */
    static Set<String> knownFailures() throws IOException {
        if (!Files.isRegularFile(KNOWN_FAILURES_FILE)) {
            return Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String line : Files.readAllLines(KNOWN_FAILURES_FILE, StandardCharsets.UTF_8)) {
            String id = line.strip();
            if (!id.isEmpty() && !id.startsWith("#")) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static boolean hasLocations(JsonNode node) {
        if (node.has("location")) {
            return true;
        }
        for (JsonNode child : node) {
            if (hasLocations(child)) {
                return true;
            }
        }
        return false;
    }

    static List<Fixture> discover() throws IOException {
        if (!Files.isDirectory(TCK_TESTS)) {
            return List.of();
        }
        List<Fixture> fixtures = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(TCK_TESTS)) {
            for (Path input : walk.filter(p -> p.getFileName().toString().endsWith("-input.adoc")).toList()) {
                String fileName = input.getFileName().toString();
                String name = fileName.substring(0, fileName.length() - "-input.adoc".length());
                Path expected = input.resolveSibling(name + "-output.json");
                if (Files.isRegularFile(expected)) {
                    String category = TCK_TESTS.relativize(input.getParent()).toString();
                    fixtures.add(new Fixture(category, name, input, expected));
                }
            }
        }
        fixtures.sort((a, b) -> a.id().compareTo(b.id()));
        return fixtures;
    }
}
