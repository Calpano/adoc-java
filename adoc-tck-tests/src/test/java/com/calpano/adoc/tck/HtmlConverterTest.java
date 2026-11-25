package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.parser.Asciidoc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The HTML converter. Nothing here is normative — the specification mandates no output format. */
class HtmlConverterTest {

    private static String html(String source) {
        return HtmlConverter.convert(Asciidoc.parse(source));
    }

    @Test
    @DisplayName("a section is a heading plus everything under it, in a div that says its level")
    void basics() {
        assertThat(html("== Section\n\nText.\n\n* one\n* two\n"))
                .isEqualTo(
                        """
                        <div class="sect1" id="_section">
                        <h2>Section</h2>
                        <div class="sectionbody">
                        <p>Text.</p>
                        <ul>
                        <li>one</li>
                        <li>two</li>
                        </ul>
                        </div>
                        </div>
                        """);
    }

    @Test
    @DisplayName("a discrete heading opens no section")
    void discreteHeading() {
        assertThat(html("[discrete]\n== Not a section\n")).isEqualTo("<h2>Not a section</h2>\n");
    }

    @Test
    @DisplayName("a generated id is unique even when two sections are called the same")
    void duplicateTitles() {
        assertThat(html("== Same\n\n== Same\n"))
                .contains("id=\"_same\"")
                .contains("id=\"_same_2\"");
    }

    @Test
    @DisplayName("an admonition is a style, on a paragraph or on a block")
    void admonitions() {
        assertThat(html("[NOTE]\nCareful.\n"))
                .isEqualTo(
                        """
                        <div class="admonitionblock note">
                        <div class="icon">Note</div>
                        <div class="content">
                        <p>Careful.</p>
                        </div>
                        </div>
                        """);
    }

    @Test
    @DisplayName("a source block carries its language")
    void sourceBlock() {
        assertThat(html("[source,java]\n----\nint x = 1;\n----\n"))
                .isEqualTo("<pre><code class=\"language-java\">int x = 1;</code></pre>\n");
    }

    @Test
    @DisplayName("text is escaped")
    void escaping() {
        assertThat(html("a < b & c > d\n")).isEqualTo("<p>a &lt; b &amp; c &gt; d</p>\n");
    }

    @Test
    @DisplayName("comments and attribute entries produce no output")
    void invisibleBlocks() {
        assertThat(html(":toc: macro\n\n// comment\n\nText.\n")).isEqualTo("<p>Text.</p>\n");
    }

    @Test
    @DisplayName("inline markup becomes the matching element")
    void inlineMarkup() {
        assertThat(html("A *bold* and _italic_ and `code` word.\n"))
                .isEqualTo("<p>A <strong>bold</strong> and <em>italic</em> and <code>code</code> word.</p>\n");
        assertThat(html("H~2~O and x^2^\n")).isEqualTo("<p>H<sub>2</sub>O and x<sup>2</sup></p>\n");
    }

    @Test
    @DisplayName("links and cross references become anchors")
    void anchors() {
        assertThat(html("See https://example.org[Example] and <<id,that>>.\n"))
                .isEqualTo(
                        "<p>See <a href=\"https://example.org\">Example</a>"
                                + " and <a href=\"#id\">that</a>.</p>\n");
    }

    @Test
    @DisplayName("a passthrough is the one thing that is not escaped")
    void passthrough() {
        assertThat(html("a +<b>raw</b>+ and <b>escaped</b>\n"))
                .isEqualTo("<p>a <b>raw</b> and &lt;b&gt;escaped&lt;/b&gt;</p>\n");
    }

    @Test
    @DisplayName("description lists become dl/dt/dd")
    void descriptionList() {
        assertThat(html("term:: description\n"))
                .isEqualTo("<dl>\n<dt>term</dt>\n<dd>description</dd>\n</dl>\n");
    }

    @Test
    @DisplayName("a label makes a paragraph an admonition, and is not part of its text")
    void admonitionLabel() {
        assertThat(html("NOTE: Hi *there*\nsecond\n"))
                .isEqualTo(
                        """
                        <div class="admonitionblock note">
                        <div class="icon">Note</div>
                        <div class="content">
                        <p>Hi <strong>there</strong>
                        second</p>
                        </div>
                        </div>
                        """);
        assertThat(html("* a\n+\nWARNING: hot\n")).contains("admonitionblock warning");
        assertThat(html("|===\na|TIP: x\n|===\n")).contains("admonitionblock tip");
        assertThat(html("[.lead]\nCAUTION: x\n")).contains("admonitionblock caution lead");
        assertThat(html("[foo]\nNOTE: x\n")).contains("admonitionblock note");
    }

    @Test
    @DisplayName("what only resembles a label is text")
    void notAnAdmonitionLabel() {
        for (String source : new String[] {
            "Note: x\n", "NOTE:x\n", "NOTE:\nx\n", "NOTE: \nx\n", "  NOTE: x\n", "* NOTE: x\n",
            "[quote]\nNOTE: x\n", "|===\n|NOTE: x\n|===\n", ":x: NOTE: y\n\n{x}\n"
        }) {
            assertThat(html(source)).as(source).doesNotContain("admonitionblock");
        }
        assertThat(html("[TIP]\nNOTE: x\n"))
                .contains("admonitionblock tip")
                .contains("<p>NOTE: x</p>");
        assertThat(html("NOTE: +\nx\n")).as("the space is part of the line break").isNotEmpty();
    }

    @Test
    @DisplayName("the author and revision lines become the byline")
    void byline() {
        String source = "= T\nA B <a@b.org>; C <https://c.org>\nv1.0, today: <new>\n\nBody\n";
        assertThat(html(source))
                .isEqualTo(
                        """
                        <h1>T</h1>
                        <div class="details">
                        <span class="author">A B</span><br/>
                        <span class="email"><a href="mailto:a@b.org">a@b.org</a></span><br/>
                        <span class="author">C</span><br/>
                        <span class="email"><a href="https://c.org">https://c.org</a></span><br/>
                        <span class="revnumber">version 1.0</span><br/>
                        <span class="revdate">today</span><br/>
                        <span class="revremark">&lt;new&gt;</span>
                        </div>
                        <p>Body</p>
                        """);
        assertThat(HtmlConverter.page(Asciidoc.parse(source)))
                .contains("<meta name=\"author\" content=\"A B, C\"/>");
    }

    @Test
    @DisplayName("a reference to another document links to its rendering")
    void referencesToOtherDocuments() {
        assertThat(html("xref:other.adoc[T]\n")).contains("<a href=\"other.html\">T</a>");
        assertThat(html("<<d/other.adoc#a,T>>\n")).contains("<a href=\"d/other.html#a\">T</a>");
        assertThat(html("xref:other.adoc#a[]\n"))
                .contains("<a href=\"other.html#a\">other.html</a>");
        assertThat(html("xref:x.pdf[]\n")).contains("<a href=\"x.pdf\">x.pdf</a>");
        assertThat(html("<<other.adoc,T>>\n"))
                .as("the language documentation's reading, not Asciidoctor's")
                .contains("<a href=\"other.html\">T</a>");
        assertThat(html("<<#a,T>> <<a,T>>\n"))
                .contains("<a href=\"#a\">T</a> <a href=\"#a\">T</a>");
    }

    @Test
    @DisplayName("relfileprefix and relfilesuffix say where renderings are")
    void relativeFiles() {
        assertThat(html(":relfileprefix: ../\n:relfilesuffix: /\n\nxref:o.adoc#a[T]\n"))
                .contains("<a href=\"../o/#a\">T</a>");
        var options =
                HtmlConverter.Options.defaults()
                        .withAttributes(java.util.Map.of("outfilesuffix", ".htm"));
        assertThat(HtmlConverter.convert(Asciidoc.parse("xref:o.adoc[T]\n"), options))
                .contains("<a href=\"o.htm\">T</a>");
    }

    @Test
    @DisplayName("a reference to the document itself stays in the page")
    void referenceToItself() {
        assertThat(HtmlConverter.convert(Asciidoc.parse("xref:me.adoc#x[T]\n", "dir/me.adoc")))
                .contains("<a href=\"#x\">T</a>");
    }

    @Test
    @DisplayName("a passthrough is raw unless it is asked to be sanitized, wherever it stands")
    void sanitizedPassthrough() {
        String source =
                """
                ++++
                <p class="keep">kept</p><script>alert(1)</script>
                ++++

                a +++<b onclick="alert(2)">b</b><script>alert(3)</script>+++ pass:[<img src=x onerror=alert(4)>]

                link:javascript:alert(5)[x] xref:javascript:alert(document.cookie)[y] image:javascript:alert(6)[z]

                image::javascript:alert(7)[]

                |===
                a|
                ++++
                <svg onload=alert(8)>
                ++++
                |===

                https://example.org[fine] link:other.html[also]
                """;
        assertThat(html(source)).as("the default is Asciidoctor's").contains("<script>alert(1)");
        String safe =
                HtmlConverter.convert(
                        Asciidoc.parse(source),
                        HtmlConverter.Options.defaults()
                                .withPassthrough(com.calpano.adoc.html.PassthroughHtml.SANITIZED));
        assertThat(safe)
                .contains("<p class=\"keep\">kept</p>")
                .contains("<b>b</b>")
                .contains("<a>x</a>")
                .contains("<a>y</a>")
                .contains("<a href=\"https://example.org\">fine</a>")
                .contains("<a href=\"other.html\">also</a>")
                .doesNotContain("alert")
                .doesNotContain("javascript:");
    }
}
