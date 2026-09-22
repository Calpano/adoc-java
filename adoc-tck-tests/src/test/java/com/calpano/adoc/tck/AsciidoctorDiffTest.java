package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.parser.Asciidoc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * Compares what we make of a table with what Asciidoctor makes of it.
 *
 * <p>{@code spec/} says Asciidoctor is the standard where the specification is silent. This is the
 * test that makes that claim checkable rather than aspirational: it runs
 * {@code scripts/asciidoctor-dump.rb} on each source and compares the two readings -- column count
 * and widths, which rows are head, body and foot, and each cell's text, span and style.
 *
 * <p>It needs Ruby and the {@code asciidoctor} gem, which not every machine has, so it is skipped
 * rather than failed when they are missing. That is a deliberate asymmetry: the gold standard is
 * worth checking wherever it can be, and no build should break for want of a Ruby.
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
            return Stream.of(DynamicTest.dynamicTest(
                    "asciidoctor is not installed",
                    () -> Assumptions.assumeTrue(false, "no ruby or no asciidoctor gem; skipping")));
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
                    .isEqualTo(their.get("halign").asText());
            assertThat(column.valign().asgName()).as("column %d valign", i)
                    .isEqualTo(their.get("valign").asText());
            assertThat(column.style() == null ? null : column.style().asgName())
                    .as("column %d style", i)
                    .isEqualTo(their.has("style") ? their.get("style").asText() : null);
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
                            .isEqualTo(t.has("source") ? t.get("source").asText() : "");
                    assertThat(cell.colspan()).as("%s colspan", where)
                            .isEqualTo(t.has("colspan") ? t.get("colspan").asInt() : 1);
                    assertThat(cell.rowspan()).as("%s rowspan", where)
                            .isEqualTo(t.has("rowspan") ? t.get("rowspan").asInt() : 1);
                    assertThat(cell.style() == null ? null : cell.style().asgName())
                            .as("%s style", where)
                            .isEqualTo(t.has("style") ? t.get("style").asText() : null);
                }
            }
        }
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
