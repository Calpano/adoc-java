package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.Processor;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The location rules, as the specification states them rather than as the fixtures imply them.
 *
 * <p>Source: <a
 * href="https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-lang/-/issues/48">asciidoc-lang
 * issue #48, "Specify how location ranges are reported in the ASG"</a>, still open at the commit
 * vendored under {@code upstream/}. The rules it fixes, and that are tested here:
 *
 * <ul>
 *   <li>line and column are both 1-based;
 *   <li>the column is a <em>visible</em> column in the source;
 *   <li>trailing newlines are not counted: a block ends at its last visible character, so a
 *       delimited block closed by a four-character delimiter ends at column 4, not 5;
 *   <li>the blank lines that separate blocks belong to no node.
 * </ul>
 *
 * <p>Thirteen fixtures cannot pin this down -- only two of them have a delimited block at all --
 * so these are written against the prose. Where the issue is still undecided, the case belongs in
 * {@link UpstreamEdgeCaseTest} instead.
 */
class LocationSpecTest {

    @Test
    @DisplayName("a delimited block ends at the last character of its closing delimiter, not after it")
    void delimiterEndColumnIsInclusive() {
        JsonNode block = firstBlock("----\ncode\n----\n");
        assertThat(end(block).get("line").asInt()).isEqualTo(3);
        assertThat(end(block).get("col").asInt())
                .as("a four-character delimiter ends at column 4, never 5")
                .isEqualTo(4);
    }

    @Test
    @DisplayName("line and column are 1-based, so the first character of the file is 1,1")
    void firstCharacterIsOneOne() {
        JsonNode block = firstBlock("hello\n");
        assertThat(start(block).get("line").asInt()).isEqualTo(1);
        assertThat(start(block).get("col").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("a paragraph ends at its last visible character, not at the newline")
    void paragraphEndExcludesTheNewline() {
        JsonNode block = firstBlock("hello\n");
        assertThat(end(block).get("col").asInt())
                .as("\"hello\" is five characters, so the range ends at 5")
                .isEqualTo(5);
    }

    @Test
    @DisplayName("the blank line between two blocks belongs to neither")
    void blankLinesSeparateRatherThanBelong() {
        JsonNode doc = asg("one\n\ntwo\n");
        JsonNode blocks = doc.get("blocks");
        assertThat(end(blocks.get(0)).get("line").asInt()).isEqualTo(1);
        assertThat(start(blocks.get(1)).get("line").asInt())
                .as("the second block starts on line 3; line 2 is in no range")
                .isEqualTo(3);
    }

    @Test
    @DisplayName("a container's range spans its children, not just its title")
    void containersSpanTheirChildren() {
        JsonNode section = firstBlock("== Title\n\nbody\n");
        assertThat(end(section).get("line").asInt())
                .as("the section ends where its body ends, on line 3")
                .isEqualTo(3);
    }

    @Test
    @DisplayName("a multi-line range ends on the line of its last character")
    void multiLineRangesEndOnTheRightLine() {
        JsonNode block = firstBlock("a\nb\nc\n");
        assertThat(start(block).get("line").asInt()).isEqualTo(1);
        assertThat(end(block).get("line").asInt()).isEqualTo(3);
        assertThat(end(block).get("col").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("every node in a document carries a location when locations are on")
    void nothingIsMissingALocation() {
        JsonNode doc = asg("= Title\n\npara with *bold*\n\n== Section\n\n* item\n");
        assertNodeHasLocation(doc);
    }

    private void assertNodeHasLocation(JsonNode node) {
        if (node.isObject() && node.has("type")) {
            assertThat(node.has("location"))
                    .as("node %s has no location: %s", node.path("name").asText(), node)
                    .isTrue();
        }
        for (JsonNode child : node) {
            assertNodeHasLocation(child);
        }
    }

    private static JsonNode asg(String source) {
        return AsgProjection.document(
                Processor.run(Asciidoc.parse(source), Processor.Options.defaults()).document(), true);
    }

    private static JsonNode firstBlock(String source) {
        return asg(source).get("blocks").get(0);
    }

    private static JsonNode start(JsonNode node) {
        return node.get("location").get(0);
    }

    private static JsonNode end(JsonNode node) {
        return node.get("location").get(1);
    }

    @Test
    @DisplayName("included content is located in the file it came from, and names the stack")
    void includedContentCarriesItsFile() {
        // Issue #48: "The file property captures the include target stack, when applicable,
        // starting from the first include in the stack." Until now included nodes carried no
        // location at all, because their offsets index another buffer -- true, and a poor excuse
        // once the schema says how to report exactly that.
        com.fasterxml.jackson.databind.JsonNode graph = resolved(
                "= Doc\n\nlocal para\n\ninclude::one.adoc[]\n",
                java.util.Map.of(
                        "one.adoc", "included para\n\ninclude::two.adoc[]\n",
                        "two.adoc", "nested para\n"));

        assertThat(fileOf(graph, "local para")).as("the document's own content names no file").isNull();
        assertThat(fileOf(graph, "included para")).containsExactly("one.adoc");
        assertThat(fileOf(graph, "nested para"))
                .as("the whole stack, outermost first")
                .containsExactly("one.adoc", "two.adoc");

        assertThat(lineOf(graph, "included para"))
                .as("the line is the one in the included file, not in the including document")
                .isEqualTo(1);
    }

    private static com.fasterxml.jackson.databind.JsonNode resolved(
            String source, java.util.Map<String, String> files) {
        return AsgProjection.document(
                Processor.run(
                                Asciidoc.parse(source),
                                new Processor.Options(
                                        java.util.Map.of(),
                                        com.calpano.adoc.parser.IncludeResolver.of(files)))
                        .document(),
                true);
    }

    private static java.util.List<String> fileOf(
            com.fasterxml.jackson.databind.JsonNode graph, String value) {
        com.fasterxml.jackson.databind.JsonNode start = boundaryOf(graph, value);
        if (start == null || !start.has("file")) {
            return null;
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        start.get("file").forEach(f -> out.add(f.asText()));
        return out;
    }

    private static int lineOf(com.fasterxml.jackson.databind.JsonNode graph, String value) {
        return boundaryOf(graph, value).get("line").asInt();
    }

    /** The start boundary of the text node with this value. */
    private static com.fasterxml.jackson.databind.JsonNode boundaryOf(
            com.fasterxml.jackson.databind.JsonNode node, String value) {
        if (node.isObject() && value.equals(node.path("value").asText()) && node.has("location")) {
            return node.get("location").get(0);
        }
        for (com.fasterxml.jackson.databind.JsonNode child : node) {
            com.fasterxml.jackson.databind.JsonNode found = boundaryOf(child, value);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
