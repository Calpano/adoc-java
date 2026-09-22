package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The edge cases the specification has <em>not</em> settled, recorded as behaviour rather than as
 * correctness.
 *
 * <p>Each case below is an open issue on the AsciiDoc Language project. Until one is decided, we
 * cannot claim our answer is right -- but we can refuse to change it by accident. That is what
 * these tests are: a characterisation of what we do today, with the issue that will eventually say
 * whether it was right. When an issue closes, the test either becomes a real assertion or has to
 * change, and the diff is the place to argue about it.
 *
 * <p>Where the specification is silent we take Asciidoctor's answer, observed with
 * {@code scripts/asciidoctor-dump.rb} and written down in {@code spec/undecided.adoc}. So each
 * case below says which of the two it is: a rule we match, or a divergence we know about and have
 * not fixed. A divergence is stated as what we do now, never as what is right.
 *
 * <p>What none of these may do is assert conformance. A test here failing after an upstream
 * decision is the system working.
 *
 * @see <a href="https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-lang/-/issues">the issue
 *     tracker</a>
 */
class UpstreamEdgeCaseTest {

    /**
     * Issue #41, open: "Clarify syntax and parsing rules for continuing an attribute entry value
     * across multiple lines". The backslash continuation is inherited from shell syntax and, in
     * the issue's own words, "has never been very well defined beyond a basic example".
     */
    @Test
    @DisplayName("[#41 we match] an attribute value continued with a trailing backslash")
    void attributeContinuation() {
        // One space joins the lines, the backslash and the continuation's indentation go, and no
        // extra block appears. Verified against Asciidoctor 2.0.26; spec/undecided.adoc#i41.
        String source = ":description: first part \\\nsecond part\n\nbody\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc))
                .as("two source lines still come back as two")
                .isEqualTo(source);
        assertThat(doc.blocks())
                .as("the continuation is part of the entry, not a block of its own")
                .hasSize(2);
        assertThat(value(source, "description")).isEqualTo("first part second part");
        assertThat(value(":d: a \\\n   b\n\nbody\n", "d"))
                .as("the continuation's own indentation is not part of the value")
                .isEqualTo("a b");
        assertThat(value(":d: first\nsecond\n\nbody\n", "d"))
                .as("without the backslash the next line is not part of the value at all")
                .isEqualTo("first");
    }

    private static String value(String source, String name) {
        return com.calpano.adoc.parser.Processor.run(
                        Asciidoc.parse(source),
                        com.calpano.adoc.parser.Processor.Options.defaults())
                .attributes()
                .get(name);
    }

    /**
     * Issue #38, open: "Decide whether a non-indented line interrupts an indented block form". An
     * indented run is a literal block; the question is whether the following unindented line
     * continues it or starts a paragraph.
     */
    @Test
    @DisplayName("[#38 we match] an indented run is one literal block, to the blank line")
    void unindentedLineAfterIndentedBlock() {
        // Asciidoctor: one literal block holding both lines, the unindented one swallowed.
        // We used to make a paragraph of it, which also meant its asterisks were parsed as bold.
        // spec/undecided.adoc#i38.
        String source = "  indented\nnot indented\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc)).isEqualTo(source);
        assertThat(doc.blocks()).hasSize(1);
        assertThat(doc.blocks().get(0)).isInstanceOf(com.calpano.adoc.model.Block.Literal.class);

        // A blank line does end it, for both of us.
        assertThat(Asciidoc.parse("  indented\n\nnot indented\n").blocks()).hasSize(2);

        // And it is verbatim: an asterisk in there is an asterisk.
        com.fasterxml.jackson.databind.JsonNode block =
                com.calpano.adoc.asg.AsgProjection.document(Asciidoc.parse("  a *b* c\n"), false)
                        .at("/blocks/0");
        assertThat(block.get("name").asText()).isEqualTo("literal");
        assertThat(block.get("form").asText()).isEqualTo("indented");
        assertThat(block.at("/inlines/0/value").asText()).isEqualTo("a *b* c");
    }

    /**
     * Issue #66, open: "Tables parsed before Inlines?". Asciidoctor resolves table structure
     * before inline markup, so a pipe inside backticks still splits a cell -- behaviour the issue
     * calls "unintuitive, and arises solely from the parsing order", with the spec silent so far.
     */
    @Test
    @DisplayName("[#66 undecided] a pipe inside backticks within a table")
    void pipeInsideBackticksInATable() {
        String source = "|===\n| a `b | c` d\n|===\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc))
                .as("parse order is undecided, but nothing may be lost either way")
                .isEqualTo(source);
    }

    /**
     * Issue #40, open: "Define how document attributes are represented in the ASG". It proposes
     * that an attribute is more than a name and a value -- it carries a {@code source} of
     * {@code external}, {@code header}, {@code body} or {@code intrinsic}, and a {@code writable}
     * flag -- because "where and how the attribute was declared (set or unset) matters too".
     *
     * <p>Today the schema has no shape for that, so our processing phase applies a body attribute
     * and drops the node. This test records the consequence: the attribute takes effect, and the
     * entry does not survive into the graph. If #40 lands, both halves change.
     */
    @Test
    @DisplayName("[#40 we match] an attribute applies from its declaration onward, and only then")
    void bodyAttributeAppliesFromItsDeclarationOnward() {
        // Asciidoctor renders `{flavour}` before the entry literally and `vanilla` after it, and
        // an unset takes effect the same way. Verified against Asciidoctor 2.0.26 for all four
        // cases; spec/undecided.adoc#i40.
        assertThat(resolvedText("= T\n\npara\n\n:flavour: vanilla\n\n{flavour}\n"))
                .containsExactly("T", "para", "vanilla");
        assertThat(resolvedText("= T\n\n{flavour}\n\n:flavour: vanilla\n\nafter\n"))
                .as("a reference before the declaration stays unresolved")
                .containsExactly("T", "{flavour}", "after");
        assertThat(resolvedText("= T\n:x: one\n\n{x}\n\n:x!:\n\n{x}\n"))
                .as("an unset applies from where it stands, just as a set does")
                .containsExactly("T", "one", "{x}");

        String source = "= T\n\n:flavour: vanilla\n\nthe {flavour} one\n";
        assertThat(AdocWriter.render(Asciidoc.parse(source)))
                .as("the entry is still in the document we parsed")
                .isEqualTo(source);
    }

    /** Every string value in the graph, in order: what a consumer of the ASG actually reads. */
    private static java.util.List<String> resolvedText(String source) {
        com.fasterxml.jackson.databind.JsonNode graph =
                com.calpano.adoc.asg.AsgProjection.document(
                        com.calpano.adoc.parser.Processor.run(
                                        Asciidoc.parse(source),
                                        com.calpano.adoc.parser.Processor.Options.defaults())
                                .document(),
                        false);
        java.util.List<String> out = new java.util.ArrayList<>();
        collectText(graph, out);
        return out;
    }

    private static void collectText(
            com.fasterxml.jackson.databind.JsonNode node, java.util.List<String> out) {
        if (node.isObject() && "string".equals(node.path("type").asText())) {
            out.add(node.path("value").asText());
        }
        for (com.fasterxml.jackson.databind.JsonNode child : node) {
            collectText(child, out);
        }
    }

    @Test
    @DisplayName("[gold standard] a block macro nobody claims is a paragraph")
    void unclaimedBlockMacroIsAParagraph() {
        // Asciidoctor parses plantuml::, chart:: and even stem::[...] as paragraphs, because no
        // extension claimed the name -- so this is not a hole in the schema at all.
        // spec/block-macros.adoc.
        for (String line : new String[] {
            "plantuml::diagram.puml[]", "chart::data.csv[line]", "stem::[x_0]", "foo::bar[a=1,b]"
        }) {
            com.fasterxml.jackson.databind.JsonNode block =
                    com.calpano.adoc.asg.AsgProjection.document(Asciidoc.parse(line + "\n"), false)
                            .at("/blocks/0");
            assertThat(block.path("name").asText()).as("%s", line).isEqualTo("paragraph");
            assertThat(block.at("/inlines/0/value").asText())
                    .as("the text is the line as written")
                    .isEqualTo(line);
        }
    }
}
