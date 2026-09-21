package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.asg.UnsupportedAsgNodeException;
import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.Processor;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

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
 * <p>A failing case is shrunk by jqwik to a minimal one and printed with its seed, so a rare
 * combination can be replayed exactly.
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

    @Provide
    Arbitrary<String> documents() {
        Arbitrary<List<String>> lines =
                Arbitraries.of(LINES).list().ofMinSize(1).ofMaxSize(14);
        return Combinators.combine(lines, Arbitraries.of("\n", "\n"))
                .as((ls, ending) -> String.join(ending, ls) + ending);
    }

    @Property(tries = 400)
    void roundTripsWhateverItIs(@ForAll("documents") String source) {
        assertThat(AdocWriter.render(Asciidoc.parse(source))).isEqualTo(source);
    }

    @Property(tries = 400)
    void parsingAndRenderingIsIdempotent(@ForAll("documents") String source) {
        String once = AdocWriter.render(Asciidoc.parse(source));
        assertThat(AdocWriter.render(Asciidoc.parse(once))).isEqualTo(once);
    }

    @Property(tries = 400)
    void neverCrashes(@ForAll("documents") String source) {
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
    @Property(tries = 200)
    void roundTripsArbitraryText(@ForAll @Size(max = 300) List<@net.jqwik.api.constraints.AlphaChars String> words) {
        String source = String.join(" ", words) + "\n";
        assertThat(AdocWriter.render(Asciidoc.parse(source))).isEqualTo(source);
    }
}
