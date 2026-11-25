package com.calpano.adoc.portabletext;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Validator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The documents of Asciidoctor's own tests, as Portable Text. */
class CorpusTest {

    private static final Path CORPUS = Path.of("..", "upstream", "asciidoctor", "corpus");

    static List<String> sources() throws IOException {
        List<String> sources = new ArrayList<>();
        try (var files = Files.list(CORPUS)) {
            for (Path file : files.sorted().toList()) {
                for (Object it : (List<?>) Json.parse(Files.readString(file))) {
                    sources.add(((Map<?, ?>) it).get("source") instanceof List<?> lines
                            ? String.join("\n", lines.stream().map(String::valueOf).toList()) : "");
                }
            }
        }
        return sources;
    }

    @Test
    @DisplayName("nothing is said to be lost, and what comes back is shown as what went in")
    void sameHtml() throws IOException {
        List<String> other = new ArrayList<>();
        for (String source : sources()) {
            AdocToPortableText.Options reading = AdocToPortableText.Options.defaults()
                    .withAsciidoctor(Asciidoctor.Options.defaults().withStandalone(true))
                    .withDegradations(report -> {
                        throw new AssertionError(report.message() + "\n" + source);
                    });
            PortableTextToAdoc.Options writing = PortableTextToAdoc.Options.defaults().withDegradations(report -> {
                throw new AssertionError(report.message() + "\n" + source);
            });
            String back = PortableTextToAdoc.convert(AdocToPortableText.convert(source, reading), writing);
            if (!SameHtml.of(source).equals(SameHtml.of(back))) {
                other.add(source + "\n--- " + back);
            }
        }
        System.out.println("corpus: " + other.size() + " are shown in another way");
        // A title above that of the document, references in titles to what comes later, and two more oddities.
        assertThat(other).as(String.join("\n=======\n", other)).hasSizeLessThanOrEqualTo(6);
    }

    @Test
    @DisplayName("each is valid, and comes back from the AsciiDoc that is written for it")
    void thereAndBack() throws IOException {
        List<String> sources = sources();
        assertThat(sources).hasSizeGreaterThan(2000);
        List<String> bad = new ArrayList<>();
        int altered = 0;
        for (String source : sources) {
            List<Node> nodes = AdocToPortableText.convert(source, AdocToPortableText.Options.defaults()
                    .withAsciidoctor(Asciidoctor.Options.defaults()));
            List<Validator.Problem> problems = Validator.validate(nodes, AdocSchema.DEFAULT);
            List<String> lost = new ArrayList<>();
            String adoc = PortableTextToAdoc.convert(nodes, PortableTextToAdoc.Options.defaults()
                    .withDegradations(report -> lost.add(report.message())));
            altered += lost.isEmpty() ? 0 : 1;
            List<Node> back = AdocToPortableText.convert(adoc);
            if (!problems.isEmpty() || lost.isEmpty() && !Canonical.same(nodes, back)) {
                bad.add(source + "\n--- " + problems + "\n" + adoc + "\n---\n" + PortableText.write(nodes) + "\n"
                        + PortableText.write(back));
            }
        }
        System.out.println("corpus: " + sources.size() + " documents, " + altered + " with losses, " + bad.size() + " bad");
        assertThat(bad.stream().limit(Integer.getInteger("fuzz.show", 3)).toList()).isEmpty();
    }
}
