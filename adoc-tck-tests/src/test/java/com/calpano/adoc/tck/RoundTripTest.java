package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The headline guarantee: rendering a parsed document reproduces its source byte for byte.
 *
 * <p>These tests use {@link AdocWriter#render} rather than {@link AdocWriter#splice}, so passing
 * proves the model actually captured every syntactic choice — splicing would pass trivially by
 * copying the input back out.
 */
class RoundTripTest {

    private static void roundTrips(String source) {
        Document document = Asciidoc.parse(source);
        assertThat(AdocWriter.render(document)).isEqualTo(source);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
            strings = {
                "",
                "\n",
                "\n\n\n",
                "One paragraph.",
                "One paragraph.\n",
                "No trailing newline",
                "Trailing spaces   \n",
                "  indented paragraph\n",
                "= Document Title\n:toc: macro\n:!sectids:\n\nBody.\n",
                "= Title\nA B <a@b.org>;  C \n// c\n  v1.0,  today : x\n:a: b\n\nBody.\n",
                "= Title\nA B\nv1.0",
                "== Section\n\nText.\n\n=== Deeper\n\nMore.\n",
                "// a line comment\n\nText.\n",
                "////\nblock comment\n////\n",
                "----\nlisting\n----\n",
                "------\nlonger delimiter run\n------\n",
                "[source,java]\n----\nint x = 1;\n----\n",
                "[#id.role%option]\n====\nexample\n====\n",
                "[id=\"id\",role=\"role\",opts=\"option\"]\n====\nexample\n====\n",
                ".Block title\n[NOTE]\n====\nAdmonition.\n====\n",
                "[[anchor]]\n== Section\n",
                "****\nsidebar\n****\n",
                "____\nquote\n____\n",
                "--\nopen block\n--\n",
                "++++\npassthrough\n++++\n",
                "....\nliteral\n....\n",
                "'''\n",
                "<<<\n",
                "* one\n* two\n* three\n",
                "- one\n- two\n",
                "* one\n** nested\n** nested two\n* back\n",
                ". first\n. second\n",
                "1. first\n2. second\n",
                "* item\n+\nattached paragraph\n",
                "* item\n+\n----\nattached listing\n----\n",
                "* wrapped item text\n  continues here\n* second\n",
                "* one\n\n* two after blank\n",
                "term:: description\nother:: another\n",
                "term::\n  indented description\n",
                "|===\n|a |b\n|c |d\n|===\n",
                "image::diagram.png[Alt text,width=100]\n",
                "include::other.adoc[]\n",
                "ifdef::backend-html5[]\nconditional\nendif::[]\n",
                "Paragraph one.\n\nParagraph two.\n\n\nParagraph three after two blanks.\n",
                "Text\n----\nlisting interrupting a paragraph\n----\n",
                "unterminated\n----\nlisting with no close\n",
                "A *bold* and _italic_ and `monospaced` word.\n",
                "un**constrained**ly, and `+a literal+`.\n",
                "An escape: \\*not bold*.\n",
                "See https://example.org[Example], link:x[y] and <<ref,text>>.\n",
                "Attribute {name}, passthrough +++<b>x</b>+++, macro pass:[raw].\n",
                "A hard break +\nand the next line.\n",
                "H~2~O, x^2^ and #marked# text.\n",
                "* A *bold* item\n* xref:target[another]\n",
                "term:: a _described_ thing\n",
                ".A *titled* block\n====\nexample\n====\n",
            })
    @DisplayName("render(parse(s)) == s")
    void roundTripsSamples(String source) {
        roundTrips(source);
    }

    @Test
    @DisplayName("CRLF is normalised on read and re-applied on write")
    void roundTripsCrlf() {
        String source = "= Title\r\n\r\nA paragraph.\r\n\r\n* item\r\n";
        Document document = Asciidoc.parse(source);
        assertThat(document.source().lineEnding().text()).isEqualTo("\r\n");
        assertThat(AdocWriter.render(document)).isEqualTo(source);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corpus")
    @DisplayName("every .adoc file in this project round-trips")
    void roundTripsCorpus(Path file) throws IOException {
        roundTrips(Files.readString(file, StandardCharsets.UTF_8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("anonymized")
    @DisplayName("every anonymized real-world document round-trips")
    void roundTripsAnonymizedCorpus(AnonymizedCorpus.Entry document) {
        roundTrips(document.source());
    }

    @Test
    @DisplayName("the corpus is not silently empty")
    void corpusIsNotEmpty() throws IOException {
        assertThat(corpus().toList()).isNotEmpty();
        try (Stream<AnonymizedCorpus.Entry> documents = AnonymizedCorpus.documents()) {
            assertThat(documents.count()).as("documents in real-world-anon.zip").isGreaterThan(2000);
        }
    }

    static Stream<AnonymizedCorpus.Entry> anonymized() {
        return AnonymizedCorpus.documents();
    }

    static Stream<Path> corpus() throws IOException {
        Path root = Path.of("..").toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            return Stream.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> files =
                    walk.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".adoc"))
                            .filter(p -> !p.toString().contains("/target/"))
                            .sorted()
                            .toList();
            return files.stream();
        }
    }
}
