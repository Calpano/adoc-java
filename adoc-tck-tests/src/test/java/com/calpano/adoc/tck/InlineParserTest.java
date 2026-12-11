package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.MacroForm;
import com.calpano.adoc.model.PassthroughForm;
import com.calpano.adoc.model.RefForm;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.SpanForm;
import com.calpano.adoc.model.SpanVariant;
import com.calpano.adoc.parser.Asciidoc;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The inline parser: milestone M4. */
class InlineParserTest {

    private static List<Inline> parse(String text) {
        return Asciidoc.inlines(text);
    }

    private static Inline only(String text) {
        List<Inline> inlines = parse(text);
        assertThat(inlines).hasSize(1);
        return inlines.get(0);
    }

    /** The text of a node's subtree, as the source spelled it minus the markup. */
    private static String flatten(List<Inline> inlines) {
        StringBuilder out = new StringBuilder();
        for (Inline inline : inlines) {
            switch (inline) {
                case Inline.Text text -> out.append(text.value());
                case Inline.Span span -> out.append(flatten(span.inlines()));
                case Inline.Ref ref -> out.append(flatten(ref.inlines()));
                case Inline.Passthrough passthrough -> out.append(passthrough.value());
                case Inline.Escaped escaped -> out.append(escaped.value());
                case Inline.AttributeRef ref -> out.append(ref.raw());
                case Inline.LineBreak ignored -> out.append(' ');
                case Inline.Macro macro -> out.append(macro.raw());
            }
        }
        return out.toString();
    }

    @ParameterizedTest(name = "{0} is a {1} span")
    @CsvSource({
        "'*bold*', STRONG",
        "'_italic_', EMPHASIS",
        "'`code`', MONOSPACE",
        "'#marked#', MARK",
    })
    @DisplayName("a single delimiter at a word boundary is a constrained span")
    void constrainedSpans(String source, SpanVariant variant) {
        Inline.Span span = (Inline.Span) only(source);
        assertThat(span.variant()).isEqualTo(variant);
        assertThat(span.form()).isEqualTo(SpanForm.CONSTRAINED);
        assertThat(flatten(span.inlines())).isEqualTo(source.substring(1, source.length() - 1));
    }

    @Test
    @DisplayName("a doubled delimiter is unconstrained and may open inside a word")
    void unconstrainedSpan() {
        List<Inline> inlines = parse("un**bel**ievable");
        assertThat(inlines).hasSize(3);
        Inline.Span span = (Inline.Span) inlines.get(1);
        assertThat(span.variant()).isEqualTo(SpanVariant.STRONG);
        assertThat(span.form()).isEqualTo(SpanForm.UNCONSTRAINED);
        assertThat(flatten(span.inlines())).isEqualTo("bel");
        assertThat(((Inline.Text) inlines.get(0)).value()).isEqualTo("un");
        assertThat(((Inline.Text) inlines.get(2)).value()).isEqualTo("ievable");
    }

    @ParameterizedTest(name = "{0} is plain text")
    @ValueSource(
            strings = {
                "snake_case_name",
                "2 * 3 * 4",
                "*unterminated",
                "a * b",
                "just text",
            })
    @DisplayName("a delimiter that cannot open or close a span stays plain text")
    void notASpan(String source) {
        assertThat(only(source)).isInstanceOf(Inline.Text.class);
        assertThat(((Inline.Text) only(source)).value()).isEqualTo(source);
    }

    @Test
    @DisplayName("subscript and superscript are unconstrained single marks")
    void subscriptAndSuperscript() {
        List<Inline> inlines = parse("H~2~O");
        assertThat(((Inline.Span) inlines.get(1)).variant()).isEqualTo(SpanVariant.SUBSCRIPT);
        assertThat(((Inline.Span) parse("x^2^").get(1)).variant()).isEqualTo(SpanVariant.SUPERSCRIPT);
        // Whitespace ends the run, so an isolated mark is text.
        assertThat(only("a ~ b")).isInstanceOf(Inline.Text.class);
    }

    @Test
    @DisplayName("spans nest, and the inner delimiter still sees the outer one")
    void nesting() {
        Inline.Span outer = (Inline.Span) only("*_both_*");
        assertThat(outer.variant()).isEqualTo(SpanVariant.STRONG);
        Inline.Span inner = (Inline.Span) outer.inlines().get(0);
        assertThat(inner.variant()).isEqualTo(SpanVariant.EMPHASIS);
        assertThat(flatten(inner.inlines())).isEqualTo("both");
    }

    @Test
    @DisplayName("a backslash escapes the delimiter that follows it")
    void escape() {
        List<Inline> inlines = parse("\\*not strong*");
        assertThat(inlines.get(0)).isInstanceOf(Inline.Escaped.class);
        assertThat(((Inline.Escaped) inlines.get(0)).value()).isEqualTo("*");
        assertThat(((Inline.Escaped) inlines.get(0)).raw()).isEqualTo("\\*");
        assertThat(flatten(inlines)).isEqualTo("*not strong*");
    }

    @ParameterizedTest(name = "{0} is a {1} passthrough")
    @CsvSource({
        "'+raw+', SINGLE",
        "'++raw++', DOUBLE",
        "'+++raw+++', TRIPLE",
        "'pass:[raw]', MACRO",
    })
    @DisplayName("every passthrough spelling parses, and remembers which it was")
    void passthroughs(String source, PassthroughForm form) {
        Inline.Passthrough passthrough = (Inline.Passthrough) only(source);
        assertThat(passthrough.form()).isEqualTo(form);
        assertThat(passthrough.value()).isEqualTo("raw");
    }

    @Test
    @DisplayName("a monospaced passthrough is a span around a passthrough")
    void monospacedPassthrough() {
        Inline.Span span = (Inline.Span) only("`+{attr}+`");
        assertThat(span.variant()).isEqualTo(SpanVariant.MONOSPACE);
        assertThat(span.inlines().get(0)).isInstanceOf(Inline.Passthrough.class);
        assertThat(((Inline.Passthrough) span.inlines().get(0)).value()).isEqualTo("{attr}");
    }

    @Test
    @DisplayName("both cross-reference spellings produce a ref, and remember which was used")
    void crossReferences() {
        Inline.Ref shorthand = (Inline.Ref) only("<<target>>");
        assertThat(shorthand.target()).isEqualTo("target");
        assertThat(shorthand.form()).isEqualTo(RefForm.SHORTHAND);
        assertThat(shorthand.inlines()).isEmpty();

        Inline.Ref labelled = (Inline.Ref) only("<<target,the *label*>>");
        assertThat(labelled.target()).isEqualTo("target");
        assertThat(flatten(labelled.inlines())).isEqualTo("the label");

        Inline.Ref macro = (Inline.Ref) only("xref:target[label]");
        assertThat(macro.target()).isEqualTo("target");
        assertThat(macro.form()).isEqualTo(RefForm.MACRO);
        assertThat(flatten(macro.inlines())).isEqualTo("label");
    }

    @Test
    @DisplayName("the three link spellings differ only in form")
    void links() {
        Inline.Macro explicit = (Inline.Macro) only("link:https://example.org[Example]");
        assertThat(explicit.name()).isEqualTo("link");
        assertThat(explicit.target()).isEqualTo("https://example.org");
        assertThat(explicit.label()).isEqualTo("Example");
        assertThat(explicit.form()).isEqualTo(MacroForm.MACRO);

        Inline.Macro bare = (Inline.Macro) only("https://example.org[Example]");
        assertThat(bare.target()).isEqualTo("https://example.org");
        assertThat(bare.form()).isEqualTo(MacroForm.URL);

        List<Inline> sentence = parse("See https://example.org.");
        Inline.Macro auto = (Inline.Macro) sentence.get(1);
        assertThat(auto.form()).isEqualTo(MacroForm.AUTOLINK);
        // The full stop belongs to the sentence, not to the URL.
        assertThat(auto.target()).isEqualTo("https://example.org");
        assertThat(((Inline.Text) sentence.get(2)).value()).isEqualTo(".");
    }

    @Test
    @DisplayName("a generic macro keeps its name, target and attribute list")
    void genericMacro() {
        Inline.Macro macro = (Inline.Macro) only("image:cat.png[A cat,width=40]");
        assertThat(macro.name()).isEqualTo("image");
        assertThat(macro.target()).isEqualTo("cat.png");
        assertThat(macro.label()).isEqualTo("A cat");
        assertThat(macro.attrs().named()).containsEntry("width", "40");
    }

    @Test
    @DisplayName("an attribute reference is kept raw for the processing phase to resolve")
    void attributeReference() {
        List<Inline> inlines = parse("Version {revnumber} here");
        Inline.AttributeRef ref = (Inline.AttributeRef) inlines.get(1);
        assertThat(ref.name()).isEqualTo("revnumber");
        assertThat(ref.raw()).isEqualTo("{revnumber}");
    }

    @Test
    @DisplayName("a line ending in a plus is a hard line break")
    void hardLineBreak() {
        List<Inline> inlines = parse("first +\nsecond");
        assertThat(inlines.get(1)).isInstanceOf(Inline.LineBreak.class);
        assertThat(((Inline.Text) inlines.get(2)).value()).isEqualTo("\nsecond");
    }

    @Test
    @DisplayName("spans are exact, half-open offsets into the text parsed")
    void spansAreExact() {
        List<Inline> inlines = parse("a *b* c");
        assertThat(inlines.get(0).span()).isEqualTo(new SourceSpan(0, 2));
        assertThat(inlines.get(1).span()).isEqualTo(new SourceSpan(2, 5));
        assertThat(((Inline.Span) inlines.get(1)).inlines().get(0).span())
                .isEqualTo(new SourceSpan(3, 4));
        assertThat(inlines.get(2).span()).isEqualTo(new SourceSpan(5, 7));
    }

    @Test
    @DisplayName("nothing is discarded: the nodes spell the source back")
    void nothingIsDiscarded() {
        String source = "A *bold* _word_, a <<ref,link>>, {attr}, +raw+ and https://example.org.";
        List<Inline> inlines = parse(source);
        StringBuilder out = new StringBuilder();
        for (Inline inline : inlines) {
            out.append(source, inline.span().start(), inline.span().end());
        }
        assertThat(out.toString()).isEqualTo(source);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.calpano.adoc.tck.RoundTripTest#corpus")
    @DisplayName("every paragraph in the corpus is covered exactly by its inlines")
    void corpusParagraphsAreCovered(java.nio.file.Path file) throws java.io.IOException {
        paragraphsAreCovered(java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.calpano.adoc.tck.RoundTripTest#anonymized")
    @DisplayName("every paragraph in the anonymized real-world documents is covered exactly by its inlines")
    void anonymizedParagraphsAreCovered(AnonymizedCorpus.Entry document) {
        paragraphsAreCovered(document.source());
    }

    private static void paragraphsAreCovered(String text) {
        com.calpano.adoc.model.Document document = Asciidoc.parse(text);
        // Spans index the text as read, with CRLF normalised to LF.
        String source = document.source().text();
        for (com.calpano.adoc.model.Block block : document.blocks()) {
            if (!(block instanceof com.calpano.adoc.model.Block.Paragraph paragraph)
                    || paragraph.inlines().isEmpty()) {
                continue;
            }
            StringBuilder out = new StringBuilder();
            int at = paragraph.textStart();
            for (Inline inline : paragraph.inlines()) {
                // Non-overlapping and contiguous: each node starts where the previous one ended,
                // or where the comment lines it skips end.
                assertThat(source.substring(at, inline.span().start()).lines())
                        .allMatch(com.calpano.adoc.model.Block.LineComment::isComment);
                out.append(source, inline.span().start(), inline.span().end());
                at = inline.span().end();
            }
            assertThat(out.toString()).isEqualTo(paragraph.text());
        }
    }

    @Test
    @DisplayName("a paragraph's inlines are span-annotated against the whole document buffer")
    void paragraphInlinesIndexTheDocument() {
        String source = "intro\n\nA *bold* word.\n";
        Inline.Span span =
                (Inline.Span)
                        ((com.calpano.adoc.model.Block.Paragraph)
                                        Asciidoc.parse(source).blocks().get(1))
                                .inlines()
                                .get(1);
        assertThat(source.substring(span.span().start(), span.span().end())).isEqualTo("*bold*");
    }
}
