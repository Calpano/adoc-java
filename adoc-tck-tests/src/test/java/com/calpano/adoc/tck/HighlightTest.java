package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.cli.Main;
import com.calpano.adoc.highlight.TextMateExtension;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Source code with colours: Asciidoctor's HTML for Rouge, with tokens from TextMate grammars. */
class HighlightTest {

    private static final Pattern SPAN = Pattern.compile("<span\\b[^>]*>|</span>");
    private static final Pattern TOKEN_SPAN =
            Pattern.compile("<span class=\"(?!hll|eop)[a-z0-9]{1,3}\">|<span style=\"[^\"]*\">");

    private static String convert(String source, Asciidoctor.Options options) {
        Extensions extensions = new Extensions();
        new TextMateExtension().register(extensions);
        return Asciidoctor.convert(source, options.withExtensions(extensions));
    }

    private static String convert(String source) {
        return convert(":source-highlighter: rouge\n\n" + source,
                Asciidoctor.Options.defaults().withSafe(Asciidoctor.SafeMode.SAFE));
    }

    /** HTML without the tokens, which are not Rouge's, and with them a line end that depends on the last one. */
    private static String withoutTokens(String html) {
        StringBuilder out = new StringBuilder();
        Deque<Boolean> kept = new ArrayDeque<>();
        Matcher span = SPAN.matcher(html);
        int at = 0;
        while (span.find()) {
            out.append(html, at, span.start());
            at = span.end();
            boolean keep;
            if (span.group().equals("</span>")) {
                keep = kept.isEmpty() || kept.pop();
            } else {
                keep = !TOKEN_SPAN.matcher(span.group()).matches();
                kept.push(keep);
            }
            if (keep) {
                out.append(span.group());
            }
        }
        return out.append(html.substring(at)).toString().replace("\n</code></pre>", "</code></pre>");
    }

    @ParameterizedTest
    @EnumSource(names = {"MAIN", "V2_0"})
    @DisplayName("all but the tokens is as with Rouge: line numbers, marked lines, callouts, styles")
    void asWithRouge(Asciidoctor.Version version) throws IOException {
        JsonNode cases = new ObjectMapper()
                .readTree(Path.of("..", "upstream", "asciidoctor", "highlight.json").toFile());
        assertThat(cases).hasSize(200);
        for (JsonNode it : cases) {
            String source = it.get("input").asText();
            String expected = it.get(version == Asciidoctor.Version.MAIN ? "main" : "release").asText();
            String actual = convert(source, Asciidoctor.Options.defaults()
                    .withSafe(Asciidoctor.SafeMode.SAFE).withVersion(version));
            assertThat(withoutTokens(actual)).as(source).isEqualTo(withoutTokens(expected));
        }
    }

    @Test
    @DisplayName("a language that is not known, and none at all, stay plain")
    void unknownLanguage() {
        assertThat(convert("[source,nope]\n----\nint <1>\n----\n")).contains("<code data-lang=\"nope\">int <b class");
        assertThat(convert("[source]\n----\na & b\n----\n"))
                .contains("<pre class=\"rouge highlight\"><code>a &amp; b</code></pre>");
    }

    @Test
    @DisplayName("the page has the style, when something needs it")
    void stylesheet() {
        Asciidoctor.Options page = Asciidoctor.Options.defaults()
                .withSafe(Asciidoctor.SafeMode.SAFE).withStandalone(true);
        String code = "[source,java]\n----\nint x;\n----\n";
        assertThat(convert(":source-highlighter: rouge\n:rouge-style: monokai\n\n" + code, page))
                .contains("<style>\npre.rouge table td { padding: 5px; }").contains("#75715e");
        assertThat(convert(":source-highlighter: textmate\n:linkcss:\n\n" + code, page))
                .contains("<link rel=\"stylesheet\" href=\"./rouge-github.css\">");
        assertThat(convert(":source-highlighter: rouge\n\ntext", page)).doesNotContain("pre.rouge .k");
        assertThat(convert(":source-highlighter: rouge\n:rouge-css: style\n\n" + code, page))
                .contains("<span style=\"color: #").doesNotContain("pre.rouge .k");
    }

    @Test
    @DisplayName("a document that is not trusted gets no highlighter, as with Asciidoctor")
    void secure() {
        assertThat(convert(":source-highlighter: rouge\n\n[source,java]\n----\nint x;\n----\n",
                Asciidoctor.Options.defaults())).doesNotContain("rouge");
    }

    @Test
    @DisplayName("the command line has it without being asked")
    void commandLine(@TempDir Path dir) throws IOException {
        Path file = Files.writeString(dir.resolve("a.adoc"),
                ":source-highlighter: rouge\n\n[source,java]\n----\nint x;\n----\n");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Main.run(new String[] {"html", file.toString()}, new PrintStream(out), new PrintStream(out));
        assertThat(out.toString(StandardCharsets.UTF_8))
                .contains("<span class=\"kt\">int</span> x<span class=\"p\">;</span>");
    }
}
