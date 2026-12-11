package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.IncludeResolver;
import com.calpano.adoc.parser.Processor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Validates what we emit against the <em>normative</em> ASG schema.
 *
 * <p>The TCK fixtures only pin down the thirteen documents somebody has written a fixture for.
 * {@code upstream/asciidoc-lang/asg/schema.json} pins down the shape of every node, which is a far
 * stronger statement and the one the risk register asked for: it is what catches a {@code variant}
 * we spell differently from the specification, or a required key we never learned to emit.
 *
 * <p>The corpus below therefore aims for coverage of node <em>shapes</em>, not of syntax. A
 * construct the projection deliberately refuses (a table, a comment, an unresolved include) has no
 * ASG shape at all and so belongs in {@code AsgProjectionTest}, not here.
 */
class AsgSchemaTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path SCHEMA =
            Path.of("..", "upstream", "asciidoc-lang", "asg", "schema.json");

    /**
     * One AsciiDoc source per ASG node shape we claim to produce <em>and</em> the normative schema
     * defines.
     *
     * <p>Subscript and superscript are deliberately absent: the normative variant enum names
     * strong, emphasis, code and mark only, so they are covered by {@code AsgExtSchemaTest}
     * against the merged schema instead. Keeping them out of this list is the point -- it is what
     * shows which shapes need our extension and which do not.
     */
    private static final List<String> CORPUS =
            List.of(
                    "= Document Title\n:icons: font\n\nbody\n",
                    "== Section\n\nparagraph\n\n=== Nested\n\ndeeper\n",
                    "[discrete]\n== Discrete\n",
                    "* water\n* milk\n",
                    ". first\n. second\n",
                    "term:: description\n",
                    "term:: description\n+\nattached paragraph\n",
                    "'''\n\n<<<\n",
                    "image::cat.png[A cat]\n",
                    "toc::[]\n",
                    "----\nliteral source\n----\n",
                    "....\nliteral\n....\n",
                    "++++\npassthrough\n++++\n",
                    "====\nexample\n====\n",
                    "****\nsidebar\n\n* list\n****\n",
                    "____\nquote\n____\n",
                    "--\nopen\n--\n",
                    "[#id.role%option]\n.Title\nparagraph with metadata\n",
                    "*strong* _emphasis_ `code` #mark#\n",
                    "**un**constrained __emphasis__ ``code`` ##mark##\n",
                    "See <<target>> and <<target,the text>>.\n",
                    "See xref:target[] and xref:target[the text].\n",
                    "A \\*escaped* and a +passthrough+ and {attribute-ref}.\n",
                    "A line +\nbroken hard.\n");

    @TestFactory
    Stream<DynamicTest> everyNodeWeEmitValidatesAgainstTheSchema() throws IOException {
        JsonSchema schema = schema();
        Stream<DynamicTest> corpus =
                CORPUS.stream()
                        .map(
                                source ->
                                        DynamicTest.dynamicTest(
                                                oneLine(source),
                                                () ->
                                                        validate(
                                                                schema,
                                                                AsgProjection.document(
                                                                        Asciidoc.parse(source), true))));
        Stream<DynamicTest> fixtures =
                TckFixtureTest.discover().stream()
                        .filter(f -> !f.isInline())
                        .map(
                                f ->
                                        DynamicTest.dynamicTest(
                                                "TCK " + f.id(),
                                                () -> {
                                                    String source =
                                                            Files.readString(
                                                                    f.input(), StandardCharsets.UTF_8);
                                                    validate(
                                                            schema,
                                                            AsgProjection.document(
                                                                    Asciidoc.parse(source), true));
                                                }));
        return Stream.concat(corpus, fixtures);
    }

    /** What the processing phase resolves a document down to must be a legal graph as well. */
    private static final List<String> RESOLVED_CORPUS =
            List.of(
                    "= Title\n:product: Widget\n\n// a comment\n\nThe {product}.\n\n:late: yes\n",
                    ":flag:\n\nifdef::flag[]\nkept\nendif::[]\n\nifndef::flag[]\ndropped\nendif::[]\n",
                    ":n: 3\n\nifeval::[{n} >= 3]\nkept\nendif::[]\n",
                    "include::part.adoc[]\n\nafter the include\n",
                    "[[anchor]]\n== Target\n\nSee <<anchor>> and https://example.org[the site].\n",
                    "////\na comment block\n////\n\nbody\n");

    @TestFactory
    Stream<DynamicTest> resolvedDocumentsValidateToo() throws IOException {
        JsonSchema schema = schema();
        return RESOLVED_CORPUS.stream()
                .map(
                        source ->
                                DynamicTest.dynamicTest(
                                        "resolved: " + oneLine(source),
                                        () -> validate(schema, resolve(source))));
    }

    private static JsonNode resolve(String source) {
        Processor.Result result =
                Processor.run(
                        Asciidoc.parse(source),
                        new Processor.Options(
                                Map.of(),
                                IncludeResolver.of(Map.of("part.adoc", "included content\n"))));
        assertThat(result.warnings()).isEmpty();
        return AsgProjection.document(result.document(), true);
    }

    /** The sample the specification itself ships, as a check on the validator and the schema. */
    @org.junit.jupiter.api.Test
    void theSpecSampleValidates() throws IOException {
        validate(schema(), specSample("sample-1.json"));
    }

    /**
     * {@code sample-3} carries an unknown property, and upstream's own test expects the schema to
     * reject it. If this ever passes, the schema stopped being strict and our own conformance
     * claim would be worth less.
     */
    @org.junit.jupiter.api.Test
    void theSchemaRejectsAnUnknownProperty() throws IOException {
        assertThat(schema().validate(specSample("sample-3.json"))).isNotEmpty();
    }

    /**
     * An upstream inconsistency, pinned here so that it is noticed when it is fixed.
     *
     * <p>{@code spec/outline.adoc} says a soft-unset attribute is reported as {@code false} and a
     * hard-unset one as {@code null}, and {@code sample-2} — which upstream's own schema test
     * asserts is <em>valid</em> — does exactly that. The vendored {@code schema.json} allows only
     * a string or {@code null}, so the sample does not validate against it.
     *
     * <p>We follow the schema, because the schema is what the TCK is written against: an unset
     * attribute is left out of the map entirely. Revisit when the two agree; see
     * {@code docs/asg.adoc#unset-attributes}.
     */
    @org.junit.jupiter.api.Test
    void theSchemaAndTheOutlineDisagreeAboutUnsetAttributes() throws IOException {
        assertThat(schema().validate(specSample("sample-2.json")))
                .anySatisfy(
                        error ->
                                assertThat(error.toString()).contains("unset-attribute"));
    }

    private static JsonNode specSample(String name) throws IOException {
        Path sample = SCHEMA.resolveSibling(Path.of("test", "fixtures", name));
        Assumptions.assumeTrue(Files.isRegularFile(sample), "the spec samples are not vendored");
        return MAPPER.readTree(Files.readString(sample, StandardCharsets.UTF_8));
    }

    /**
     * Validates one graph against the normative schema, for callers outside this class.
     *
     * <p>{@link CorpusTest} runs it over every document it can parse, which is the same check as
     * the hand-written corpus above but with combinations nobody thought to write down. The schema
     * is parsed once and shared, because a corpus run does this thousands of times.
     */
    static void assertValid(JsonNode asg, String what) throws IOException {
        Set<ValidationMessage> errors = sharedSchema().validate(asg);
        assertThat(errors)
                .withFailMessage(
                        () ->
                                what
                                        + " does not validate against the normative ASG schema:\n"
                                        + errors)
                .isEmpty();
    }

    private static JsonSchema shared;

    private static synchronized JsonSchema sharedSchema() throws IOException {
        if (shared == null) {
            shared = schema();
        }
        return shared;
    }

    private static void validate(JsonSchema schema, JsonNode asg) {
        Set<ValidationMessage> errors = schema.validate(asg);
        assertThat(errors)
                .withFailMessage(
                        () ->
                                "does not validate against the normative ASG schema:\n"
                                        + errors
                                        + "\n"
                                        + asg.toPrettyString())
                .isEmpty();
    }

    private static JsonSchema schema() throws IOException {
        Assumptions.assumeTrue(
                Files.isRegularFile(SCHEMA), "the ASG schema is not vendored under upstream/");
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(MAPPER.readTree(Files.readString(SCHEMA, StandardCharsets.UTF_8)));
    }

    private static String oneLine(String source) {
        return source.strip().replace("\n", " \\n ");
    }
}
