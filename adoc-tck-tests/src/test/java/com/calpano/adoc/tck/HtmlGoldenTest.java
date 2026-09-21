package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.IncludeResolver;
import com.calpano.adoc.parser.Processor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Golden files for the HTML converter: milestone M7.
 *
 * <p>Nothing about this output is normative — the specification mandates no output format — so the
 * thing worth testing is not that it matches somebody else's HTML but that it does not change
 * without somebody deciding it should. Each {@code .adoc} under {@code src/test/resources/html}
 * has a sibling {@code .html}; the pair is the record.
 *
 * <p>Run {@code mvn test -Dgolden.update=true} to rewrite the expectations after a deliberate
 * change, and read the diff before committing it. That is the whole workflow.
 */
class HtmlGoldenTest {

    private static final Path CORPUS = Path.of("src", "test", "resources", "html");
    private static final boolean UPDATE = Boolean.getBoolean("golden.update");

    @TestFactory
    Stream<DynamicTest> corpusRendersToItsGoldenFile() throws IOException {
        List<Path> sources = sources();
        assertThat(sources).as("the golden corpus is not silently empty").isNotEmpty();
        return sources.stream()
                .map(
                        source ->
                                DynamicTest.dynamicTest(
                                        source.getFileName().toString(), () -> compare(source)));
    }

    private void compare(Path source) throws IOException {
        String text = Files.readString(source, StandardCharsets.UTF_8);
        String actual = HtmlConverter.convert(resolve(text));
        Path golden = Path.of(source.toString().replaceAll("\\.adoc$", ".html"));
        if (UPDATE) {
            Files.writeString(golden, actual, StandardCharsets.UTF_8);
            return;
        }
        assertThat(Files.isRegularFile(golden))
                .withFailMessage(
                        () ->
                                golden
                                        + " does not exist. Run mvn test -Dgolden.update=true and"
                                        + " read the diff.")
                .isTrue();
        assertThat(actual)
                .withFailMessage(
                        () ->
                                "the HTML for "
                                        + source.getFileName()
                                        + " changed. If that is what you meant, rerun with"
                                        + " -Dgolden.update=true and commit the diff.\n\n"
                                        + actual)
                .isEqualTo(Files.readString(golden, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("a page is the fragment inside a standalone document titled after it")
    void page() {
        String page = HtmlConverter.page(resolve("= The Title\n\nBody.\n"));
        assertThat(page)
                .startsWith("<!DOCTYPE html>\n")
                .contains("<title>The Title</title>")
                .contains("<h1>The Title</h1>")
                .endsWith("</body>\n</html>\n");
    }

    @Test
    @DisplayName("a document with no title still makes a page")
    void untitledPage() {
        assertThat(HtmlConverter.page(resolve("Body.\n"))).contains("<title>Untitled</title>");
    }

    /** Parsed and resolved, which is how the converter is meant to be used. */
    private static com.calpano.adoc.model.Document resolve(String source) {
        return Processor.run(
                        Asciidoc.parse(source),
                        new Processor.Options(Map.of(), IncludeResolver.of(Map.of())))
                .document();
    }

    private static List<Path> sources() throws IOException {
        if (!Files.isDirectory(CORPUS)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(CORPUS)) {
            return files.filter(p -> p.toString().endsWith(".adoc")).sorted().toList();
        }
    }
}
