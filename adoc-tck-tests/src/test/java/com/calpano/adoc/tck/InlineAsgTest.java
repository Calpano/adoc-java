package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.parser.Asciidoc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The ASG projection of inline nodes: milestone M4 as the TCK sees it. */
class InlineAsgTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode inlines(String contents, boolean locations) {
        return AsgProjection.inlines(contents, Asciidoc.inlines(contents), locations);
    }

    private static void assertJsonEquals(JsonNode actual, String expected) throws Exception {
        assertThat(actual).isEqualTo(MAPPER.readTree(expected));
    }

    @Test
    @DisplayName("an inline request yields a bare array, matching the documented fixture")
    void documentedInlineFixture() throws Exception {
        assertJsonEquals(
                inlines("*s*\n", true),
                """
                [
                  { "name": "span", "type": "inline", "variant": "strong", "form": "constrained",
                    "inlines": [
                      { "name": "text", "type": "string", "value": "s",
                        "location": [{"line":1,"col":2},{"line":1,"col":2}] }
                    ],
                    "location": [{"line":1,"col":1},{"line":1,"col":3}] }
                ]
                """);
    }

    @Test
    @DisplayName("unmarked content is still a single text node")
    void noMarkup() throws Exception {
        assertJsonEquals(
                inlines("plain words\n", false),
                """
                [ { "name": "text", "type": "string", "value": "plain words" } ]
                """);
    }

    @Test
    @DisplayName("a cross reference is a ref node of variant xref carrying its target")
    void reference() throws Exception {
        assertJsonEquals(
                inlines("<<id,text>>\n", false),
                """
                [
                  { "name": "ref", "type": "inline", "variant": "xref", "target": "id",
                    "inlines": [ { "name": "text", "type": "string", "value": "text" } ] }
                ]
                """);
    }

    @Test
    @DisplayName("a link is the same ref node with the other variant, not a macro")
    void link() throws Exception {
        assertJsonEquals(
                inlines("link:https://example.org[the site]\n", false),
                """
                [
                  { "name": "ref", "type": "inline", "variant": "link",
                    "target": "https://example.org",
                    "inlines": [ { "name": "text", "type": "string", "value": "the site" } ] }
                ]
                """);
    }

    @Test
    @DisplayName("monospace is spelled code, which is the variant the schema names")
    void monospaceIsCode() throws Exception {
        assertJsonEquals(
                inlines("`x`\n", false),
                """
                [
                  { "name": "span", "type": "inline", "variant": "code", "form": "constrained",
                    "inlines": [ { "name": "text", "type": "string", "value": "x" } ] }
                ]
                """);
    }

    @Test
    @DisplayName("subscript and superscript have no graph shape, so they read back as written")
    void subscriptAndSuperscriptAreSpans() throws Exception {
        // They used to flatten back to their own source text, because the normative variant enum
        // is strong/emphasis/code/mark and names neither. Flattening lost the markup, and could
        // not be done at all when the span wrapped an xref -- which is how a real document in the
        // specification's own docs came to produce `"variant": null`. They are spans now, under
        // the names spec/asg-ext.schema.json adds. See spec/inline-spans.adoc.
        assertJsonEquals(
                inlines("H~2~O e^x^\n", false),
                """
                [ { "name": "text", "type": "string", "value": "H" },
                  { "name": "span", "type": "inline", "variant": "subscript",
                    "form": "unconstrained",
                    "inlines": [ { "name": "text", "type": "string", "value": "2" } ] },
                  { "name": "text", "type": "string", "value": "O e" },
                  { "name": "span", "type": "inline", "variant": "superscript",
                    "form": "unconstrained",
                    "inlines": [ { "name": "text", "type": "string", "value": "x" } ] } ]
                """);
    }

    @Test
    @DisplayName("constructs the schema has no shape for merge back into the text around them")
    void unmappedConstructsCoalesce() throws Exception {
        // An escape, a passthrough and an unresolved attribute reference are separate model nodes;
        // the ASG sees one run of text, which is what the schema's text rule requires.
        assertJsonEquals(
                inlines("a \\*b +c+ {attr} d\n", false),
                """
                [ { "name": "text", "type": "string", "value": "a *b c {attr} d" } ]
                """);
    }

    @Test
    @DisplayName("a paragraph's markup reaches the block ASG")
    void markupInsideAParagraph() throws Exception {
        assertJsonEquals(
                AsgProjection.document(Asciidoc.parse("a *b* c\n"), false),
                """
                {
                  "name": "document",
                  "type": "block",
                  "blocks": [
                    {
                      "name": "paragraph",
                      "type": "block",
                      "inlines": [
                        { "name": "text", "type": "string", "value": "a " },
                        { "name": "span", "type": "inline", "variant": "strong",
                          "form": "constrained",
                          "inlines": [ { "name": "text", "type": "string", "value": "b" } ] },
                        { "name": "text", "type": "string", "value": " c" }
                      ]
                    }
                  ]
                }
                """);
    }

    @Test
    @DisplayName("a section title is inline content too")
    void sectionTitle() throws Exception {
        JsonNode title =
                AsgProjection.document(Asciidoc.parse("== A _titled_ section\n"), false)
                        .get("blocks")
                        .get(0)
                        .get("title");
        assertThat(title.get(1).get("name").asText()).isEqualTo("span");
        assertThat(title.get(1).get("variant").asText()).isEqualTo("emphasis");
    }

    @Test
    @DisplayName("list item principal text is parsed")
    void listItemPrincipal() throws Exception {
        JsonNode principal =
                AsgProjection.document(Asciidoc.parse("* an *item*\n"), false)
                        .get("blocks")
                        .get(0)
                        .get("items")
                        .get(0)
                        .get("principal");
        assertThat(principal.get(1).get("variant").asText()).isEqualTo("strong");
    }
}
