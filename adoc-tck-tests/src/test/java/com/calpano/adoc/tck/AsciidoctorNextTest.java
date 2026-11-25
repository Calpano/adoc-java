package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The changes of {@code asciidoctor-next}, each with the issue that agrees on it. */
class AsciidoctorNextTest {

    private static String next(String source) {
        return convert(source, Asciidoctor.Version.NEXT);
    }

    private static String main(String source) {
        return convert(source, Asciidoctor.Version.MAIN);
    }

    private static String convert(String source, Asciidoctor.Version version) {
        return Asciidoctor.convert(
                source,
                Asciidoctor.Options.defaults()
                        .withAttributes(Map.of("icons", "font"))
                        .withSafe(Asciidoctor.SafeMode.SAFE)
                        .withVersion(version));
    }

    @Test
    @DisplayName("#3961 the lazy option of an image")
    void lazyImages() {
        assertThat(next("[%lazy]\nimage::a.png[A,10]\n"))
                .contains("<img src=\"a.png\" alt=\"A\" width=\"10\" loading=\"lazy\">");
        assertThat(next("x image:a.png[opts=lazy]\n")).contains(" alt=\"a\" loading=\"lazy\">");
        assertThat(next("image::a.svg[opts=\"lazy,interactive\"]\n")).doesNotContain("loading");
        assertThat(main("[%lazy]\nimage::a.png[]\n")).doesNotContain("loading");
    }

    @Test
    @DisplayName("#3694 the set of an icon")
    void iconSets() {
        assertThat(next("icon:star[set=fas]\n")).contains("<i class=\"fas fa-star\"></i>");
        assertThat(next(":icon-set: far\n\nicon:star[] icon:star[set=fas]\n"))
                .contains("<i class=\"far fa-star\"></i>")
                .contains("<i class=\"fas fa-star\"></i>");
        assertThat(next("icon:star[]\n")).contains("<i class=\"fa fa-star\"></i>");
    }

    @Test
    @DisplayName("#4383 the tooltips of footnotes")
    void footnoteTips() {
        assertThat(next(":footnote-tip: Voir\n:unresolved-footnoteref-tip: Inconnue\n\na footnote:[x] footnote:no[]\n"))
                .contains("title=\"Voir\"")
                .contains("title=\"Inconnue\"")
                .doesNotContain("View footnote.");
        assertThat(next("a footnote:[x]\n")).contains("title=\"View footnote.\"");
    }

    @Test
    @DisplayName("#989 a cell has the column it is in, also next to a cell that spans rows or columns")
    void columnsBesideSpans() {
        String table = "[cols=\"^,<,>\"]\n|===\n.2+|Richard\n|Programming |16\n|Digital Systems | 18\n2+|wide |last\n|===\n";
        assertThat(next(table))
                .contains("halign-left valign-top\"><p class=\"tableblock\">Digital Systems")
                .contains("halign-right valign-top\"><p class=\"tableblock\">18")
                .contains("halign-right valign-top\"><p class=\"tableblock\">last");
        assertThat(main(table)).contains("halign-center valign-top\"><p class=\"tableblock\">Digital Systems");
        assertThat(next("[cols=\"1h,1a\"]\n|===\n|A |a1\n.3+|C |c1\n|c2\n|c3\n|D |d1\n|===\n"))
                .contains("<th class=\"tableblock halign-left valign-top\"><p class=\"tableblock\">D</p></th>")
                .doesNotContain("<p class=\"tableblock\">c2");
    }

    @Test
    @DisplayName("#4204 the link of every image")
    void imageLink() {
        assertThat(next(":image-link: self\n\nimage::a.png[]\n\nimage::b.png[link=c]\n\nx image:d.png[] icon:star[]\n"))
                .contains("<a class=\"image\" href=\"a.png\">")
                .contains("<a class=\"image\" href=\"c\">")
                .contains("<a class=\"image\" href=\"d.png\">")
                .contains("<span class=\"icon\"><i");
    }

    @Test
    @DisplayName("#4295 footnotes in AsciiDoc table cells are the document's")
    void footnotesInCells() {
        String html = next("footnote:c[xyz]\n\n|===\na|one footnote:a[abc] footnote:c[]\na|two footnote:a[]\n|===\n");
        assertThat(html).doesNotContain("Unresolved").contains("xyz").contains("abc");
        assertThat(html.indexOf("_footnotedef_2\">\n")).isGreaterThan(html.indexOf("</table>"));
        assertThat(html.split("<div id=\"footnotes\">", -1)).hasSize(2);
        assertThat(main("footnote:c[xyz]\n\n|===\na|footnote:c[]\n|===\n")).contains("Unresolved");
    }

    @Test
    @DisplayName("#3788 an escaped bracket in the reference text of an anchor")
    void escapedBracket() {
        assertThat(next("see <<foo>>\n\n[[foo,ba[r\\]]]content\n"))
                .contains("see <a href=\"#foo\">ba[r]</a>")
                .contains("<a id=\"foo\"></a>content");
        assertThat(next("<<a>> <<b>>\n\n* [[a,[Mount\\] Evans]]At\n* [[b,Grays [Peak\\]]]\nGrays\n"))
                .contains("[Mount] Evans</a>")
                .contains("Grays [Peak]</a>");
        assertThat(next("<<a>>\n\n|===\nh|[[a,Grays [Peak\\]]]Grays\n|===\n")).contains("Grays [Peak]</a>");
    }

    @Test
    @DisplayName("#3412 tabs in literal cells and paragraphs")
    void tabs() {
        assertThat(next(":tabsize: 4\n\n|===\nl|a\tb\n|===\n\n \ta\tb\n"))
                .contains("<pre>a   b</pre>")
                .doesNotContain("\t");
        assertThat(main(":tabsize: 4\n\n|===\nl|a\tb\n|===\n")).contains("a\tb");
    }

    @Test
    @DisplayName("#4209 parts of a name that the document gives")
    void authorParts() {
        assertThat(next("= T\n:author: Daniel Allen\n:firstname: Dan\n:authorinitials: DJA\n\n"
                        + "{lastname}, {firstname} ({authorinitials})\n"))
                .contains("Allen, Dan (DJA)");
        assertThat(next("= T\n:authors: Sarah White; Daniel Allen\n:firstname_2: Dan\n:authorinitials_2: DJA\n\n"
                        + "{lastname_2}, {firstname_2} ({authorinitials_2}) {firstname}\n"))
                .contains("Allen, Dan (DJA) Sarah");
        assertThat(next("= T\nJane Roe\n:author: Daniel Allen\n\n{lastname}, {firstname}\n"))
                .as("what came from the author line is not an override")
                .contains("Allen, Daniel");
    }

    @Test
    @DisplayName("#1305 data attributes of a block")
    void dataAttributes() {
        assertThat(next("[data-name=value]\nparagraph\n"))
                .contains("<div class=\"paragraph\" data-name=\"value\">\n<p>paragraph</p>");
        assertThat(next("[data-a='x \"y\" > z',data-b=]\n== S\n")).contains(
                "<div class=\"sect1\" data-a=\"x &quot;y&quot; &gt; z\" data-b=\"\">");
        assertThat(next("[data-a=1]\n|===\n|x\n|===\n")).contains("<table class=\"tableblock frame-all grid-all stretch\" data-a=\"1\">");
        assertThat(next("[data-a=1]\n* x\n\n[data-a=2]\n'''\n"))
                .contains("<div class=\"ulist\" data-a=\"1\">")
                .contains("<hr data-a=\"2\">");
        assertThat(main("[data-name=value]\nparagraph\n")).doesNotContain("data-name");
    }
}
