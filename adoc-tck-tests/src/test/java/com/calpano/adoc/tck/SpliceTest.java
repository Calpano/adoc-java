package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Splicing: an edit rewrites only what it touched.
 *
 * <p>A node built in code has no source span, so the writer must render it; every node that still
 * carries its span is copied verbatim. That is what keeps a one-line edit from reformatting the
 * rest of the file.
 */
class SpliceTest {

    private static final String SOURCE =
            """
            = Title
            :toc: macro

            First paragraph, with   odd    spacing.

            [source,java]
            ----
            int x = 1;
            ----

            * one
            * two

            Last paragraph.
            """;

    @Test
    @DisplayName("an unedited document splices back to its exact source")
    void unchangedDocumentIsIdentical() {
        assertThat(AdocWriter.splice(Asciidoc.parse(SOURCE))).isEqualTo(SOURCE);
    }

    @Test
    @DisplayName("replacing one paragraph leaves every other byte untouched")
    void editIsLocal() {
        Document document = Asciidoc.parse(SOURCE);
        List<Block> blocks = new ArrayList<>(document.blocks());

        int index = indexOfParagraphStartingWith(blocks, "First paragraph");
        Block.Paragraph original = (Block.Paragraph) blocks.get(index);
        blocks.set(index, new Block.Paragraph(original.meta(), List.of("Replaced."), null));

        String edited = AdocWriter.splice(document.withBlocks(blocks));

        assertThat(edited).isEqualTo(SOURCE.replace("First paragraph, with   odd    spacing.", "Replaced."));
        assertThat(edited).contains("int x = 1;").contains("* one\n* two");
    }

    @Test
    @DisplayName("a document built entirely in code renders without a source")
    void synthesisedDocumentRenders() {
        Document document =
                Document.of(
                        List.of(
                                new Block.Heading(
                                        com.calpano.adoc.model.BlockMeta.NONE, 0, "=", " ", "Hello", null),
                                new Block.Paragraph(
                                        com.calpano.adoc.model.BlockMeta.gap("\n"),
                                        List.of("Body text."),
                                        null)));
        assertThat(AdocWriter.render(document)).isEqualTo("= Hello\n\nBody text.\n");
    }

    private static int indexOfParagraphStartingWith(List<Block> blocks, String prefix) {
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i) instanceof Block.Paragraph paragraph
                    && !paragraph.lines().isEmpty()
                    && paragraph.lines().get(0).startsWith(prefix)) {
                return i;
            }
        }
        throw new AssertionError("no paragraph starting with " + prefix);
    }
}
