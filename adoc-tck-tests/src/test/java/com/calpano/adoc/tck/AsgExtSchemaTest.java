package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Checks that our own specification is internally consistent.
 *
 * <p>{@code spec/} fills the holes the Eclipse specification leaves -- above all the table, which
 * the draft schema has no shape for at all, and which 1,037 of the 2,700 documents we measured
 * contain. A specification nobody can check is a wish list, so two things are checked here on
 * every build:
 *
 * <ol>
 *   <li>the extension schema is a valid JSON Schema and merges cleanly onto the normative one;
 *   <li>every fixture under {@code spec/tck/tests} validates against the merged schema.
 * </ol>
 *
 * <p>The merge never edits {@code upstream/}: our {@code $defs} are copied in beside the normative
 * ones and the branches named by {@code x-block-branches} are appended to {@code $defs.block.oneOf}.
 * Bumping the upstream pin therefore cannot conflict, and a document that uses nothing of ours
 * still validates against the normative schema alone -- which is what keeps the word "conformant"
 * worth anything.
 *
 * <p>These fixtures are not yet produced by this implementation: the projection still refuses a
 * table. They are the target it will be built against, in the official TCK's own layout so the
 * same machinery can replay them, and so they could be offered upstream unchanged.
 */
class AsgExtSchemaTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path NORMATIVE =
            Path.of("..", "upstream", "asciidoc-lang", "asg", "schema.json");
    private static final Path EXTENSION = Path.of("..", "spec", "asg-ext.schema.json");
    private static final Path FIXTURES = Path.of("..", "spec", "tck", "tests");

    @Test
    @DisplayName("the extension only adds shapes the normative schema does not define")
    void extensionAddsRatherThanRedefines() throws IOException {
        assumeSpecPresent();
        JsonNode normative = MAPPER.readTree(Files.readString(NORMATIVE, StandardCharsets.UTF_8));
        JsonNode extension = MAPPER.readTree(Files.readString(EXTENSION, StandardCharsets.UTF_8));

        List<String> clashes = new ArrayList<>();
        extension.get("$defs").fieldNames().forEachRemaining(name -> {
            if (normative.get("$defs").has(name)) {
                clashes.add(name);
            }
        });
        assertThat(clashes)
                .as("these $defs would shadow the normative ones; rename them instead")
                .isEmpty();

        assertThat(extension.get("x-normative").asText())
                .as("the extension must name the schema version it extends")
                .isEqualTo(normative.get("$id").asText());
    }

    @Test
    @DisplayName("every branch the extension adds is a shape it actually defines")
    void everyBranchIsDefined() throws IOException {
        assumeSpecPresent();
        JsonNode extension = MAPPER.readTree(Files.readString(EXTENSION, StandardCharsets.UTF_8));
        for (JsonNode branch : extension.get("x-block-branches")) {
            assertThat(extension.get("$defs").has(branch.asText()))
                    .as("x-block-branches names %s, which no $defs entry defines", branch.asText())
                    .isTrue();
        }
    }

    @TestFactory
    @DisplayName("every fixture in spec/tck validates against the merged schema")
    Stream<DynamicTest> fixturesValidate() throws IOException {
        if (!Files.isDirectory(FIXTURES) || !Files.isRegularFile(EXTENSION)) {
            return Stream.of(DynamicTest.dynamicTest(
                    "spec/ is not present",
                    () -> Assumptions.assumeTrue(false, "no " + FIXTURES.toAbsolutePath())));
        }
        JsonSchema merged = merged();
        List<Path> expected;
        try (Stream<Path> walk = Files.walk(FIXTURES)) {
            expected = walk.filter(p -> p.getFileName().toString().endsWith("-output.json"))
                    .sorted()
                    .toList();
        }
        assertThat(expected).as("spec/tck/tests holds no fixtures at all").isNotEmpty();

        return expected.stream()
                .map(f -> DynamicTest.dynamicTest(FIXTURES.relativize(f).toString(), () -> {
                    JsonNode graph = MAPPER.readTree(Files.readString(f, StandardCharsets.UTF_8));
                    Set<ValidationMessage> errors = merged.validate(graph);
                    assertThat(errors)
                            .withFailMessage(() -> f + " does not validate:\n" + errors)
                            .isEmpty();

                    // A fixture is a pair; an input with no expected graph is a typo, not a test.
                    Path input = f.resolveSibling(
                            f.getFileName().toString().replace("-output.json", "-input.adoc"));
                    assertThat(Files.isRegularFile(input))
                            .as("%s has no matching input", f.getFileName())
                            .isTrue();
                }));
    }

    @Test
    @DisplayName("a graph using nothing of ours still validates against the normative schema alone")
    void extensionDoesNotLoosenTheNormativeSchema() throws IOException {
        assumeSpecPresent();
        JsonNode plain = MAPPER.readTree(
                """
                {"name":"document","type":"block","blocks":[
                  {"name":"paragraph","type":"block",
                   "inlines":[{"name":"text","type":"string","value":"a"}]}]}
                """);
        assertThat(normativeSchema().validate(plain)).isEmpty();
        assertThat(merged().validate(plain))
                .as("the merged schema must accept everything the normative one accepts")
                .isEmpty();

        // And must still reject what the normative one rejects.
        JsonNode nonsense = MAPPER.readTree(
                "{\"name\":\"document\",\"type\":\"block\",\"blocks\":[{\"name\":\"nope\"}]}");
        assertThat(merged().validate(nonsense))
                .as("merging must not turn the schema into a rubber stamp")
                .isNotEmpty();
    }

    @Test
    @DisplayName("the merged schema rejects a table that breaks our own rules")
    void mergedSchemaActuallyBites() throws IOException {
        assumeSpecPresent();
        // Without this the fixtures could be passing through some other oneOf branch and the
        // table definition would never be exercised at all.
        String[] broken = {
            // no rows
            "{\"name\":\"table\",\"type\":\"block\",\"form\":\"delimited\","
                    + "\"delimiter\":\"|===\",\"columns\":[]}",
            // a row in no part of the table
            "{\"name\":\"table\",\"type\":\"block\",\"form\":\"delimited\","
                    + "\"delimiter\":\"|===\",\"columns\":[],\"rows\":[{\"name\":\"tableRow\","
                    + "\"type\":\"block\",\"variant\":\"middle\",\"cells\":[]}]}",
            // a cell holding both inlines and blocks
            "{\"name\":\"table\",\"type\":\"block\",\"form\":\"delimited\","
                    + "\"delimiter\":\"|===\",\"columns\":[],\"rows\":[{\"name\":\"tableRow\","
                    + "\"type\":\"block\",\"variant\":\"body\",\"cells\":[{\"name\":\"tableCell\","
                    + "\"type\":\"block\",\"halign\":\"left\",\"valign\":\"top\",\"inlines\":[],"
                    + "\"blocks\":[]}]}]}",
            // verse, which Asciidoctor does not report as a cell style
            "{\"name\":\"table\",\"type\":\"block\",\"form\":\"delimited\","
                    + "\"delimiter\":\"|===\",\"columns\":[],\"rows\":[{\"name\":\"tableRow\","
                    + "\"type\":\"block\",\"variant\":\"body\",\"cells\":[{\"name\":\"tableCell\","
                    + "\"type\":\"block\",\"halign\":\"left\",\"valign\":\"top\","
                    + "\"style\":\"verse\",\"inlines\":[]}]}]}",
        };
        JsonSchema merged = merged();
        for (String table : broken) {
            JsonNode graph = MAPPER.readTree(
                    "{\"name\":\"document\",\"type\":\"block\",\"blocks\":[" + table + "]}");
            assertThat(merged.validate(graph))
                    .as("should have been rejected: %s", table)
                    .isNotEmpty();
        }

        // ...and accepts the smallest well-formed one, so the rejections above mean something.
        JsonNode ok = MAPPER.readTree(
                "{\"name\":\"document\",\"type\":\"block\",\"blocks\":[{\"name\":\"table\","
                        + "\"type\":\"block\",\"form\":\"delimited\",\"delimiter\":\"|===\","
                        + "\"columns\":[],\"rows\":[]}]}");
        assertThat(merged.validate(ok)).isEmpty();
    }

    @Test
    @DisplayName("a subscript and a superscript validate against the merged schema and only it")
    void subAndSuperscriptNeedTheExtension() throws IOException {
        assumeSpecPresent();
        JsonNode graph = com.calpano.adoc.asg.AsgProjection.document(
                com.calpano.adoc.parser.Asciidoc.parse("H~2~O and e^x^\n"), false);

        assertValidMerged(graph, "H~2~O and e^x^");
        assertThat(normativeSchema().validate(graph))
                .as("the normative enum names strong, emphasis, code and mark, and no more -- if "
                        + "this ever passes, upstream has added them and the extension can go")
                .isNotEmpty();
    }

    /**
     * Validates a graph against the normative schema extended by ours, for callers outside this
     * class. The merged schema is built once: a corpus run does this thousands of times.
     */
    static void assertValidMerged(JsonNode graph, String what) throws IOException {
        Set<ValidationMessage> errors = sharedMerged().validate(graph);
        assertThat(errors)
                .withFailMessage(() -> what + " does not validate against the ASG schema (normative"
                        + " plus spec/asg-ext.schema.json):\n" + errors)
                .isEmpty();
    }

    private static JsonSchema sharedMerged;

    private static synchronized JsonSchema sharedMerged() throws IOException {
        if (sharedMerged == null) {
            sharedMerged = merged();
        }
        return sharedMerged;
    }

    /**
     * The normative schema with our branches added: {@code $defs} copied in beside the normative
     * ones, and each name in {@code x-block-branches} appended to {@code $defs.block.oneOf}.
     */
    static JsonSchema merged() throws IOException {
        ObjectNode normative =
                (ObjectNode) MAPPER.readTree(Files.readString(NORMATIVE, StandardCharsets.UTF_8));
        JsonNode extension = MAPPER.readTree(Files.readString(EXTENSION, StandardCharsets.UTF_8));
        String normativeId = normative.get("$id").asText();

        ObjectNode defs = (ObjectNode) normative.get("$defs");
        extension.get("$defs").fields().forEachRemaining(entry -> {
            // Our shapes refer to the normative schema by its $id; inside the merged document
            // those are ordinary local pointers.
            JsonNode localised = MAPPER.valueToTree(
                    entry.getValue().toString().replace(normativeId + "#/$defs/", "#/$defs/"));
            try {
                defs.set(entry.getKey(), MAPPER.readTree(localised.asText()));
            } catch (IOException e) {
                throw new IllegalStateException("cannot merge $defs." + entry.getKey(), e);
            }
        });

        ArrayNode branches = (ArrayNode) defs.get("block").get("oneOf");
        for (JsonNode branch : extension.get("x-block-branches")) {
            branches.add(MAPPER.createObjectNode().put("$ref", "#/$defs/" + branch.asText()));
        }

        // Widen the enums upstream has but left short: its span variants name strong, emphasis,
        // code and mark, and say nothing of subscript or superscript, which Asciidoctor renders
        // and documents. Adding a value is not redefining the shape.
        JsonNode enums = extension.get("x-enum-extensions");
        if (enums != null) {
            enums.fields().forEachRemaining(def -> {
                ObjectNode target = (ObjectNode) defs.get(def.getKey());
                if (target == null) {
                    throw new IllegalStateException(
                            "x-enum-extensions names $defs." + def.getKey() + ", which is not there");
                }
                def.getValue().fields().forEachRemaining(property -> {
                    ArrayNode values = (ArrayNode)
                            target.get("properties").get(property.getKey()).get("enum");
                    property.getValue().forEach(values::add);
                });
            });
        }
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(normative);
    }

    private static JsonSchema normativeSchema() throws IOException {
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(MAPPER.readTree(Files.readString(NORMATIVE, StandardCharsets.UTF_8)));
    }

    private static void assumeSpecPresent() {
        Assumptions.assumeTrue(Files.isRegularFile(NORMATIVE), "the normative schema is not vendored");
        Assumptions.assumeTrue(Files.isRegularFile(EXTENSION), "spec/asg-ext.schema.json is missing");
    }
}
