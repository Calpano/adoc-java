package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Document;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.asciidoctor.Nodes;
import com.calpano.adoc.asciidoctor.Section;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Extensions do what the same ones in Ruby do: {@code page.html} is what Asciidoctor made of
 * {@code document.txt} with {@code extensions.rb}, and what it logged.
 */
class ExtensionsTest {

    private static final Path FILES = Path.of("src", "test", "resources", "asciidoctor", "extensions");

    private static Extensions extensions() {
        Extensions all = new Extensions();
        all.preprocessor((document, reader) -> reader.setLines(
                reader.lines().stream().map(line -> line.replaceFirst("REPLACE", "replaced")).toList()));
        all.treeProcessor(document -> document.find("paragraph")
                .forEach(block -> block.lines().replaceAll(line -> line.replaceFirst("again", "AGAIN"))));
        all.postprocessor((document, output) -> output.replaceFirst("replaced", "REPLACED"));
        all.docinfo("head", document -> "<meta name=\"x\">");
        all.docinfo("footer", document -> "<!-- foot -->");
        all.include((document, target) -> target.endsWith(".thing"), (document, reader, target, attributes) ->
                reader.pushInclude(
                        List.of("line a={a}", "from " + target + " " + attributes.str("a")), target, target, 1, attributes));
        all.block("shout", (parent, reader, attributes) -> {
                    List<String> lines = new ArrayList<>(reader.readLines().stream().map(String::toUpperCase).toList());
                    lines.add("t=" + attributes.str("times", "") + " v=" + attributes.str("vol") + " c="
                            + attributes.str("cloaked-context"));
                    return Nodes.block(parent, "paragraph", lines, attributes);
                })
                .contexts("paragraph", "example", "open")
                .contentModel("simple")
                .positional("times")
                .defaults(Map.of("vol", "1"));
        all.block("wrap", (parent, reader, attributes) -> {
                    Block block = Nodes.block(parent, "open", List.of(), Map.of("role", "wrapped"));
                    return Nodes.parse(block, reader.readLines());
                })
                .contexts("open");
        all.block("gone", (parent, reader, attributes) -> null).contexts("listing");
        all.block("capt", (parent, reader, attributes) -> {
                    List<String> lines = new ArrayList<>(reader.readLines());
                    lines.add("# more");
                    return Nodes.block(parent, "listing", lines, attributes);
                })
                .contexts("listing")
                .contentModel("verbatim");
        all.inlineMacro("emo", (parent, target, attributes) ->
                Nodes.quoted(parent, "strong", "(" + target + attributes.str("size", "") + ")", null));
        all.inlineMacro("label", (parent, target, attributes) ->
                        Nodes.quoted(parent, "unquoted", "<b>" + target + "|" + attributes.str("text") + "</b>", null))
                .shortFormat()
                .contentModel("text");
        all.inlineMacro("gh", (parent, target, attributes) -> Nodes.link(parent, "http://x/" + target, "#" + target, null))
                .pattern(Pattern.compile("gh#(\\d+)"));
        all.blockMacro("gist", (parent, target, attributes) -> target.equals("none")
                ? null
                : Nodes.block(parent, "pass",
                        List.of("<script src=\"" + target + "\" lang=\"" + attributes.str("lang") + "\"></script>"),
                        attributes));
        all.blockMacro("text", (parent, target, attributes) ->
                        Nodes.block(parent, "paragraph", List.of(target + "=" + attributes.str("text") + " *b*"), Map.of()))
                .contentModel("text");
        return all;
    }

    @Test
    @DisplayName("extensions of every kind do what they do in Ruby")
    void sameAsInRuby() throws IOException {
        List<String> lines = new ArrayList<>();
        String html = Asciidoctor.convert(
                Files.readString(FILES.resolve("document.txt")),
                Asciidoctor.Options.defaults()
                        .withSafe(Asciidoctor.SafeMode.SAFE)
                        .withStandalone(true)
                        .withAttributes(Map.of("linkcss", "", "reproducible", ""))
                        .withExtensions(extensions())
                        .withLog(message -> lines.add("LOG " + message.severity() + " " + message.location() + ": "
                                + message.text())));
        lines.addFirst(html);
        assertThat(String.join("\n", lines)).isEqualTo(Files.readString(FILES.resolve("page.html")).strip());
    }

    @Test
    @DisplayName("a document can be looked at, and built on")
    void nodes() {
        Document document = Asciidoctor.load(
                "= T\n\n== A\n\n* one\n** two\n\nterm:: text\n", Asciidoctor.Options.defaults());
        assertThat(document.doctitle(false, false)).isEqualTo("T");
        assertThat(document.sections()).extracting(Section::title).containsExactly("A");
        assertThat(document.find("list_item")).hasSize(4);
        Section section = document.sections().getFirst();
        Section added = Nodes.section(section, "Added", Map.of("role", "r"));
        added.add(Nodes.image(added, Map.of("target", "a_b.png", "title", "An image")));
        section.add(added);
        assertThat(document.convert())
                .contains("<div class=\"sect2 r\">\n<h3 id=\"_added\">Added</h3>")
                .contains("<img src=\"a_b.png\" alt=\"a b\">")
                .contains("<div class=\"title\">Figure 1. An image</div>");
        assertThatThrownBy(() -> new Extensions().block("no name", (p, r, a) -> null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
