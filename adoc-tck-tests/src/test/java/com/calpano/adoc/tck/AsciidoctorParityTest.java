package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListKind;
import com.calpano.adoc.model.MacroForm;
import com.calpano.adoc.model.SpanVariant;
import com.calpano.adoc.model.TableStructure.CellStyle;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.BlockMacros;
import com.calpano.adoc.parser.TagMarkers;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Places where the lossless model read AsciiDoc differently from Asciidoctor, each found by
 * anonymizing a corpus and seeing a feature come or go, and each now read as Asciidoctor reads
 * it. Every case also comes back from the model byte for byte.
 */
class AsciidoctorParityTest {

    private static Document parse(String source) {
        Document document = Asciidoc.parse(source);
        assertThat(AdocWriter.render(document)).as("round trip").isEqualTo(source);
        return document;
    }

    private static Block first(String source) {
        return parse(source).blocks().get(0);
    }

    private static List<Inline> inlines(String source) {
        return ((Block.Paragraph) first(source)).inlines();
    }

    @Test
    void anAdmonitionLabelIsKnownToTheModel() {
        assertThat(((Block.Paragraph) first("NOTE: Mind the gap.\n")).admonitionLabel()).isEqualTo("NOTE: ");
        assertThat(((Block.Paragraph) first("[verse]\nNOTE: a line\n")).admonitionLabel()).isNull();
    }

    @Test
    void aDirectiveInAListingIsKnownToTheModel() {
        Block.Delimited listing = (Block.Delimited) first("----\ninclude::part.adoc[]\ncode\n----\n");
        assertThat(listing.directives()).extracting(Block.Macro::name).containsExactly("include");
    }

    @Test
    void aSpanCarriesItsAttributeList() {
        Inline.Span span = (Inline.Span) inlines("[.underline]#text#\n").get(0);
        assertThat(span.variant()).isEqualTo(SpanVariant.MARK);
        assertThat(span.attrs().roles()).containsExactly("underline");
        assertThat(span.span().start()).isZero();
    }

    @Test
    void aCounterIsAnAttributeReference() {
        Inline.AttributeRef ref = (Inline.AttributeRef) inlines("{counter:index:1}\n").get(0);
        assertThat(ref.function()).isEqualTo("counter");
        assertThat(ref.attribute()).isEqualTo("index");
        assertThat(ref.argument()).isEqualTo("1");
    }

    @Test
    void aChecklistItemHasACheckbox() {
        Block.ListBlock list = (Block.ListBlock) first("* [x] done\n* [ ] open\n* plain\n");
        assertThat(list.items()).extracting(i -> i.checkbox()).containsExactly("[x] ", "[ ] ", null);
    }

    @Test
    void aFileUrlIsAnAutolink() {
        Inline.Macro link = (Inline.Macro) inlines("see file:///tmp/a.txt now\n").get(1);
        assertThat(link.form()).isEqualTo(MacroForm.AUTOLINK);
    }

    @Test
    void anAttributeLineEndsAParagraph() {
        Document document = parse("Before:\n[stem]\n++++\nx\n++++\n");
        assertThat(((Block.Paragraph) document.blocks().get(0)).lines()).containsExactly("Before:");
        assertThat(document.blocks().get(1).meta().style()).isEqualTo("stem");
    }

    @Test
    void aRomanMarkerStartsAList() {
        Block.ListBlock list = (Block.ListBlock) first("i) one\nii) two\n");
        assertThat(list.kind()).isEqualTo(ListKind.ORDERED);
        assertThat(list.items()).hasSize(2);
    }

    @Test
    void metadataReachesOverABlankLine() {
        Block block = first("[NOTE]\n\nRemember.\n");
        assertThat(block).isInstanceOf(Block.Paragraph.class);
        assertThat(block.meta().style()).isEqualTo("NOTE");
    }

    @Test
    void aBlockEndsAtTheClosingDelimiterOfTheBlockAroundIt() {
        Document document = parse("****\n|===\n|a\n****\n\nAfter.\n");
        Block.Delimited sidebar = (Block.Delimited) document.blocks().get(0);
        assertThat(sidebar.closeDelimiter()).isEqualTo("****");
        assertThat(document.blocks().get(1)).isInstanceOf(Block.Paragraph.class);
    }

    @Test
    void colsMaySeparateWithSemicolonsAndGiveWidthsInPercent() {
        Block.Delimited table = (Block.Delimited) first("[cols=\"25%a;75%a\"]\n|===\n|one |two\n|===\n");
        assertThat(table.table().columns()).hasSize(2).allMatch(c -> c.style() == CellStyle.ASCIIDOC);
    }

    @Test
    void aContinuationEndsAParagraphThatAListItemHolds() {
        Block.ListBlock list = (Block.ListBlock) first(". One\n+\nPara\n+\n--\n* a\n--\n");
        assertThat(list.items().get(0).attachments()).hasSize(2);
    }

    @Test
    void theTextOfAMacroMaySpanLines() {
        assertThat(inlines("xref:a.adoc#b[two\nlines]\n").get(0)).isInstanceOf(Inline.Ref.class);
    }

    @Test
    void aCrossReferenceTargetMayStartWithAColon() {
        assertThat(((Inline.Ref) inlines("See xref::page.adoc[] here.\n").get(1)).target()).isEqualTo(":page.adoc");
    }

    @Test
    void aSpanDoesNotCloseInsideAPassthrough() {
        Inline.Span span = (Inline.Span) inlines("`pass:[`']`\n").get(0);
        assertThat(span.inlines()).singleElement().isInstanceOf(Inline.Passthrough.class);
    }

    @Test
    void replacementsAreLocated() {
        Inline.Text text = (Inline.Text) inlines("(C) 2020 a--b &copy; it's\n").get(0);
        assertThat(text.replacements()).extracting(Inline.Replacement::raw)
                .containsExactly("(C)", "--", "&copy;", "'");
    }

    @Test
    void aShorthandTargetStartsAtOnce() {
        assertThat(inlines("<< x >>\n")).noneMatch(i -> i instanceof Inline.Ref);
    }

    @Test
    void colonsInsideADescriptionAreNotAnotherTerm() {
        Block.DList list = (Block.DList) first("CSS::\nE.g. `p::first` is a path.\n");
        assertThat(list.items().get(0).terms()).containsExactly("CSS");
    }

    @Test
    void whatIsInACellIsPlacedInTheSource() {
        String source = "|===\n|  one \\| two\n|===\n";
        Block.Delimited table = (Block.Delimited) first(source);
        Inline.Text text = (Inline.Text) table.table().rows().get(0).cells().get(0).inlines().get(0);
        assertThat(text.value()).isEqualTo("one | two");
        assertThat(source.substring(text.span().start(), text.span().end())).isEqualTo("one \\| two");
    }

    @Test
    void anAsciiDocCellHasSpansInTheSource() {
        String source = "|===\na|Para *x*\n|===\n";
        Block.Delimited table = (Block.Delimited) first(source);
        Block nested = table.table().rows().get(0).cells().get(0).blocks().get(0);
        assertThat(source.substring(nested.span().start(), nested.span().end())).startsWith("Para *x*");
    }

    @Test
    void calloutsAreKnownToTheModel() {
        Document document = parse("----\nint x; // <1>\n----\n<1> The x.\n");
        Block.Delimited listing = (Block.Delimited) document.blocks().get(0);
        assertThat(listing.callouts()).singleElement()
                .satisfies(s -> assertThat(document.source().text().substring(s.start(), s.end())).isEqualTo("<1>"));
        assertThat(((Block.ListBlock) document.blocks().get(1)).kind()).isEqualTo(ListKind.CALLOUT);
    }

    @Test
    void onlyAKnownNameMakesABlockMacro() {
        assertThat(first("image::a.png[]\n")).isInstanceOf(Block.Macro.class);
        assertThat(first("toc::[]\n")).isInstanceOf(Block.Macro.class);
        assertThat(first("plantuml::a.puml[]\n")).isInstanceOf(Block.Paragraph.class);
        Document registered = BlockMacros.ASCIIDOCTOR.with(BlockMacros.DIAGRAMS)
                .in(() -> Asciidoc.parse("plantuml::a.puml[]\n"));
        assertThat(registered.blocks().get(0)).isInstanceOf(Block.Macro.class);
    }

    @Test
    void aParagraphRunsOnThroughWhatWouldStartABlockOnItsOwn() {
        for (String line : List.of("== Not a heading", "image::a.png[]", ":name: value", "'''", "<<<",
                "* not an item", ". not an item", "term:: not a term", ".Not a title")) {
            Block paragraph = first("Text\n" + line + "\nmore\n");
            assertThat(((Block.Paragraph) paragraph).lines()).as(line).hasSize(3);
        }
    }

    @Test
    void anAnchorOrAnAttributeLineEndsAParagraph() {
        assertThat(parse("Text\n[[here]]\nmore\n").blocks()).hasSize(2);
        assertThat(parse("Text\n[#here]\nmore\n").blocks()).hasSize(2);
        assertThat(parse("Text\n[ ]\nmore\n").blocks()).hasSize(1);
    }

    @Test
    void aCommentLineIsLeftOutOfAParagraphWithoutEndingIt() {
        Block.Paragraph paragraph = (Block.Paragraph) first("One\n// not shown\ntwo\n");
        assertThat(paragraph.lines()).hasSize(3);
        assertThat(paragraph.text()).isEqualTo("One\ntwo");
        assertThat(paragraph.inlines()).extracting(i -> ((Inline.Text) i).value()).containsExactly("One\n", "two");
    }

    @Test
    void aCommentLineIsLeftOutOfAListItemsText() {
        Block.ListBlock list = (Block.ListBlock) first("* one\n// not shown\ntwo\n");
        assertThat(list.items().get(0).principal()).isEqualTo("one\ntwo");
        assertThat(list.items().get(0).rawPrincipal()).isEqualTo("one\n// not shown\ntwo");
        Block.DList dlist = (Block.DList) first("term:: one\n// not shown\ntwo\n");
        assertThat(dlist.items().get(0).principal()).isEqualTo("one\ntwo");
        assertThat(dlist.items().get(0).rawPrincipal()).isEqualTo("one\n// not shown\ntwo");
    }

    @Test
    void theTextOfAListItemRunsOnThroughAHeading() {
        Block.ListBlock list = (Block.ListBlock) first("* one\n== h\n* two\n");
        assertThat(list.items()).hasSize(2);
        assertThat(list.items().get(0).principal()).isEqualTo("one\n== h");
    }

    @Test
    void anotherNumberingStyleStartsANestedList() {
        for (String second : List.of("a. b", "A. b", "i) b", "IV) b")) {
            Block.ListBlock list = (Block.ListBlock) first("1. a\n\n" + second + "\n");
            assertThat(list.items()).as(second).hasSize(1);
            assertThat(list.items().get(0).attachments()).as(second).hasSize(1);
        }
    }

    @Test
    void aMarkerOfAnOpenListReturnsToIt() {
        Block.ListBlock list = (Block.ListBlock) first("* one\nterm:: description\n* two\n");
        assertThat(list.items()).hasSize(2);
        assertThat(list.items().get(0).attachments().get(0).block()).isInstanceOf(Block.DList.class);
        Block.ListBlock deep = (Block.ListBlock) first("** one\n* two\n** three\n");
        assertThat(deep.items()).as("nesting goes by order, not by marker length").hasSize(2);
    }

    @Test
    void aTagMarkerIsLocated() {
        TagMarkers.Marker marker = TagMarkers.find("// end::setup[]");
        assertThat(marker.end()).isTrue();
        assertThat(marker.name()).isEqualTo("setup");
        assertThat("// end::setup[]".substring(marker.nameStart(), marker.nameEnd())).isEqualTo("setup");
    }
}
