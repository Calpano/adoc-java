package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.asg.UnsupportedAsgNodeException;
import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.Processor;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Every invariant we can state about a document, checked against every {@code .adoc} file we can
 * find.
 *
 * <p>The thirteen TCK fixtures say what a conforming graph looks like for thirteen documents. They
 * say nothing about the tenth thousand line of somebody's real notes, and that is where an
 * implementation actually breaks. This factory takes the opposite approach: no expected output at
 * all, only properties that must hold for <em>any</em> input, so the corpus can be any pile of
 * AsciiDoc and still be a test.
 *
 * <p>The properties, per file:
 *
 * <ol>
 *   <li><b>Round-trip.</b> {@code render(parse(s)) == s}, byte for byte. {@link RoundTripTest}
 *       states it for this repository; here it holds for whatever corpus is pointed at.
 *   <li><b>Idempotence.</b> Parsing and rendering a second time changes nothing more. A parser
 *       that round-trips but is not idempotent has a state bug that the first pass happens to
 *       hide.
 *   <li><b>Refusal is deliberate.</b> The projection is allowed to refuse a node it has no ASG
 *       shape for, and that refusal must be an {@link UnsupportedAsgNodeException} carrying a
 *       reason — never a {@code NullPointerException}, an index out of bounds, or a stack
 *       overflow. "Fail loudly" is only a design if the failure is the designed one.
 *   <li><b>Schema conformance.</b> Every graph that <em>is</em> produced validates against the
 *       normative {@code asg/schema.json}. {@link AsgSchemaTest} does this for one document per
 *       node shape; doing it for the corpus is the same check with real combinations.
 *   <li><b>Meaning survives a re-render.</b> {@code asg(parse(s))} equals
 *       {@code asg(parse(render(parse(s))))}. Round-trip says the bytes come back; this says the
 *       <em>meaning</em> does, which is the property a formatter would depend on.
 *   <li><b>Locations are honest.</b> Every range is 1-based and non-descending, and no range
 *       points past the end of the source. See {@link LocationSpecTest} for the finer rules.
 *   <li><b>HTML never throws.</b> The converter has no licence to refuse anything: unlike the ASG
 *       it is ours, so every document must render.
 * </ol>
 *
 * <p>The corpus defaults to this repository, which includes the specification's own 347 pages
 * under {@code upstream/}. Point it anywhere with {@code -Dcorpus.root=/path/to/docs}; a
 * directory that does not exist yields one skipped test rather than a failure.
 */
class CorpusTest {

    /** Files above this size are skipped: a corpus should not turn the build into a benchmark. */
    private static final long MAX_BYTES = 2_000_000;

    /** How long the schema validator gets per document before it is abandoned. */
    private static final long SCHEMA_BUDGET_MS =
            Long.getLong("corpus.schema.budget.ms", 5_000);

    /** How many documents may be abandoned before the check counts as broken rather than slow. */
    private static final int MAX_ABANDONED = Integer.getInteger("corpus.schema.maxAbandoned", 25);

    /**
     * Whether the anonymized documents are validated against the schema too. Off by default: the validator takes
     * minutes over the 2,200 of them, and the documents of this repository already cover every node shape.
     */
    private static final boolean ANONYMIZED_SCHEMA = Boolean.getBoolean("corpus.anon.schema");

    private static final java.util.concurrent.atomic.AtomicInteger ABANDONED =
            new java.util.concurrent.atomic.AtomicInteger();

    @TestFactory
    Stream<DynamicTest> everyFileHoldsTheInvariants() throws IOException {
        List<Path> files = corpus();
        if (files.isEmpty()) {
            return Stream.of(DynamicTest.dynamicTest(
                    "corpus is empty - set -Dcorpus.root",
                    () -> org.junit.jupiter.api.Assumptions.assumeTrue(
                            false, "no .adoc files under " + root())));
        }
        return files.stream()
                .map(f -> DynamicTest.dynamicTest(root().relativize(f).toString(),
                        () -> check(f.toString(), Files.readString(f, StandardCharsets.UTF_8), true)));
    }

    /**
     * The same invariants over the anonymized real-world documents, streamed out of their zip; the schema only with
     * {@code -Dcorpus.anon.schema=true}.
     */
    @TestFactory
    Stream<DynamicTest> everyAnonymizedDocumentHoldsTheInvariants() {
        return AnonymizedCorpus.documents()
                .filter(entry -> entry.source().length() <= MAX_BYTES)
                .map(entry -> DynamicTest.dynamicTest(entry.toString(), () -> check(entry.toString(), entry.source(), ANONYMIZED_SCHEMA)));
    }

    private void check(String file, String source, boolean schema) throws IOException {

        Document parsed = Asciidoc.parse(source, file);
        String rendered = AdocWriter.render(parsed);
        assertThat(rendered).as("render(parse(s)) == s").isEqualTo(source);

        Document reparsed = Asciidoc.parse(rendered, file);
        assertThat(AdocWriter.render(reparsed)).as("parse and render are idempotent").isEqualTo(rendered);

        assertLocationsAreHonest(parsed, source);

        HtmlConverter.page(parsed); // must not throw

        JsonNode asg = projectOrRefuse(parsed, file);
        if (asg == null) {
            return; // deliberately refused; nothing further to say about a graph we did not build
        }
        if (schema) {
            validateWithinBudget(asg, file);
        }

        JsonNode afterRender = projectOrRefuse(reparsed, file);
        assertThat(afterRender).as("the graph survives a re-render unchanged").isEqualTo(asg);
    }

    /**
     * Validates the graph against the normative schema, but not for longer than the budget.
     *
     * <p>Some real documents send {@code json-schema-validator} into work that does not finish in
     * any useful time -- a thread dump lands in {@code JsonNodePath.getNameCount} thousands of
     * frames deep -- and an interrupt does not stop it, because the library never checks. So the
     * validation runs on a daemon thread that is abandoned when the budget runs out: the JVM can
     * still exit, and one pathological document cannot stall an entire corpus run.
     *
     * <p>A handful of abandoned files is a fact about the validator. Many of them would mean this
     * check has quietly stopped checking anything, so past a threshold the run fails instead.
     */
    private void validateWithinBudget(JsonNode asg, String file) throws IOException {
        java.util.concurrent.FutureTask<IOException> task = new java.util.concurrent.FutureTask<>(() -> {
            try {
                AsgExtSchemaTest.assertValidMerged(asg, file);
                return null;
            } catch (IOException e) {
                return e;
            }
        });
        Thread worker = new Thread(task, "schema-validate");
        worker.setDaemon(true);
        worker.start();
        try {
            IOException failure = task.get(SCHEMA_BUDGET_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (failure != null) {
                throw failure;
            }
        } catch (java.util.concurrent.TimeoutException abandoned) {
            int n = ABANDONED.incrementAndGet();
            assertThat(n)
                    .as("the schema validator gave up on more than %d documents; the check is no "
                            + "longer checking anything", MAX_ABANDONED)
                    .isLessThanOrEqualTo(MAX_ABANDONED);
            System.err.println("schema validation abandoned after " + SCHEMA_BUDGET_MS + "ms: " + file);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof AssertionError assertion) {
                throw assertion;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    /** The graph, or {@code null} when the projection deliberately refused to build one. */
    private JsonNode projectOrRefuse(Document document, String file) {
        try {
            return AsgProjection.document(
                    Processor.run(document, Processor.Options.defaults()).document(), true);
        } catch (UnsupportedAsgNodeException deliberate) {
            assertThat(deliberate.getMessage())
                    .as("a refusal has to say what it refused and why")
                    .isNotBlank();
            return null;
        } catch (RuntimeException | StackOverflowError crash) {
            return fail("%s: the projection crashed instead of refusing: %s"
                    .formatted(file, crash), crash);
        }
    }

    /**
     * Locations are 1-based, do not run backwards and do not point past the source. The rules that
     * are specific to the specification -- what the end column of a delimited block is, what
     * happens to included content -- are in {@link LocationSpecTest}; these are the ones that must
     * hold for anything at all.
     */
    private void assertLocationsAreHonest(Document document, String source) {
        int lines = (int) source.lines().count();
        JsonNode graph;
        try {
            graph = AsgProjection.document(
                    Processor.run(document, Processor.Options.defaults()).document(), true);
        } catch (RuntimeException | StackOverflowError refused) {
            return; // no graph, no locations to check; projectOrRefuse judges the refusal itself
        }
        walkLocations(graph, loc -> {
            // A boundary that names a file is measured against an included file, whose length
            // this document knows nothing about. Everything else here still has to hold.
            boolean included = loc.get(0).has("file") || loc.get(1).has("file");
            int startLine = loc.get(0).get("line").asInt();
            int startCol = loc.get(0).get("col").asInt();
            int endLine = loc.get(1).get("line").asInt();
            int endCol = loc.get(1).get("col").asInt();
            assertThat(startLine).as("start line is 1-based").isGreaterThanOrEqualTo(1);
            assertThat(startCol).as("start column is 1-based").isGreaterThanOrEqualTo(1);
            assertThat(endLine).as("a range does not run backwards").isGreaterThanOrEqualTo(startLine);
            if (endLine == startLine) {
                assertThat(endCol)
                        .as("a single-line range does not run backwards")
                        .isGreaterThanOrEqualTo(startCol - 1); // an empty range is allowed
            }
            if (!included) {
                assertThat(endLine)
                        .as("a range does not point past the last line (%d)", lines)
                        .isLessThanOrEqualTo(Math.max(lines, 1));
            }
        });
    }

    private void walkLocations(JsonNode node, java.util.function.Consumer<JsonNode> onLocation) {
        if (node.isObject()) {
            JsonNode loc = node.get("location");
            if (loc != null && loc.isArray() && loc.size() == 2) {
                onLocation.accept(loc);
            }
        }
        for (JsonNode child : node) {
            walkLocations(child, onLocation);
        }
    }

    static Path root() {
        return Path.of(System.getProperty("corpus.root", "..")).toAbsolutePath().normalize();
    }

    static List<Path> corpus() throws IOException {
        Path root = root();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".adoc"))
                    .filter(p -> !p.toString().contains("/target/"))
                    .filter(p -> !p.toString().contains("/node_modules/"))
                    .filter(p -> !p.toString().contains("/.git/"))
                    .filter(p -> size(p) <= MAX_BYTES)
                    .sorted()
                    .forEach(files::add);
        }
        return files;
    }

    private static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
    }
}
