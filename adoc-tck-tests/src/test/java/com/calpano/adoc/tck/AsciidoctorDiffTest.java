package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.IncludeResolver;
import com.calpano.adoc.parser.Processor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Compares what we make of a document with what Asciidoctor makes of it: headers, cross
 * references, admonition labels, and tables.
 *
 * <p>Compares what we make of a table with what Asciidoctor makes of it.
 *
 * <p>{@code spec/} says Asciidoctor is the standard where the specification is silent. This is the
 * test that makes that claim checkable rather than aspirational: it runs
 * {@code scripts/asciidoctor-dump.rb} on each source and compares the two readings -- column count
 * and widths, which rows are head, body and foot, and each cell's text, span and style.
 *
 * <p>It needs Ruby and the {@code asciidoctor} gem, which not every machine has, so it is skipped
 * rather than failed when they are missing. That is a deliberate asymmetry: the gold standard is
 * worth checking wherever it can be, and no build should break for want of a Ruby -- except on CI,
 * which installs both and fails without them.
 *
 * <p>The comparison is of <em>structure</em>. Asciidoctor's cell text has had substitutions applied
 * and ours has not, so the raw source of each cell is compared, not the rendered text.
 */
class AsciidoctorDiffTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path DUMPER = Path.of("..", "scripts", "asciidoctor-dump.rb");

    /** One case per rule in {@code spec/table.adoc} that Asciidoctor can be asked about. */
    private static final List<String> CASES = List.of(
            "|===\n| a | b\n| c | d\n|===\n",
            "|===\n| a | b\n\n| c | d\n|===\n",
            "[options=\"header\"]\n|===\n| a | b\n| c | d\n|===\n",
            "[%header%footer]\n|===\n| a | b\n| c | d\n| e | f\n|===\n",
            "[cols=\"1,2\"]\n|===\n| a | b\n|===\n",
            "[cols=\"3*\"]\n|===\n| a | b | c\n|===\n",
            "[cols=\"<,^,>\"]\n|===\n| a | b | c\n|===\n",
            "[cols=\".<,.^,.>\"]\n|===\n| a | b | c\n|===\n",
            "[cols=\"2\"]\n|===\n| a | b | c | d\n|===\n",
            "[cols=\"a,e,h,l,m,d,s\"]\n|===\n| x | x | x | x | x | x | x\n|===\n",
            "|===\n2+| wide\n| a | b\n|===\n",
            "|===\n.2+| tall | a\n| b\n|===\n",
            "|===\n2.2+| big | x\n| y\n|===\n",
            "|===\nh| head | s| strong\n|===\n",
            "|===\n| a | | c\n|===\n",
            "|===\n| a \\| b\n|===\n",
            "|===\n| a `b | c` d\n|===\n",
            "[separator=;]\n|===\n; a ; b\n|===\n",
            "[format=csv]\n|===\na,b\nc,d\n|===\n",
            ",===\na,b\nc,d\n,===\n",
            "[format=dsv]\n|===\na:b\n|===\n",
            "|===\n| line one\nline two | b\n|===\n",
            "|===\n|    padded   | b\n|===\n",
            "|===\n| a\n|===\n");

    @TestFactory
    Stream<DynamicTest> tablesReadTheSameWayAsciidoctorReadsThem() {
        if (!available()) {
            return notInstalled();
        }
        return CASES.stream()
                .map(source -> DynamicTest.dynamicTest(oneLine(source), () -> compare(source)));
    }

    private void compare(String source) throws Exception {
        JsonNode theirs = dump(source).get("blocks").get(0);
        TableStructure ours = table(source);
        assertThat(ours).as("we did not read a table at all").isNotNull();

        assertThat(ours.columns().size())
                .as("column count")
                .isEqualTo(theirs.get("columns").size());
        for (int i = 0; i < ours.columns().size(); i++) {
            TableStructure.TableColumn column = ours.columns().get(i);
            JsonNode their = theirs.get("columns").get(i);
            assertThat(column.percent())
                    .as("column %d width", i)
                    .isEqualTo(their.get("colpcwidth").asDouble());
            assertThat(column.halign().asgName()).as("column %d halign", i)
                    .isEqualTo(their.get("halign").asString());
            assertThat(column.valign().asgName()).as("column %d valign", i)
                    .isEqualTo(their.get("valign").asString());
            assertThat(column.style() == null ? null : column.style().asgName())
                    .as("column %d style", i)
                    .isEqualTo(their.has("style") ? their.get("style").asString() : null);
        }

        for (TableStructure.RowVariant variant : TableStructure.RowVariant.values()) {
            List<TableStructure.TableRow> mine = ours.rows().stream()
                    .filter(row -> row.variant() == variant)
                    .toList();
            JsonNode their = theirs.get(variant.asgName());
            assertThat(mine.size()).as("%s rows", variant).isEqualTo(their.size());
            for (int r = 0; r < mine.size(); r++) {
                List<TableStructure.TableCell> cells = mine.get(r).cells();
                JsonNode theirCells = their.get(r);
                assertThat(cells.size()).as("%s row %d cell count", variant, r)
                        .isEqualTo(theirCells.size());
                for (int c = 0; c < cells.size(); c++) {
                    TableStructure.TableCell cell = cells.get(c);
                    JsonNode t = theirCells.get(c);
                    String where = "%s row %d cell %d".formatted(variant, r, c);
                    assertThat(cell.text()).as("%s text", where)
                            .isEqualTo(t.has("source") ? t.get("source").asString() : "");
                    assertThat(cell.colspan()).as("%s colspan", where)
                            .isEqualTo(t.has("colspan") ? t.get("colspan").asInt() : 1);
                    assertThat(cell.rowspan()).as("%s rowspan", where)
                            .isEqualTo(t.has("rowspan") ? t.get("rowspan").asInt() : 1);
                    assertThat(cell.style() == null ? null : cell.style().asgName())
                            .as("%s style", where)
                            .isEqualTo(t.has("style") ? t.get("style").asString() : null);
                }
            }
        }
    }

    /** Headers; the rules are in {@code spec/header.adoc}. */
    private static final List<String> HEADERS = List.of(
            "= T\nKismet R. Lee <k@x.org>\n\nBody\n",
            "= T\nKismet Lee\n2.9, October 31, 2021: Fall\n:a: b\n\nBody\n",
            "= T\nA B <a@b>; C D E\nv1\n\nBody\n",
            "= T\nA; B\nLPR55, {x}: A remark\n\nBody\n",
            "= T\nA B\n:a: b\n// c\n1.0: remark only\n\nBody\n",
            "= T\n\nA B\n\nBody\n",
            "= T\n:x: y\n// comment\nA B <a@b.c>\n\nBody\n",
            "= T\n////\nc\n////\nA B\n\nBody\n",
            "// first\n:x: y\n\n= T\nA B\n\nBody\n",
            "= T\nThis is one  sentence of text.\nMore\nmore still\n\nBody\n",
            "= T\nMary_Sue Bront\u00eb <https://x.org>\n\nBody\n",
            "= T\nJ. Doe\n\nBody\n",
            ":email: first@x.org\n= T\nA B <a@b.c>\n\nBody\n",
            "= T\nifdef::no[]\n:x: y\nendif::[]\nA B\n\nBody\n",
            "= T\nifdef::no[]\nNobody\nendif::[]\n\nBody\n",
            "= T\nAuthor");

    @TestFactory
    Stream<DynamicTest> headersReadTheSameWayAsciidoctorReadsThem() {
        return cases(HEADERS, source -> {
            JsonNode theirs = dump(source);
            Processor.Result ours = process(source);
            for (String name : List.of("author", "authors", "email", "author_2", "email_1",
                    "lastname_2", "revnumber", "revdate", "revremark")) {
                JsonNode value = theirs.get("attributes").get(name);
                assertThat(ours.attributes().get(name)).as(name)
                        .isEqualTo(value == null ? null : value.asString());
            }
            List<String> paragraphs = new ArrayList<>();
            theirs.get("blocks").forEach(block -> paragraphs.add(block.get("text").asString()));
            assertThat(ours.document().blocks().stream()
                            .filter(Block.Paragraph.class::isInstance)
                            .map(block -> ((Block.Paragraph) block).text()))
                    .as("what is left for the body")
                    .isEqualTo(paragraphs);
        });
    }

    /** Cross references; the rules are in {@code spec/cross-references.adoc}. */
    private static final List<String> REFERENCES = List.of(
            "xref:other.adoc[T]", "<<other.adoc#,T>>", "<<other.adoc#a,T>>", "<<other#a,T>>",
            "<<other#,T>>", "xref:other[T]", "xref:other.adoc#[T]", "xref:o.adoc#a[T *b*]",
            "<<d.x/other.adoc#,T>>", "xref:d.x/other#a[T]", "<<a.b,T>>", "xref:a.b[T]",
            "xref:x.pdf[T]", "xref:x.pdf#p[T]", "<<x.pdf#p,T>>", "<<#a,T>>", "xref:#a[T]",
            "xref:../u.adoc[T]", "xref:other.asciidoc[T]", "<<other.asciidoc#q,T>>",
            "xref:a.md#b[T]", "xref:foo.adoc#bar.adoc[T]", "xref:other.adoc[]", "xref:o#a[]");

    @TestFactory
    Stream<DynamicTest> referencesGoWhereAsciidoctorSendsThem() {
        return cases(REFERENCES, source ->
                assertThat(HtmlConverter.convert(process(source + "\n").document()))
                        .isEqualTo("<p>" + dump(source).get("blocks").get(0).get("text").asString()
                                + "</p>\n"));
    }

    private static final List<String> LABELS = List.of(
            "NOTE: x", "TIP:\tx", "WARNING:   x", "Note: x", "NOTE:x", "NOTE:\nx", "NOTE: \nx",
            "[TIP]\nNOTE: x", "[foo]\nNOTE: x", "[normal]\nNOTE: x", "[quote]\nNOTE: x",
            "[.r]\n.T\nCAUTION: x", "IMPORTANT: x +\ny", "REMARK: x");

    @TestFactory
    Stream<DynamicTest> admonitionsAreTheOnesAsciidoctorSees() {
        return cases(LABELS, source ->
                assertThat(HtmlConverter.convert(process(source + "\n").document())
                                .contains("admonitionblock"))
                        .isEqualTo("admonition".equals(
                                dump(source).get("blocks").get(0).get("context").asString())));
    }

    /** One test that is skipped, except on CI, where a missing Asciidoctor would go unnoticed. */
    private static Stream<DynamicTest> notInstalled() {
        return Stream.of(DynamicTest.dynamicTest("asciidoctor is not installed", () -> {
            assertThat(System.getenv("CI")).as("CI has no ruby or no asciidoctor gem").isNull();
            Assumptions.assumeTrue(false, "no ruby or no asciidoctor gem; skipping");
        }));
    }

    private interface Check {
        void on(String source) throws Exception;
    }

    private static Stream<DynamicTest> cases(List<String> sources, Check check) {
        if (!available()) {
            return notInstalled();
        }
        return sources.stream().map(
                source -> DynamicTest.dynamicTest(oneLine(source), () -> check.on(source)));
    }

    private static Processor.Result process(String source) {
        return Processor.run(
                Asciidoc.parse(source),
                new Processor.Options(java.util.Map.of(), IncludeResolver.none()));
    }

    private static TableStructure table(String source) {
        for (Block block : Asciidoc.parse(source).blocks()) {
            if (block instanceof Block.Delimited delimited && delimited.table() != null) {
                return delimited.table();
            }
        }
        return null;
    }

    /** Asciidoctor's own reading, as {@code scripts/asciidoctor-dump.rb} prints it. */
    private static JsonNode dump(String source) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("ruby", DUMPER.toString(), "-")
                .redirectErrorStream(false)
                .start();
        process.getOutputStream().write(source.getBytes(StandardCharsets.UTF_8));
        process.getOutputStream().close();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("asciidoctor timed out").isTrue();
        assertThat(process.exitValue()).as("asciidoctor failed on:\n%s", source).isZero();
        return MAPPER.readTree(out);
    }

    private static boolean available() {
        if (!Files.isRegularFile(DUMPER)) {
            return false;
        }
        try {
            Process probe = new ProcessBuilder("ruby", "-e", "require 'asciidoctor'")
                    .redirectErrorStream(true)
                    .start();
            return probe.waitFor(60, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } catch (IOException | InterruptedException absent) {
            return false;
        }
    }

    private static String oneLine(String source) {
        List<String> parts = new ArrayList<>();
        for (String line : source.split("\n")) {
            parts.add(line);
        }
        String joined = String.join(" / ", parts);
        return joined.length() <= 60 ? joined : joined.substring(0, 60) + "...";
    }
}
