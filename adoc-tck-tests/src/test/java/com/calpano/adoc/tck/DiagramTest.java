package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.cli.Main;
import com.calpano.adoc.diagram.Diagrams;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Diagrams, with the HTML, file names and messages of asciidoctor-diagram 3.2.1. */
class DiagramTest {

    @TempDir
    Path dir;

    private final List<String> log = new ArrayList<>();

    private String convert(String source) {
        return convert(source, Asciidoctor.SafeMode.UNSAFE);
    }

    private String convert(String source, Asciidoctor.SafeMode safe) {
        Extensions extensions = new Extensions();
        new Diagrams().register(extensions);
        return Asciidoctor.convert(
                source,
                Asciidoctor.Options.defaults()
                        .withSafe(safe)
                        .withBaseDir(dir)
                        .withAttributes(Map.of("outdir", dir.resolve("out").toString(), "imagesdir", "img"))
                        .withExtensions(extensions)
                        .withLog(message -> log.add(message.toString())));
    }

    private byte[] image(String name) throws IOException {
        return Files.readAllBytes(dir.resolve("out/img").resolve(name));
    }

    @Test
    @DisplayName("Mermaid, by a command that is told what to do, in the page, and by a server")
    void mermaid() throws IOException {
        Path mmdc = Files.writeString(dir.resolve("mmdc"), """
                #!/bin/sh
                while [ $# -gt 0 ]; do case "$1" in -i) in="$2";; -o) out="$2";; esac; shift; done
                (echo '<svg width="40" height="20">'; cat "$in"; echo '</svg>') > "$out"
                """);
        assumeThat(mmdc.toFile().setExecutable(true)).isTrue();
        assertThat(convert(":mmdc: " + mmdc + "\n\n.T\n[mermaid,m,svg,scale=2]\n----\ngraph TD; A-->B\n----\n"))
                .contains("<img src=\"img/m.svg\" alt=\"m\" width=\"40\" height=\"20\">", "Figure 1. T");
        assertThat(new String(image("m.svg"), java.nio.charset.StandardCharsets.UTF_8)).contains("graph TD; A-->B");
        assertThat(log).isEmpty();
        assertThat(convert("[mermaid,format=client]\n----\nA-->B\n----\n", Asciidoctor.SafeMode.SECURE))
                .contains("<pre class=\"mermaid\">\nA--&gt;B\n</pre>");
        assertThat(convert(":kroki-server-url: https://kroki.example\n\n[mermaid]\n----\nA-->B\n----\n"))
                .containsPattern("<img src=\"https://kroki.example/mermaid/svg/[\\w-]+=*\" alt=\"Diagram\">");
        assertThat(convert(":mmdc: none\n\n[mermaid,x]\n----\nA\n----\n"))
                .containsAnyOf("Could not find the 'mmdc' executable", "img/x.png");
    }

    @Test
    @DisplayName("a PlantUML block becomes an image")
    void plantUml() throws IOException {
        assertThat(convert(".My diagram\n[plantuml,seq]\n----\nAlice -> Bob: hi\n----\n"))
                .containsPattern("<div class=\"imageblock\">\n<div class=\"content\">\n"
                        + "<img src=\"img/seq.png\" alt=\"seq\" width=\"\\d+\" height=\"\\d+\">\n</div>\n"
                        + "<div class=\"title\">Figure 1. My diagram</div>\n</div>");
        assertThat(image("seq.png")).startsWith(0x89, 'P', 'N', 'G');
        assertThat(convert("[plantuml]\n----\n@startuml\nA -> B\n@enduml\n----\n"))
                .as("named after what is in it")
                .contains("img/diag-plantuml-md5-");
        assertThat(convert("[plantuml,c,svg]\n....\nclass A\nclass B\nA --> B\n....\n")).contains("img/c.svg");
        assertThat(new String(image("c.svg"))).contains("<svg").doesNotContain("<!--");
        assertThat(convert("[plantuml,t,txt]\n----\nA -> B\n----\n")).contains("<div class=\"literalblock\">").contains("│A│");
        assertThat(convert("[plantuml,i,svg,opts=inline]\n----\nA -> B\n----\n")).contains("<svg ").doesNotContain("<img");
        assertThat(convert("[salt]\n----\n{\n  [OK]\n}\n----\n")).contains("img/diag-salt-md5-");
        assertThat(log).isEmpty();
    }

    @Test
    @DisplayName("macros draw files, and includes are read from where the file is")
    void macros() throws IOException {
        Files.createDirectories(dir.resolve("d"));
        Files.writeString(dir.resolve("d/style.iuml"), "title Included\n");
        Files.writeString(dir.resolve("d/ext.puml"), "@startuml\n!include style.iuml\nX -> Y\n@enduml\n");
        assertThat(convert("plantuml::d/ext.puml[svg,role=r]\n"))
                .contains("<div class=\"imageblock r\">", "<img src=\"img/ext.svg\" alt=\"Diagram\"");
        assertThat(new String(image("ext.svg"))).contains("Included");
        assertThat(convert("x plantuml:d/ext.puml[svg] y\n")).contains("<span class=\"image\"><img src=\"img/ext.svg\"");
    }

    @Test
    @DisplayName("what has not changed is not drawn again, what has is")
    void cache() throws IOException {
        Files.writeString(dir.resolve("s.iuml"), "title One\n");
        String source = "[plantuml,x,svg]\n----\n!include s.iuml\nA -> B\n----\n";
        String html = convert(source);
        Path image = dir.resolve("out/img/x.svg");
        FileTime before = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(image, before);
        assertThat(convert(source)).isEqualTo(html);
        assertThat(Files.getLastModifiedTime(image)).isEqualTo(before);
        Files.writeString(dir.resolve("s.iuml"), "title Two\n");
        convert(source);
        assertThat(Files.readString(image)).contains("Two");
        assertThat(Files.readString(dir.resolve("out/.asciidoctor/diagram/x.svg.cache"))).startsWith("{\"checksum\":");
    }

    @Test
    @DisplayName("what cannot be drawn is shown, with the reason")
    void failures() {
        assertThat(convert("x\n\n[plantuml]\n----\nA -> B\nthis is not valid\n----\n"))
                .contains("<pre>Failed to generate image: PlantUML preprocessing failed: [From &lt;input&gt; (line 3) ]");
        assertThat(log.getFirst()).startsWith("ERROR: <stdin>: line 4: Failed to generate image: PlantUML");
        assertThat(convert("plantuml::none.puml[]\n")).contains("No such file or directory");
        assertThat(convert("[plantuml,a,gif]\n----\nA -> B\n----\n"))
                .contains("plantuml does not support output format gif");
    }

    @Test
    @DisplayName("nothing is drawn, and no file written, for a document that is not trusted")
    void notTrusted() {
        assertThat(convert("[plantuml]\n----\nA -> B\n----\n", Asciidoctor.SafeMode.SECURE)).contains("not trusted");
        assertThat(dir.resolve("out")).doesNotExist();
    }

    @Test
    @DisplayName("Graphviz draws with its own command")
    void graphviz() throws IOException {
        boolean installed = Stream.of(System.getenv("PATH").split(File.pathSeparator))
                .anyMatch(entry -> Files.isExecutable(Path.of(entry, "dot")));
        assertThat(installed || System.getenv("CI") == null).as("CI has no Graphviz").isTrue();
        assumeThat(installed).isTrue();
        assertThat(convert("[graphviz,g,svg]\n----\ndigraph g { a -> b }\n----\n")).contains("img/g.svg");
        assertThat(new String(image("g.svg"))).contains("<svg");
    }

    @Test
    @DisplayName("the command line draws when it is told to, next to the page it writes")
    void commandLine() throws IOException {
        Path file = Files.writeString(dir.resolve("doc.adoc"), "[plantuml,seq]\n----\nA -> B\n----\n");
        String page = dir.resolve("page/doc.html").toString();
        assertThat(Main.run(new String[] {"html", "-r", "asciidoctor-diagram", "-o", page, file.toString()},
                        System.out, System.err))
                .isZero();
        assertThat(Path.of(page)).content().contains("<img src=\"seq.png\"");
        assertThat(dir.resolve("page/seq.png")).exists();
        assertThat(Main.run(new String[] {"html", "-r", "asciidoctor-diagram", "--sanitize", file.toString()},
                        System.out, System.err))
                .isEqualTo(2);
        assertThat(Main.run(new String[] {"html", "-r", "other", file.toString()}, System.out, System.err)).isEqualTo(1);
    }
}
