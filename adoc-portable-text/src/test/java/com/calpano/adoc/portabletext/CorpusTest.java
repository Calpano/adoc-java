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
