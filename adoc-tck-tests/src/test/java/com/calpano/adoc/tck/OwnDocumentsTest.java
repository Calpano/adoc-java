package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Our own documents give Asciidoctor nothing to complain about. What is vendored is not ours. */
class OwnDocumentsTest {

    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

    @Test
    @DisplayName("no message at any level, in any document of this repository")
    void noMessages() throws IOException {
        List<Path> documents;
        try (Stream<Path> files = Files.walk(ROOT)) {
            documents = files.filter(file -> file.toString().endsWith(".adoc"))
                    .filter(file -> !ROOT.relativize(file).toString().matches("(.*/)?(upstream|target|repository|\\..*?)/.*"))
                    // Test corpora are written to provoke a parser, warnings and all.
                    .filter(file -> !ROOT.relativize(file).toString().startsWith("spec/corpus/"))
                    .filter(file -> !ROOT.relativize(file).toString().startsWith("test-data/"))
                    .sorted()
                    .toList();
        }
        assertThat(documents).as("the search is not silently empty").hasSizeGreaterThan(25);
        List<String> messages = new ArrayList<>();
        for (Path document : documents) {
            Asciidoctor.convert(
                    Files.readString(document),
                    Asciidoctor.Options.defaults()
                            .withSafe(Asciidoctor.SafeMode.UNSAFE)
                            .withBaseDir(document.getParent())
                            .withLog(message -> messages.add(ROOT.relativize(document) + ": " + message)));
        }
        assertThat(messages).isEmpty();
    }
}
