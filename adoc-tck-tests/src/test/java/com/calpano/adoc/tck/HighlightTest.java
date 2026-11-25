package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.asciidoctor.Highlighter;
import com.calpano.adoc.cli.Main;
import com.calpano.adoc.highlight.TextMate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.eclipse.tm4e.core.internal.oniguruma.OnigScanner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Source code with colours: Asciidoctor's HTML for Rouge, with tokens from TextMate grammars. */
class HighlightTest {

    private static final Path RESOURCES =
            Path.of("..", "adoc-highlight", "src", "main", "resources", "com", "calpano", "adoc", "highlight");
    private static final Pattern SPAN = Pattern.compile("<span\\b[^>]*>|</span>");
    private static final Pattern TOKEN_SPAN =
            Pattern.compile("<span class=\"(?!hll|eop)[a-z0-9]{1,3}\">|<span style=\"[^\"]*\">");

    private static String convert(String source, Asciidoctor.Options options) {
        Extensions extensions = new Extensions();
        new TextMate().register(extensions);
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
    @DisplayName("the regex engine takes every pattern of every grammar")
    void patterns() throws IOException {
        Map<String, String> bad = new TreeMap<>();
        int[] count = {0};
        try (var files = Files.list(RESOURCES.resolve("grammars"))) {
            for (Path file : files.toList()) {
                check(new ObjectMapper().readTree(file.toFile()), file.getFileName().toString(), bad, count);
            }
        }
        assertThat(bad).isEmpty();
        assertThat(count[0]).isGreaterThan(5000);
    }

    private static void check(JsonNode node, String file, Map<String, String> bad, int[] count) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                boolean end = entry.getKey().equals("end") || entry.getKey().equals("while");
                if (entry.getValue().isTextual() && (end || entry.getKey().matches("match|begin"))) {
                    count[0]++;
                    // Here the end may refer to what the begin has found.
                    String pattern = entry.getValue().asText();
                    try {
                        new OnigScanner(List.of(end ? pattern.replaceAll("\\\\\\d+", "x") : pattern));
                    } catch (RuntimeException e) {
                        bad.put(file, pattern + ": " + e);
                    }
                }
                if (entry.getKey().toLowerCase().endsWith("captures") && !entry.getValue().isObject()) {
                    bad.put(file, entry.getKey() + ": " + entry.getValue());
                }
            });
        }
        node.forEach(child -> check(child, file, bad, count));
    }

    @Test
    @DisplayName("every language takes any text and gives it back")
    void everyLanguage() throws IOException {
        TextMate textMate = new TextMate();
        String source = "<?php x = \"a ${b}\"; // c\n/* d */ <e f='g'>{{h}} # i</e>\n\n$ ls | grep -v \"\\n\" 'ü😀'\n"
                + "GET / HTTP/1.1\nfunc f(x: Int) -> {\n  key: [1, 2.5, 0xff, null, true]\n}\n# *a* `b`\n";
        for (String language : Files.readString(RESOURCES.resolve("languages.tsv")).lines()
                .flatMap(line -> Pattern.compile(" ").splitAsStream(line.split("\t")[2])).toList()) {
            List<List<Highlighter.Token>> tokens = textMate.tokens(source, language);
            assertThat(tokens.stream()
                            .map(line -> line.stream().map(Highlighter.Token::text).collect(Collectors.joining()))
                            .collect(Collectors.joining("\n")))
                    .as(language).isEqualTo(source);
            boolean colours = tokens.stream().flatMap(List::stream).anyMatch(token -> token.kind() != null);
            assertThat(colours || language.matches("cpp_embedded_latex|source\\..*|git-.*|jsonl|diff|patch|.*regex.*"))
                    .as(language + " has tokens").isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
        "java | int x = 1; // c | kt:int o:= mi:1 p:; c1:// c",
        "java | return \"a\\n\"; | k:return s2:\"a se:\\n s2:\" p:;",
        "json | {\"a\": [true, 1]} | p:{ nl:\"a\" p::  p:[ kc:true p:, mi:1 p:]}",
        "bash | echo \"$X\" # c | nb:echo s2:\" nv:$X s2:\" c1:# c",
        "xml | <a b=\"c\"/> | nt:<a na:b s2:\"c\" nt:/>",
        "yaml | a: b | na:a p:: s:b",
        "sql | SELECT 1 -- c | k:SELECT mi:1 c1:-- c",
        "python | def f(): # c | kd:def nf:f p:(): c1:# c",
    })
    void tokens(String language, String source, String expected) {
        List<String> found = new ArrayList<>();
        for (Highlighter.Token token : new TextMate().tokens(source.strip(), language).getFirst()) {
            if (token.kind() != null) {
                found.add(token.kind() + ":" + token.text().strip());
            }
        }
        assertThat(String.join(" ", found)).isEqualTo(expected.strip().replace(":  ", ": "));
    }

    @Test
    @DisplayName("characters outside the basic plane are not cut in two, nor is what follows them")
    void supplementary() {
        assertThat(new TextMate().tokens("<b>\ud83d\udca1 \ud835\udc9c</b>", "html").getFirst())
                .extracting(Highlighter.Token::text).containsExactly("<b>", "\ud83d\udca1 \ud835\udc9c", "</b>");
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
