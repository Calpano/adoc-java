package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.cli.Main;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The command line, which is how anybody who is not writing Java reaches any of this.
 *
 * <p>Exit status is part of the interface and is tested as such: 0 when the document came out, 1
 * when it could not, 2 when the command line was wrong. A script has to be able to tell "this
 * document has no graph" from "you typed it wrong", and only the status says which.
 */
class CliTest {

    @Test
    @DisplayName("adoc re-emits the source byte for byte")
    void adocRoundTrips(@TempDir Path dir) throws IOException {
        String source = "= Title\n:v: 2.0\n\nHello {v} with *bold*.\n\n|===\n| a | b\n|===\n";
        Path file = write(dir, source);

        Run run = run("adoc", file.toString());
        assertThat(run.status).isZero();
        assertThat(run.out)
                .as("the parsed document is what round-trips; attributes stay unresolved")
                .isEqualTo(source);
    }

    @Test
    @DisplayName("portable-text and back, and an edit that keeps keys")
    void portableText(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("part.adoc"), "included *line*\n", StandardCharsets.UTF_8);
        Path file = write(dir, "= T\nJane Doe\n\ninclude::part.adoc[]\n");
        Run json = run("portable-text", "--compact", file.toString());
        assertThat(json.status).isZero();
        assertThat(json.out).startsWith("[{\"_type\":\"block\",").contains("\"text\":\"included \"").endsWith("]\n");
        assertThat(json.err).isEmpty();
        assertThat(run("portable-text", "--no-includes", "-q", file.toString()).out).doesNotContain("included");
        Path odd = dir.resolve("odd.adoc");
        Files.writeString(odd, "[source,json:object]\n----\nno object\n----\n");
        Run lossy = run("portable-text", "--failure-level", "WARN", odd.toString());
        assertThat(lossy.status).isOne();
        assertThat(lossy.err).startsWith("AsciiDoc could not be converted without loss:\n- `json:object` stayed code");

        Path stored = dir.resolve("stored.json");
        Files.writeString(stored, json.out);
        Path page = dir.resolve("page.adoc");
        assertThat(run("from-portable-text", stored.toString(), "-o", page.toString()).status).isZero();
        assertThat(Files.readString(page)).isEqualTo("= T\nJane Doe\n\nincluded *line*");
        Files.writeString(page, "= T\nJane Doe\n\nincluded *word*\n");
        assertThat(run("portable-text", "--compact", page.toString(), "--stored", stored.toString()).out)
                .isEqualTo(json.out.replace("\"line\"", "\"word\""));

        Path wrong = dir.resolve("wrong.json");
        Files.writeString(wrong, "[{\"x\":1}]");
        assertThat(run("from-portable-text", wrong.toString()).status).isOne();
        assertThat(run("portable-text", page.toString(), "--stored", wrong.toString()).status).isOne();
        assertThat(run("html", page.toString(), "--stored", stored.toString()).status).isEqualTo(2);
        assertThat(run("portable-text", "--sanitize", page.toString()).status).isEqualTo(2);
    }

    @Test
    @DisplayName("--process flattens includes; attribute references are still written as they were")
    void processFlattensIncludes(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("part.adoc"), "included line\n", StandardCharsets.UTF_8);
        Path file = write(dir, "= T\n:v: 2.0\n\nHello {v}.\n\ninclude::part.adoc[]\n");

        assertThat(run("adoc", file.toString()).out)
                .as("as parsed, the directive is still a directive")
                .contains("include::part.adoc[]");
        String processed = run("adoc", "--process", file.toString()).out;
        assertThat(processed)
                .as("resolved, the directive is replaced by what it pulled in")
                .contains("included line")
                .doesNotContain("include::part.adoc[]");
        assertThat(processed)
                .as("the generator emits each node's own source, so a reference stays as written")
                .contains("{v}");
        assertThat(run("json", "--compact", file.toString()).out)
                .as("the graph is where resolution shows")
                .contains("Hello 2.0.");
    }

    @Test
    @DisplayName("json projects the resolved document, and html renders it")
    void jsonAndHtml(@TempDir Path dir) throws IOException {
        Path file = write(dir, "= T\n:v: 2.0\n\nHello {v}.\n\n|===\n| a | b\n|===\n");

        Run json = run("json", "--compact", file.toString());
        assertThat(json.status).isZero();
        assertThat(json.out).contains("\"name\":\"table\"").contains("Hello 2.0.");

        Run html = run("html", file.toString());
        assertThat(html.status).isZero();
        assertThat(html.out)
                .as("Asciidoctor's HTML")
                .contains("<div class=\"paragraph\">\n<p>Hello 2.0.</p>\n</div>")
                .contains("<table class=\"tableblock");
        assertThat(run("html", "--profile", "eclipse", file.toString()).out)
                .contains("<table>")
                .contains("<p>Hello 2.0.</p>");
        Path rule = write(dir, "a\n\n<<<\n\nb\n");
        assertThat(run("html", rule.toString()).out).contains("<div class=\"page-break\">");
        assertThat(run("html", "--profile", "asciidoctor-2.0", rule.toString()).out)
                .as("what the latest release writes")
                .contains("<div style=\"page-break-after: always;\">");
        assertThat(run("html", "--profile", "other", file.toString()).status).isEqualTo(2);
        assertThat(run("html", "--standalone", file.toString()).out)
                .as("a whole page, not a fragment")
                .contains("<!DOCTYPE html>");
    }

    @Test
    @DisplayName("-a sets an attribute, as it does in Asciidoctor")
    void attributesFromTheCommandLine(@TempDir Path dir) throws IOException {
        Path file = write(dir, "= T\n\n{who}\n");
        assertThat(run("html", "-a", "who=world", file.toString()).out).contains("world");
        assertThat(run("html", "-awho=world", file.toString()).out)
                .as("the joined spelling too")
                .contains("world");
    }

    @Test
    @DisplayName("--sanitize keeps a document's scripts out of the HTML")
    void sanitize(@TempDir Path dir) throws IOException {
        Path file = write(dir, "++++\n<b>b</b><script>alert(1)</script>\n++++\n");
        assertThat(run("html", file.toString()).out).contains("<script>");
        assertThat(run("html", "--sanitize", "--standalone", file.toString()).out)
                .contains("<b>b</b>")
                .doesNotContain("alert");
        assertThat(run("html", "--profile", "eclipse", "--sanitize", file.toString()).out)
                .contains("<b>b</b>")
                .doesNotContain("alert");
        Path evil = write(dir, "= T</title><script>alert(1)</script>\n:docinfo: shared\n:description: \"><script>alert(2)</script>\n:stem:\n\n"
                + "link:javascript:alert(3)[x] pass:[<img src=x onerror=alert(4)>]\n\ninclude::doc.adoc[]\n");
        assertThat(run("html", "--sanitize", "--standalone", evil.toString()).out)
                .doesNotContain("<script")
                .doesNotContain("onerror")
                .doesNotContain("javascript:");
    }

    @Test
    @DisplayName("docbook, and no backend that does not exist")
    void docbook(@TempDir Path dir) throws IOException {
        Path file = write(dir, "= T\n\n== A\n\n((term)) *b*\n");
        assertThat(run("docbook", file.toString()).out).contains("<section xml:id=\"_a\">", "<primary>term</primary>");
        assertThat(run("docbook", "--standalone", file.toString()).out)
                .startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .contains("<article xmlns=\"http://docbook.org/ns/docbook\"");
        assertThat(run("docbook", "--sanitize", file.toString()).status).isEqualTo(2);
        Files.writeString(file, "= cmd(1)\n\n== Name\n\ncmd - does it\n\n== Options\n\n*-a*:: all\n");
        assertThat(run("man", "--standalone", file.toString()).out)
                .contains(".TH \"CMD\" \"1\"", ".SH \"NAME\"\ncmd \\- does it", "\\fB\\-a\\fP");
        Run run = run("html", "-a", "backend=pdf", file.toString());
        assertThat(run.status).isEqualTo(1);
        assertThat(run.err).contains("missing converter for backend 'pdf'");
    }

    @Test
    @DisplayName("dates are the file's, and a byte order mark says what the encoding is")
    void datesAndEncodings(@TempDir Path dir) throws IOException {
        Path file = write(dir, "{docdate} {docyear}\n\ninclude::part.adoc[]\n");
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2020-06-15T12:00:00Z")));
        Files.write(dir.resolve("part.adoc"), "\uFEFFé".getBytes(StandardCharsets.UTF_16BE));
        assertThat(run("html", file.toString()).out).contains("2020-06-15 2020").contains("<p>é</p>");
        Files.write(file, "\uFEFFé".getBytes(StandardCharsets.UTF_16LE));
        assertThat(run("html", file.toString()).out).contains("<p>é</p>");
        Files.write(file, new byte[] {'a', (byte) 0xFF});
        assertThat(run("html", file.toString()).status).isEqualTo(1);
    }

    @Test
    @DisplayName("allow-uri-read reads from the network, and nothing else does")
    void network(@TempDir Path dir) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Map<String, String> pages = Map.of(
                "/a/r.adoc", "first\n\ninclude::sub/p.adoc[tag=t]\n\ninclude::gone.adoc[]\n",
                "/a/sub/p.adoc", "no\n// tag::t[]\npart\n// end::t[]\n",
                "/i.gif", "GIF89a",
                "/noext", "x");
        server.createContext("/", exchange -> {
            String page = pages.get(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Content-Type", "image/x; charset=utf-8");
            byte[] body = page == null ? new byte[0] : page.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(page == null ? 404 : 200, body.length == 0 ? -1 : body.length);
            try (OutputStream to = exchange.getResponseBody()) {
                to.write(body);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            Path file = write(dir, "include::" + url + "/a/r.adoc[]\n\nimage::" + url + "/i.gif[]\n\nimage::" + url
                    + "/noext[]\n\nimage::" + url + "/gone.png[]\n");
            Run refused = run("html", "-a", "data-uri", file.toString());
            assertThat(refused.out).contains("<a href=\"" + url + "/a/r.adoc\"").contains("src=\"" + url + "/i.gif\"");
            assertThat(refused.err).contains("allow-uri-read attribute not enabled");
            Run run = run("html", "-a", "data-uri", "-a", "allow-uri-read", file.toString());
            assertThat(run.out)
                    .contains("<p>first</p>", "<p>part</p>", " - include::gone.adoc[]")
                    .contains("data:image/gif;base64,R0lGODlh", "data:image/x;base64,eA==", url + "/gone.png\"");
            assertThat(run.err)
                    .contains("/a/r.adoc: line 5: include uri not readable: " + url + "/a/gone.adoc")
                    .contains("could not retrieve image data from URI: " + url + "/gone.png");
            Files.writeString(file, ":allow-uri-read:\n\ninclude::" + url + "/a/r.adoc[]\n");
            assertThat(run("html", "-q", file.toString()).out)
                    .as("a document cannot allow itself").contains("<a href=\"" + url);
            assertThat(run("html", "-q", "--sanitize", "-a", "allow-uri-read", file.toString()).out)
                    .as("nor is it read for one that is not trusted").contains("<a href=\"" + url);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("what there is to say about a document goes to stderr, as Asciidoctor says it")
    void messages(@TempDir Path dir) throws IOException {
        Path file = write(dir, "= T\n\n<<no>>\n\ninclude::no.adoc[]\n");
        Run run = run("html", file.toString());
        assertThat(run.status).isZero();
        assertThat(run.err).isEqualTo("asciidoctor: ERROR: doc.adoc: line 5: include file not found: "
                + dir.toAbsolutePath().resolve("no.adoc") + System.lineSeparator());
        assertThat(run("html", "-v", file.toString()).err).contains("asciidoctor: INFO: possible invalid reference: no");
        Run quiet = run("html", "-q", "--failure-level", "error", file.toString());
        assertThat(quiet.err).isEmpty();
        assertThat(quiet.out).as("written all the same").contains("Unresolved directive");
        assertThat(quiet.status).isEqualTo(1);
        assertThat(run("html", "--failure-level", "bad", file.toString()).status).isEqualTo(2);
        assertThat(run("html", "--profile", "eclipse", "-q", "--failure-level", "WARN", file.toString()))
                .satisfies(other -> assertThat(other.err).isEmpty())
                .satisfies(other -> assertThat(other.status).isEqualTo(1));
    }

    @Test
    @DisplayName("a document knows its own name, and attributes from outside reach its references")
    void references(@TempDir Path dir) throws IOException {
        Path file = write(dir, "xref:doc.adoc#x[me] xref:other.adoc[it]\n");
        assertThat(run("html", "-a", "relfilesuffix=/", file.toString()).out)
                .contains("<p><a href=\"#x\">me</a> <a href=\"other/\">it</a></p>\n");
    }

    @Test
    @DisplayName("a document with no graph exits 1 and says why, in a sentence")
    void unprojectableDocumentExitsOne(@TempDir Path dir) throws IOException {
        // A bracketed URL parses as an attribute list and yields a name the schema's pattern
        // cannot express. There is nothing to emit, so the projection refuses -- and a refusal is
        // a fact about the document, not a crash.
        Path file = write(dir, "[https://example.org/x?page=1]\n____\nquoted\n____\n");

        Run json = run("json", file.toString());
        assertThat(json.status).isEqualTo(1);
        assertThat(json.err).contains("cannot project this document");
        assertThat(json.err).doesNotContain("Exception in thread");

        assertThat(run("html", file.toString()).status)
                .as("HTML has no schema to refuse against, so the same document still renders")
                .isZero();
    }

    @Test
    @DisplayName("the command line itself being wrong is a different failure, and says 2")
    void usageErrorsExitTwo() {
        assertThat(run("nope", "file.adoc").status).isEqualTo(2);
        assertThat(run("json", "--nonsense", "file.adoc").status).isEqualTo(2);
        assertThat(run("json").status).as("no file given").isEqualTo(2);
        assertThat(run().status).as("nothing at all").isEqualTo(2);

        Run help = run("--help");
        assertThat(help.status).as("asking for help is not an error").isZero();
        assertThat(help.out).contains("adoc json FILE");
    }

    @Test
    @DisplayName("a file that is not there is reported, not thrown")
    void missingFileExitsOne() {
        Run run = run("html", "no-such-file.adoc");
        assertThat(run.status).isEqualTo(1);
        assertThat(run.err).contains("cannot read");
    }

    private static Path write(Path dir, String source) throws IOException {
        Path file = dir.resolve("doc.adoc");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        return file;
    }

    private record Run(int status, String out, String err) {}

    private static Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = Main.run(
                args,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(status, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
}
