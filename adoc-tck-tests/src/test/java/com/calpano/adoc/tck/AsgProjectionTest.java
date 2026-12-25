package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.asg.UnsupportedAsgNodeException;
import com.calpano.adoc.parser.Asciidoc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The ASG projection, checked against the node shapes the TCK documents. */
class AsgProjectionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode asg(String source, boolean locations) {
        return AsgProjection.document(Asciidoc.parse(source), locations);
    }

    private static void assertJsonEquals(JsonNode actual, String expected) throws Exception {
        // Fixture key order varies, so compare structurally, never by string equality.
        assertThat(actual).isEqualTo(MAPPER.readTree(expected));
    }

    @Test
    @DisplayName("a single-line paragraph matches the documented fixture, locations included")
    void singleLineParagraph() throws Exception {
        String source = "A paragraph that consists of a single line.\n";
        assertJsonEquals(
                asg(source, true),
                """
                {
                  "name": "document",
                  "type": "block",
                  "blocks": [
                    {
                      "name": "paragraph",
                      "type": "block",
                      "inlines": [
                        { "name": "text", "type": "string",
                          "value": "A paragraph that consists of a single line.",
                          "location": [{"line":1,"col":1},{"line":1,"col":43}] }
                      ],
                      "location": [{"line":1,"col":1},{"line":1,"col":43}]
                    }
                  ],
                  "location": [{"line":1,"col":1},{"line":1,"col":43}]
                }
                """);
    }

    @Test
    @DisplayName("multi-line plain text is one text node containing the newline")
    void multiLineTextIsOneNode() {
        ObjectNode asg = asg("first line\nsecond line\n", false);
        JsonNode inlines = asg.get("blocks").get(0).get("inlines");
        assertThat(inlines).hasSize(1);
        assertThat(inlines.get(0).get("value").asString()).isEqualTo("first line\nsecond line");
    }

    @Test
    @DisplayName("omitting locations omits the key entirely, which is the harness escape hatch")
    void locationsAreOptional() {
        assertThat(asg("text\n", false).toString()).doesNotContain("location");
        assertThat(asg("text\n", true).toString()).contains("location");
    }

    @Test
    @DisplayName("the flat block list is rebuilt into a section tree")
    void sectionsNest() {
        ObjectNode asg = asg("== One\n\ntext\n\n=== Deeper\n\nmore\n\n== Two\n\nlast\n", false);
        JsonNode blocks = asg.get("blocks");
        assertThat(blocks).hasSize(2);
        assertThat(blocks.get(0).get("name").asString()).isEqualTo("section");
        assertThat(blocks.get(0).get("level").asInt()).isEqualTo(1);
        JsonNode children = blocks.get(0).get("blocks");
        assertThat(children.get(0).get("name").asString()).isEqualTo("paragraph");
        assertThat(children.get(1).get("name").asString()).isEqualTo("section");
        assertThat(children.get(1).get("level").asInt()).isEqualTo(2);
        assertThat(blocks.get(1).get("level").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("the document header carries title and attributes")
    void documentHeader() {
        ObjectNode asg = asg("= The Title\n:toc: macro\n\nBody.\n", false);
        assertThat(asg.get("header").get("title").get(0).get("value").asString()).isEqualTo("The Title");
        assertThat(asg.get("attributes").get("toc").asString()).isEqualTo("macro");
        assertThat(asg.get("blocks")).hasSize(1);
    }

    @Test
    @DisplayName("lists carry variant, marker and listItem principals")
    void lists() {
        ObjectNode asg = asg("* one\n* two\n", false);
        JsonNode list = asg.get("blocks").get(0);
        assertThat(list.get("name").asString()).isEqualTo("list");
        assertThat(list.get("variant").asString()).isEqualTo("unordered");
        assertThat(list.get("marker").asString()).isEqualTo("*");
        assertThat(list.get("items")).hasSize(2);
        JsonNode first = list.get("items").get(0);
        assertThat(first.get("name").asString()).isEqualTo("listItem");
        assertThat(first.get("principal").get(0).get("value").asString()).isEqualTo("one");
    }

    @Test
    @DisplayName("a delimited listing keeps its delimiter and content")
    void listing() {
        JsonNode block = asg("----\nint x = 1;\n----\n", false).get("blocks").get(0);
        assertThat(block.get("name").asString()).isEqualTo("listing");
        assertThat(block.get("form").asString()).isEqualTo("delimited");
        assertThat(block.get("delimiter").asString()).isEqualTo("----");
        assertThat(block.get("inlines").get(0).get("value").asString()).isEqualTo("int x = 1;");
    }

    @Test
    @DisplayName("block metadata becomes style, id, roles and options")
    void metadata() {
        JsonNode block = asg("[quote#id.role%option]\n____\ntext\n____\n", false).get("blocks").get(0);
        JsonNode metadata = block.get("metadata");
        assertThat(metadata.get("attributes").get("style").asString()).isEqualTo("quote");
        assertThat(metadata.get("attributes").get("id").asString()).isEqualTo("id");
        assertThat(metadata.get("roles").get(0).asString()).isEqualTo("role");
        assertThat(metadata.get("options").get(0).asString()).isEqualTo("option");
    }

    @Test
    @DisplayName("named attributes keep the order they are written in")
    void attributeOrder() {
        JsonNode block = asg("[zeta=1,alpha=2,width=3,cols=4,grid=5,frame=6,beta=7]\ntext\n", false)
                .get("blocks").get(0);
        assertThat(block.get("metadata").get("attributes").propertyNames())
                .containsExactly("zeta", "alpha", "width", "cols", "grid", "frame", "beta");
    }

    @Test
    @DisplayName("shorthand and named attribute lists project identically")
    void shorthandAndNamedAgree() {
        JsonNode shorthand = asg("[quote#id.role]\n____\nt\n____\n", false).get("blocks").get(0);
        JsonNode named = asg("[quote,id=\"id\",role=\"role\"]\n____\nt\n____\n", false).get("blocks").get(0);
        assertThat(shorthand.get("metadata")).isEqualTo(named.get("metadata"));
    }

    @Test
    @DisplayName("nodes with no serialisation at all fail loudly instead of guessing")
    void refusesUnsupportedNodes() {
        // A table is no longer here: spec/asg-ext.schema.json gives it a shape, so we emit one.
        // What remains are the processing instructions, which mean the processing phase was
        // skipped -- a bug in the caller, not a document to represent.
        assertThatThrownBy(() -> asg("// a comment\n", false))
                .isInstanceOf(UnsupportedAsgNodeException.class)
                .hasMessageContaining("comment");
        assertThatThrownBy(() -> asg("include::other.adoc[]\n", false))
                .isInstanceOf(UnsupportedAsgNodeException.class)
                .hasMessageContaining("include");
        assertThatThrownBy(() -> asg("ifdef::x[]\n", false))
                .isInstanceOf(UnsupportedAsgNodeException.class)
                .hasMessageContaining("conditional");
    }

    @Test
    @DisplayName("every description-list marker carries its term, ;; included")
    void everyDlistMarkerCarriesItsTerm() {
        // Found by the corpus sweep against the normative schema: dlistItem requires at least one
        // term, and a ;; item had none, because the term was split off by looking for "::". Five
        // real documents produced a graph no conforming consumer would accept.
        for (String marker : new String[] {"::", ";;", ":::", "::::"}) {
            JsonNode item = AsgProjection.document(
                            Asciidoc.parse("term" + marker + " definition\n"), true)
                    .at("/blocks/0/items/0");
            assertThat(item.get("name").asString()).isEqualTo("dlistItem");
            assertThat(item.get("terms"))
                    .as("the term of a %s item", marker)
                    .isNotEmpty();
            assertThat(item.at("/terms/0/0/value").asString()).isEqualTo("term");
        }
    }

    @Test
    @DisplayName("a section title inside a delimited block is paragraph text, not a section")
    void noSectionsInsideDelimitedBlocks() {
        // "Sections are only permitted inside the document block and other section blocks; they're
        // not permitted inside any other types of blocks." -- spec/.../block-content-model.adoc
        // "The section title line is interpreted as paragraph text if it's found inside of a
        // non-section block unless it is marked as a discrete heading."
        //   -- docs/.../sections/pages/titles-and-levels.adoc
        // Found by the corpus sweep: we used to rebuild sections inside every delimited block, and
        // the schema rejects a section there.
        JsonNode inside =
                AsgProjection.document(Asciidoc.parse("====\n== Title\n\nbody\n====\n"), true)
                        .at("/blocks/0/blocks/0");
        assertThat(inside.get("name").asString()).isEqualTo("paragraph");
        assertThat(inside.at("/inlines/0/value").asString())
                .as("the line is paragraph text as written, marker included")
                .isEqualTo("== Title");

        JsonNode discrete =
                AsgProjection.document(
                                Asciidoc.parse("====\n[discrete]\n== Title\n====\n"), true)
                        .at("/blocks/0/blocks/0");
        assertThat(discrete.get("name").asString())
                .as("a discrete heading stays a heading; that is what marking it discrete is for")
                .isEqualTo("heading");

        JsonNode top = AsgProjection.document(Asciidoc.parse("== Title\n\nbody\n"), true)
                .at("/blocks/0");
        assertThat(top.get("name").asString())
                .as("at document level it is still a section")
                .isEqualTo("section");
    }
}
