package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.IncludeResolver;
import com.calpano.adoc.parser.Processor;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The processing phase: milestone M6. */
class ProcessorTest {

    private static Processor.Result run(String source, Map<String, String> files) {
        return Processor.run(
                Asciidoc.parse(source),
                new Processor.Options(Map.of(), IncludeResolver.of(files)));
    }

    private static Document process(String source) {
        return run(source, Map.of()).document();
    }

    /** The resolved text of the document's blocks, which is what every assertion here is about. */
    private static String text(Document document) {
        return AsgProjection.document(document, false).toString();
    }

    @Test
    @DisplayName("a conditional inside a paragraph does not end it, as Asciidoctor runs it on lines first")
    void aConditionalDoesNotEndAParagraph() {
        assertThat(paragraphs(":x:\n\na\nifdef::x[]\nb\nendif::[]\nc\n")).containsExactly("a\nb\nc");
        assertThat(paragraphs("a\nifdef::no[]\nhidden\n\nmore\nendif::[]\nc\n"))
                .as("what is dropped is lines, blank ones too")
                .containsExactly("a\nc");
        assertThat(paragraphs(":x:\n\na\nifdef::x[b]\nc\n")).containsExactly("a\nb\nc");
        assertThat(paragraphs(":x:\n\na\nifdef::x[]\n\nb\nendif::[]\nc\n"))
                .as("a blank line still ends it")
                .containsExactly("a", "b\nc");
        String joined = AdocWriter.render(
                Processor.run(Asciidoc.parse(":x:\n\na\nifdef::x[]\nb\nendif::[]\n"), Processor.Options.defaults())
                        .document());
        assertThat(joined).as("written from its lines, not spliced with the directives").doesNotContain("ifdef");
    }

    @Test
    @DisplayName("an include inside a paragraph splices its lines into it, as Asciidoctor's preprocessor does")
    void anIncludeDoesNotEndAParagraph() {
        Map<String, String> files = Map.of(
                "lines.adoc", "one\n== still text\n\nsecond\n",
                "outer.adoc", "outer\ninclude::lines.adoc[]\nlast\n");
        assertThat(paragraphs(run("p\ninclude::lines.adoc[]\nq\n", files)))
                .as("a blank line in the file ends the paragraph, and the file's last paragraph goes on")
                .containsExactly("p\none\n== still text", "second\nq");
        assertThat(paragraphs(run("p\ninclude::outer.adoc[]\nq\n", files)))
                .as("includes inside includes")
                .containsExactly("p\nouter\none\n== still text", "second\nlast\nq");
        assertThat(paragraphs(run("include::outer.adoc[]\nafter\n", files)))
                .as("a paragraph a file ends in goes on after the include")
                .containsExactly("outer\none\n== still text", "second\nlast\nafter");
    }

    @Test
    @DisplayName("inside a paragraph, a conditional's content is text, even if it looks like an attribute entry")
    void aConditionalsContentInsideAParagraphIsText() {
        Processor.Result result = Processor.run(
                Asciidoc.parse("a\nifndef::x[:x: 1]\nc\n\nifndef::y[:y: 2]\n\nd\n"), Processor.Options.defaults());
        assertThat(paragraphs(result)).containsExactly("a\n:x: 1\nc", "d");
        assertThat(result.attributes()).doesNotContainKey("x").containsEntry("y", "2");
    }

    @Test
    @DisplayName("leveloffset= is an attribute line before the file, which inside a paragraph is text")
    void levelOffsetInsideAParagraphIsText() {
        Map<String, String> files = Map.of("sec.adoc", "x\n\n== Section\n");
        Processor.Result inside = run("= Doc\n\np\ninclude::sec.adoc[leveloffset=+1]\nq\n", files);
        assertThat(paragraphs(inside)).containsExactly("p\n:leveloffset: +1", "x", "q");
        assertThat(sectionLevels(inside)).containsExactly(0, 1);
        Processor.Result alone = run("= Doc\n\ninclude::sec.adoc[leveloffset=+1]\nq\n", files);
        assertThat(paragraphs(alone)).as("a blank line follows the file").containsExactly("x", "q");
        assertThat(sectionLevels(alone)).containsExactly(0, 2);
        assertThat(alone.attributes()).doesNotContainKey("leveloffset");
    }

    @Test
    @DisplayName("an include that cannot be opened leaves Asciidoctor's line of text in its place")
    void anUnresolvedIncludeLeavesALine() {
        Processor.Result result = run(
                "p\ninclude::nope.adoc[lines=1]\nq\n\ninclude::nope.adoc[opts=optional]\n\ninclude::nope.adoc[%optional]\n",
                Map.of());
        assertThat(paragraphs(result)).containsExactly(
                "p\nUnresolved directive in <stdin> - include::nope.adoc[lines=1]\nq",
                "Unresolved directive in <stdin> - include::nope.adoc[%optional]");
    }

    private static java.util.List<Integer> sectionLevels(Processor.Result result) {
        return result.document().blocks().stream()
                .filter(b -> b instanceof com.calpano.adoc.model.Block.Heading)
                .map(b -> ((com.calpano.adoc.model.Block.Heading) b).level())
                .toList();
    }

    private static java.util.List<String> paragraphs(Processor.Result result) {
        return result.document().blocks().stream()
                .filter(b -> b instanceof com.calpano.adoc.model.Block.Paragraph)
                .map(b -> ((com.calpano.adoc.model.Block.Paragraph) b).text())
                .toList();
    }

    private static java.util.List<String> paragraphs(String source) {
        return Processor.run(Asciidoc.parse(source), Processor.Options.defaults()).document().blocks().stream()
                .filter(b -> b instanceof com.calpano.adoc.model.Block.Paragraph)
                .map(b -> ((com.calpano.adoc.model.Block.Paragraph) b).text())
                .toList();
    }

    @Test
    @DisplayName("an attribute reference is substituted with the value in force at that point")
    void substitutes() {
        assertThat(text(process(":name: World\n\nHello {name}!\n"))).contains("Hello World!");
    }

    @Test
    @DisplayName("an attribute set in the body applies from there on, not before")
    void setInBody() {
        Document document = process("Before {x}.\n\n:x: now\n\nAfter {x}.\n");
        assertThat(text(document)).contains("Before {x}.").contains("After now.");
    }

    @Test
    @DisplayName("an undefined reference is left exactly as written")
    void undefinedIsLeftAlone() {
        assertThat(text(process("Hello {nobody}!\n"))).contains("Hello {nobody}!");
    }

    @Test
    @DisplayName("an unset attribute stops being substituted")
    void unset() {
        Document document = process(":x: v\n\n{x} one\n\n:x!:\n\n{x} two\n");
        assertThat(text(document)).contains("v one").contains("{x} two");
    }

    @Test
    @DisplayName("attribute entries outside the header are removed; the header keeps its own")
    void attributeEntriesAreProcessingInstructions() {
        Document document = process("= Title\n:kept: yes\n\nbody\n\n:dropped: yes\n\nmore\n");
        assertThat(document.headerAttributes()).hasSize(1);
        assertThat(document.blocks())
                .filteredOn(b -> b instanceof com.calpano.adoc.model.Block.AttributeEntry)
                .hasSize(1);
    }

    @Test
    @DisplayName("comments are removed, because the graph has no shape for them")
    void commentsGo() {
        Document document = process("// a line comment\n\nbody\n\n////\nblock\n////\n");
        assertThat(document.blocks()).hasSize(1);
    }

    @Test
    @DisplayName("ifdef keeps its region when the attribute is set, and drops it otherwise")
    void ifdef() {
        assertThat(text(process(":flag:\n\nifdef::flag[]\nyes\nendif::[]\n"))).contains("yes");
        assertThat(text(process("ifdef::flag[]\nyes\nendif::[]\n"))).doesNotContain("yes");
    }

    @Test
    @DisplayName("ifndef is the opposite, and the long-form endif closes by name")
    void ifndef() {
        assertThat(text(process("ifndef::flag[]\nyes\nendif::flag[]\n"))).contains("yes");
        assertThat(text(process(":flag:\n\nifndef::flag[]\nno\nendif::flag[]\n")))
                .doesNotContain("no");
    }

    @Test
    @DisplayName("the single-line form carries its content in the brackets and needs no endif")
    void singleLineConditional() {
        assertThat(text(process(":v: 3\n\nifdef::v[The version is {v}.]\n")))
                .contains("The version is 3.");
        assertThat(text(process("ifdef::v[Not shown.]\n"))).doesNotContain("Not shown");
    }

    @Test
    @DisplayName("a comma is any-of and a plus is all-of")
    void combinators() {
        assertThat(text(process(":b:\n\nifdef::a,b[yes]\n"))).contains("yes");
        assertThat(text(process(":b:\n\nifdef::a+b[no]\n"))).doesNotContain("no");
        assertThat(text(process(":a:\n:b:\n\nifdef::a+b[yes]\n"))).contains("yes");
    }

    @Test
    @DisplayName("conditionals nest, and the inner one is evaluated only when the outer keeps it")
    void nestedConditionals() {
        String source = ":a:\n\nifdef::a[]\nouter\nifdef::b[]\ninner\nendif::[]\nendif::[]\n";
        String out = text(process(source));
        assertThat(out).contains("outer").doesNotContain("inner");
    }

    @Test
    @DisplayName("ifeval compares numbers and quoted strings")
    void ifeval() {
        assertThat(text(process(":n: 3\n\nifeval::[{n} == 3]\nyes\nendif::[]\n"))).contains("yes");
        assertThat(text(process(":n: 3\n\nifeval::[{n} > 3]\nno\nendif::[]\n"))).doesNotContain("no");
        assertThat(text(process(":b: html5\n\nifeval::[\"{b}\" == \"html5\"]\nyes\nendif::[]\n")))
                .contains("yes");
    }

    @Test
    @DisplayName("an unterminated conditional is reported and swallows the rest of the document")
    void unterminated() {
        Processor.Result result = run("ifdef::flag[]\nbody\n", Map.of());
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("unterminated"));
    }

    @Test
    @DisplayName("an include is replaced by the parsed content of its target")
    void include() {
        Processor.Result result =
                run("before\n\ninclude::part.adoc[]\n\nafter\n", Map.of("part.adoc", "included\n"));
        assertThat(result.warnings()).isEmpty();
        assertThat(text(result.document())).contains("before").contains("included").contains("after");
    }

    @Test
    @DisplayName("an included file is itself processed: its includes and attributes resolve too")
    void nestedInclude() {
        Processor.Result result =
                run(
                        ":who: world\n\ninclude::a.adoc[]\n",
                        Map.of("a.adoc", "include::b.adoc[]\n", "b.adoc", "hello {who}\n"));
        assertThat(text(result.document())).contains("hello world");
    }

    @Test
    @DisplayName("a missing include is a warning, not an exception, and the rest still resolves")
    void missingInclude() {
        Processor.Result result = run("include::nope.adoc[]\n\nbody\n", Map.of());
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("unresolved include"));
        assertThat(text(result.document())).contains("body");
    }

    @Test
    @DisplayName("an include cycle is broken rather than followed")
    void includeCycle() {
        Processor.Result result =
                run("include::a.adoc[]\n", Map.of("a.adoc", "include::a.adoc[]\nstill here\n"));
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("cycle"));
        assertThat(text(result.document())).contains("still here");
    }

    @Test
    @DisplayName("a cross reference with no text takes it from the block it points at")
    void xref() {
        Document document = process("[[target]]\n== The Section\n\nSee <<target>>.\n");
        assertThat(text(document)).contains("The Section");
    }

    @Test
    @DisplayName("an anchor's reftext wins over the title")
    void reftext() {
        Document document = process("[[target,the ref text]]\n== The Section\n\nSee <<target>>.\n");
        assertThat(text(document)).contains("the ref text");
    }

    @Test
    @DisplayName("a reference to nothing keeps its target and gains no text")
    void danglingXref() {
        assertThat(text(process("See <<nowhere>>.\n"))).contains("nowhere");
    }

    @Test
    @DisplayName("the pass is non-destructive: the parsed document still round-trips")
    void nonDestructive() {
        String source =
                "= Title\n:name: World\n\n// comment\n\nHello {name}!\n\nifdef::name[]\nyes\nendif::[]\n";
        Document parsed = Asciidoc.parse(source);
        Document processed = Processor.run(parsed, Processor.Options.defaults()).document();

        assertThat(AdocWriter.splice(parsed)).isEqualTo(source);
        assertThat(processed.blocks()).isNotEqualTo(parsed.blocks());
        assertThat(AdocWriter.splice(parsed)).isEqualTo(source);
    }

    @Test
    @DisplayName("what the processing phase leaves behind is projectable, which is the point")
    void resolvedDocumentsProject() {
        String source =
                """
                = Title
                :product: Widget

                // a comment that the graph has no shape for

                The {product} is here.

                ifdef::product[]
                Only when the product is named.
                endif::[]

                :internal: yes
                """;
        assertThat(AsgProjection.document(process(source), true).toString())
                .contains("Widget is here")
                .contains("Only when the product is named");
    }

    @Test
    @DisplayName("an attribute entry inlined by a single-line conditional is applied, not left behind")
    void singleLineConditionalBodyIsProcessed() {
        // Found by the corpus sweep: 100 real documents open with a line of this shape, and every
        // one of them was refused by the projection. The single-line form used to hand its body
        // straight to the output, so the attribute entry inside the brackets was never applied and
        // never removed -- unlike the identical entry written on a line of its own.
        Document document = Asciidoc.parse("para\n\nifndef::imagesdir[:imagesdir: .]\n\nmore\n");
        Processor.Result result = Processor.run(document, Processor.Options.defaults());

        assertThat(result.attributes()).containsEntry("imagesdir", ".");
        assertThat(AsgProjection.document(result.document(), true).toString())
                .as("the entry is a processing instruction and has no place in the graph")
                .doesNotContain("imagesdir");
    }

    @Test
    @DisplayName("a conditional body is processed wherever the conditional stands")
    void singleLineConditionalBodyIsProcessedAnywhere() {
        for (String source : new String[] {
            "ifndef::a[:a: 1]\n\npara\n",
            "para\n\nifndef::a[:a: 1]\n",
            "= T\n\npara\n\nifndef::a[:a: 1]\n\nmore\n",
            "= T\nifndef::a[:a: 1]\n\npara\n",
        }) {
            Processor.Result result =
                    Processor.run(Asciidoc.parse(source), Processor.Options.defaults());
            assertThat(AsgProjection.document(result.document(), true).toString())
                    .as("no attribute entry survives, wherever it was declared: %s", source)
                    .doesNotContain("\"name\":\"a\"");
        }
    }

    @Test
    @DisplayName("include tag= and lines= select part of the file, and say so when they select none")
    void includeSelectsPartOfTheFile() {
        // Before this, every one of these included the whole file: not an error, not a warning,
        // just the wrong content. A hundred documents in the corpus ask for a tag or a range.
        String part = "before\n// tag::wanted[]\nKEEP THIS\n// end::wanted[]\nafter\n";
        assertThat(included("include::part.adoc[tag=wanted]\n", part)).isEqualTo("KEEP THIS");
        assertThat(included("include::part.adoc[tags=wanted]\n", part)).isEqualTo("KEEP THIS");
        assertThat(included("include::part.adoc[lines=3]\n", part)).isEqualTo("KEEP THIS");
        assertThat(included("include::part.adoc[lines=1..2;5]\n", part)).isEqualTo("before\nafter");
        assertThat(included("include::part.adoc[lines=5..-1]\n", part)).isEqualTo("after");
        assertThat(included("include::part.adoc[tags=**]\n", part))
                .as("** is the whole file, markers removed")
                .isEqualTo("before\nKEEP THIS\nafter");
        assertThat(included("include::part.adoc[tags=!wanted]\n", part))
                .as("an exclusion keeps everything else")
                .isEqualTo("before\nafter");

        Processor.Result missing = run("include::part.adoc[tag=nosuch]\n", part);
        assertThat(missing.warnings())
                .as("a tag that matches nothing is a typo, and silence would hide it")
                .isNotEmpty();
    }

    @Test
    @DisplayName("nested and repeated tag regions are both taken whole")
    void nestedAndRepeatedTags() {
        String part = "// tag::outer[]\na\n// tag::inner[]\nb\n// end::inner[]\nc\n"
                + "// end::outer[]\nd\n// tag::inner[]\ne\n// end::inner[]\n";
        assertThat(included("include::part.adoc[tag=outer]\n", part)).isEqualTo("a\nb\nc");
        assertThat(included("include::part.adoc[tag=inner]\n", part))
                .as("both runs of a repeated tag")
                .isEqualTo("b\ne");
    }

    /** The text an include pulled in, rendered back, so the assertion reads like the document. */
    private static String included(String source, String part) {
        return AdocWriter.render(run(source, part).document()).strip();
    }

    private static Processor.Result run(String source, String part) {
        return Processor.run(
                Asciidoc.parse(source),
                new Processor.Options(
                        Map.of(), IncludeResolver.of(Map.of("part.adoc", part))));
    }

    @Test
    @DisplayName("leveloffset shifts headings, from an include and from an attribute alike")
    void levelOffsetShiftsHeadings() {
        String section = "= Included Title\n\ntext\n\n== Sub\n\nmore\n";

        assertThat(sectionLevels("= Doc\n\ninclude::sec.adoc[leveloffset=+1]\n", section))
                .as("+1 is relative to the offset in force")
                .containsExactly(1, 2);
        assertThat(sectionLevels("= Doc\n\ninclude::sec.adoc[leveloffset=1]\n", section))
                .as("a bare number is absolute")
                .containsExactly(1, 2);

        // The attribute form is positional, like every other attribute entry: it applies to what
        // follows it, and setting it to 0 puts it back.
        assertThat(sectionLevels(
                        "= Doc\n\n== One\n\n:leveloffset: +1\n\n== Two\n\n:leveloffset: 0\n\n== Three\n",
                        section))
                .containsExactly(1, 2, 1);

        assertThat(sectionLevels("= Doc\n\ninclude::sec.adoc[leveloffset=+1]\n\n== After\n", section))
                .as("an include's offset does not outlive the include")
                .containsExactly(1, 2, 1);
    }

    @Test
    @DisplayName("indent= re-indents included content before it is parsed")
    void indentReindentsBeforeParsing() {
        // The point of indent=0: a run pulled out of a source file is indented, and an indented
        // run is a literal block by accident. Re-indenting to zero makes it ordinary text.
        String code = "    indented line\n    second line\n";
        assertThat(blockNames("= Doc\n\ninclude::code.adoc[]\n", code))
                .as("without it, the indentation makes a literal block")
                .contains("literal");
        assertThat(blockNames("= Doc\n\ninclude::code.adoc[indent=0]\n", code))
                .as("with indent=0 the same lines are a paragraph")
                .contains("paragraph")
                .doesNotContain("literal");
    }

    private static java.util.List<Integer> sectionLevels(String source, String section) {
        java.util.List<Integer> levels = new java.util.ArrayList<>();
        collect(graph(source, Map.of("sec.adoc", section)), "section",
                node -> levels.add(node.path("level").asInt()));
        return levels;
    }

    private static java.util.List<String> blockNames(String source, String code) {
        java.util.List<String> names = new java.util.ArrayList<>();
        collect(graph(source, Map.of("code.adoc", code)), null,
                node -> names.add(node.path("name").asText()));
        return names;
    }

    private static com.fasterxml.jackson.databind.JsonNode graph(
            String source, Map<String, String> files) {
        return AsgProjection.document(
                Processor.run(
                                Asciidoc.parse(source),
                                new Processor.Options(Map.of(), IncludeResolver.of(files)))
                        .document(),
                false);
    }

    private static void collect(
            com.fasterxml.jackson.databind.JsonNode node,
            String name,
            java.util.function.Consumer<com.fasterxml.jackson.databind.JsonNode> found) {
        if (node.isObject() && node.has("name")
                && (name == null || name.equals(node.get("name").asText()))) {
            found.accept(node);
        }
        for (com.fasterxml.jackson.databind.JsonNode child : node) {
            collect(child, name, found);
        }
    }

    @Test
    @DisplayName("the author and revision lines set attributes, and reach the graph's header")
    void authorLine() throws java.io.IOException {
        Processor.Result result =
                run("= T\n:mail: a@b.org\nA B. C <{mail}>; D\nv1, today\n\n{author} {email} {author_2} {revnumber}\n",
                        Map.of());
        var graph = AsgProjection.document(result.document(), true);
        AsgSchemaTest.assertValid(graph, "a document with authors");
        assertThat(graph.toString()).contains("A B. C a@b.org D 1");
        assertThat(graph.get("header").get("authors").toString())
                .isEqualTo("[{\"fullname\":\"A B. C\",\"initials\":\"ABC\",\"firstname\":\"A\","
                        + "\"middlename\":\"B.\",\"lastname\":\"C\",\"address\":\"a@b.org\"},"
                        + "{\"fullname\":\"D\",\"initials\":\"D\",\"firstname\":\"D\"}]");
        assertThat(graph.get("header").get("location").get(1).get("line").asInt()).isEqualTo(4);
        assertThat(graph.get("blocks")).hasSize(1);
    }

    @Test
    @DisplayName("an attribute set before the author line wins over it")
    void authorLineYields() {
        assertThat(run(":author: Me\n= T\nA B\n\nx\n", Map.of()).attributes())
                .containsEntry("author", "Me");
    }

    @Test
    @DisplayName("only the document's own header has an author line")
    void authorLineInAnInclude() {
        Map<String, String> files = Map.of("part.adoc", "= Part\nFirst line\nsecond line\n");
        Document body = run("= T\n\ninclude::part.adoc[leveloffset=+1]\n", files).document();
        assertThat(body.authors()).isEmpty();
        assertThat(text(body)).contains("First line\\nsecond line");

        Document wrapper = run("include::part.adoc[]\n", files).document();
        assertThat(wrapper.authors()).hasSize(1);
        assertThat(process("|===\na|= T\nA B\n|===\n").authors()).isEmpty();
        assertThat(text(process("|===\na|= T\nA B\n|===\n"))).contains("A B");
    }

    @Test
    @DisplayName("a reference to an included file points at the included content")
    void referenceIntoAnInclude() {
        Map<String, String> files =
                Map.of(
                        "d/part.adoc", "[[x.y]]\n== Part\n\ninclude::sub.adoc[]\n",
                        "sub.adoc", "[[s]]\n== Sub\n");
        String html =
                com.calpano.adoc.html.HtmlConverter.convert(
                        run(
                                "<<d/part.adoc#x.y>> xref:d/part.adoc#x.y[] <<d/sub.adoc#s>>"
                                        + " <<sub.adoc#s>>\n\n|===\n| <<d/part.adoc#x.y>>\n|===\n\n"
                                        + "include::d/part.adoc[]\n",
                                files)
                                .document());
        assertThat(html)
                .contains("<p><a href=\"#x.y\">Part</a> <a href=\"#x.y\">Part</a>"
                        + " <a href=\"#s\">Sub</a> <a href=\"sub.html#s\">sub.html</a></p>")
                .contains("<a href=\"#x.y\">Part</a></td>");
    }

    @Test
    @DisplayName("a file included in part is still another document")
    void referenceIntoAPartialInclude() {
        Document document =
                run("<<part.adoc#x>>\n\ninclude::part.adoc[lines=1]\n", Map.of("part.adoc", "a\nb\n"))
                        .document();
        assertThat(text(document)).contains("part.adoc#x");
    }
}
