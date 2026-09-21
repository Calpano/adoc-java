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
    @DisplayName("headings, paragraphs and lists")
    void basics() {
        assertThat(html("== Section\n\nText.\n\n* one\n* two\n"))
                .isEqualTo("<h2>Section</h2>\n<p>Text.</p>\n<ul>\n<li>one</li>\n<li>two</li>\n</ul>\n");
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
    @DisplayName("description lists become dl/dt/dd")
    void descriptionList() {
        assertThat(html("term:: description\n"))
                .isEqualTo("<dl>\n<dt>term</dt>\n<dd>description</dd>\n</dl>\n");
    }
}
