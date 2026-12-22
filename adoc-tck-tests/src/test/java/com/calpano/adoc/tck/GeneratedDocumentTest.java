package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.asg.UnsupportedAsgNodeException;
import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.Processor;
import dev.hegel.Generator;
import dev.hegel.Generators;
import dev.hegel.HegelTest;
import dev.hegel.TestCase;
import java.util.List;

/**
 * The same invariants as {@link CorpusTest}, over documents nobody wrote.
 *
 * <p>A corpus can only contain the AsciiDoc somebody happened to write. The interesting failures
 * of a parser are in the combinations nobody writes on purpose: a list item directly against a
 * heading, an attribute entry between two delimiters, a span that opens and never closes. This
 * generates those combinations and asserts the properties that must survive them.
 *
 * <p>Generation is deliberately naive -- lines are shuffled together with no regard for whether
 * the result is sensible AsciiDoc -- because "the processor should fall back to treating the line
 * or run of text as uninterpreted" is what the specification asks for, and nonsense input is the
 * only way to test it. Nothing here asserts what a document <em>means</em>; only that we do not
 * lose it, do not crash on it, and stay consistent about it.
 *
 * <p>A failing case is shrunk by Hegel to a minimal one and printed, so a rare combination can be
 * replayed exactly.
 */
class GeneratedDocumentTest {

    /** Lines that are each valid AsciiDoc in isolation, and often nonsense in combination. */
    private static final List<String> LINES = List.of(
            "= Document Title",
            "== Section",
            "=== Deeper",
            "paragraph text",
            "text with *bold* and _italic_",
            "text with `code` and a https://example.org[link]",
            "text with an {attribute} reference",
            "text with an unclosed *span",
            "* list item",
            "** nested item",
            ". ordered item",
            "term:: definition",
            ":attribute: value",
            ":attribute!:",
            "// a line comment",
            "[quote, someone]",
            "[source,java]",
            ".Block title",
            "----",
            "====",
            "****",
            "____",
            "....",
            "|===",
            "| cell | cell",
            "ifdef::attribute[]",
            "ifndef::attribute[]",
            "endif::[]",
            "image::picture.png[alt]",
            "include::other.adoc[]",
            "  indented line",
            "+",
            "<<<",
            "'''",
            "");

    private static final Generator<String> DOCUMENTS =
            Generators.lists(Generators.sampledFrom(LINES)).minSize(1).maxSize(14)
                    .map(lines -> String.join("\n", lines) + "\n");

    private static final Generator<List<String>> WORDS =
            Generators.lists(Generators.text().categories("Lu", "Ll").codepoints('A', 'z')).maxSize(300);

    @HegelTest(testCases = 400)
    void roundTripsWhateverItIs(TestCase tc) {
        String source = tc.draw(DOCUMENTS, "source");
        assertThat(AdocWriter.render(Asciidoc.parse(source))).isEqualTo(source);
    }

    @HegelTest(testCases = 400)
    void parsingAndRenderingIsIdempotent(TestCase tc) {
        String source = tc.draw(DOCUMENTS, "source");
        String once = AdocWriter.render(Asciidoc.parse(source));
        assertThat(AdocWriter.render(Asciidoc.parse(once))).isEqualTo(once);
    }

    @HegelTest(testCases = 400)
    void neverCrashes(TestCase tc) {
        String source = tc.draw(DOCUMENTS, "source");
        Document document = Asciidoc.parse(source);
        HtmlConverter.page(document); // no licence to refuse anything

        try {
            AsgProjection.document(
                    Processor.run(document, Processor.Options.defaults()).document(), true);
        } catch (UnsupportedAsgNodeException deliberate) {
            // A node with no ASG shape is refused on purpose; that is the design.
            assertThat(deliberate.getMessage()).isNotBlank();
        }
    }

    /**
     * Arbitrary text, not AsciiDoc at all: the graceful-degradation clause says an unmatched rule
     * falls back to uninterpreted text, so even this has to round-trip.
     */
    @HegelTest(testCases = 200)
    void roundTripsArbitraryText(TestCase tc) {
        String source = String.join(" ", tc.draw(WORDS, "words")) + "\n";
        assertThat(AdocWriter.render(Asciidoc.parse(source))).isEqualTo(source);
    }
}
