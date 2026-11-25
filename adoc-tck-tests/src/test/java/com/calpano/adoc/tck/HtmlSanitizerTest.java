package com.calpano.adoc.tck;

import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.html.PassthroughHtml;
import com.calpano.adoc.parser.Asciidoc;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** The attacks ddotit-core tests the same sanitizer with, through the converter. */
class HtmlSanitizerTest {

    private static String sanitize(String html) {
        String out =
                HtmlConverter.convert(
                        Asciidoc.parse("++++\n" + html + "\n++++\n"),
                        HtmlConverter.Options.defaults().withPassthrough(PassthroughHtml.SANITIZED));
        return out.substring(0, out.length() - 1);
    }


    /** Attribute values as the sanitizer writes them: always double-quoted, with {@code "} escaped. */
    private static final Pattern QUOTED_VALUE = Pattern.compile("\"[^\"]*\"");

    /** An event handler attribute anywhere inside a tag (run on the output with its quoted values removed). */
    private static final Pattern EVENT_HANDLER = Pattern.compile("<[^>]*[\\s/\"']on[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);

    @ParameterizedTest
    @ValueSource(strings = {
            "<script>alert(1)</script>",
            "<SCRIPT SRC=//evil.example/x.js></SCRIPT>",
            "<script>/*</script>*/alert(1)</script>",
            "<img src=x onerror=alert(1)>",
            "<img src=x OnError = 'alert(1)'>",
            "<img/src=x/onerror=alert(1)>",
            "<body onload=alert(1)>",
            "<svg onload=alert(1)>",
            "<svg><script>alert(1)</script></svg>",
            "<math><mtext><script>alert(1)</script></mtext></math>",
            "<a href=\"javascript:alert(1)\">x</a>",
            "<a href=\"JaVaScRiPt:alert(1)\">x</a>",
            "<a href=\" \t javascript:alert(1)\">x</a>",
            "<a href=\"java\tscript:alert(1)\">x</a>",
            "<a href=\"java&#x09;script:alert(1)\">x</a>",
            "<a href=\"javascript&colon;alert(1)\">x</a>",
            "<a href=\"&#106;&#97;&#118;&#97;&#115;&#99;&#114;&#105;&#112;&#116;&#58;alert(1)\">x</a>",
            "<a href=\"&#x6A&#x61&#x76&#x61&#x73&#x63&#x72&#x69&#x70&#x74&#x3A;alert(1)\">x</a>",
            "<a href=\"vbscript:msgbox(1)\">x</a>",
            "<a href=\"data:text/html,<script>alert(1)</script>\">x</a>",
            "<img src=\"data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=\">",
            "<iframe src=\"https://evil.example\"></iframe>",
            "<iframe srcdoc=\"<script>alert(1)</script>\"></iframe>",
            "<object data=\"javascript:alert(1)\"></object>",
            "<embed src=\"javascript:alert(1)\">",
            "<form action=\"javascript:alert(1)\"><button>x</button></form>",
            "<button formaction=\"javascript:alert(1)\">x</button>",
            "<base href=\"javascript:/\">",
            "<meta http-equiv=\"refresh\" content=\"0;url=javascript:alert(1)\">",
            "<link rel=stylesheet href=\"javascript:alert(1)\">",
            "<style>@import 'javascript:alert(1)';</style>",
            "<div style=\"background:url(javascript:alert(1))\">x</div>",
            "<div style=\"width:expression(alert(1))\">x</div>",
            "<div style=\"background:url(java\\73 cript:alert(1))\">x</div>",
            "<details open ontoggle=alert(1)>",
            "<video><source onerror=alert(1)></video>",
            "<video poster=javascript:alert(1)></video>",
            "<a href=x onclick=alert(1)>x</a>",
            "<scr<script>ipt>alert(1)</script>",
            "<<script>script>alert(1)</script>",
            "<!--<script>alert(1)</script>-->",
            "<!--><script>alert(1)</script>-->",
            "<noscript><p title=\"</noscript><img src=x onerror=alert(1)>\"></noscript>",
            "<textarea></textarea><script>alert(1)</script>",
            "<title><script>alert(1)</script></title>",
            "<plaintext><script>alert(1)</script>",
            "<a href='x' title='\"><script>alert(1)</script>'>x</a>",
            "<p title=\"&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;\">x</p>",
            "<img src=\"x\" onerror=\"alert(1)\"",
            "<a xlink:href=\"javascript:alert(1)\">x</a>",
            "<isindex action=javascript:alert(1) type=image>",
            "<input onfocus=alert(1) autofocus>",
            "<marquee onstart=alert(1)>",
    })
    void noScriptSurvives(String attack) {
        String out = sanitize(attack);
        String lower = out.toLowerCase(Locale.ROOT);
        String markup = QUOTED_VALUE.matcher(out).replaceAll("\"\"");
        assertThat(EVENT_HANDLER.matcher(markup).find()).as("%s -> %s", attack, out).isFalse();
        for (String forbidden : new String[]{"<script", "<iframe", "<object", "<embed", "<svg", "<math", "<style",
                "<base", "<meta", "<link", "<form", "<input", "<button", "<noscript", "<textarea", "<title",
                "javascript:", "vbscript:", "data:text", "data:image/svg", "expression(", "srcdoc", "formaction"}) {
            assertThat(lower).as("%s -> %s", attack, out).doesNotContain(forbidden);
        }
        assertThat(sanitize(out)).as("idempotent for %s", attack).isEqualTo(out);
    }

    @Test
    void keepsHarmlessHtml() {
        String html = "<div class=\"note\" id=\"n1\"><h2>Title</h2><p>Some <strong>bold</strong> and <em>em</em>, "
                + "<a href=\"https://ddot.it/spec\" title=\"Spec\" target=\"_blank\" rel=\"noopener\">a link</a>, "
                + "<a href=\"../other.adoc#x\">relative</a>, <a href=\"mailto:a@example.com\">mail</a>.</p>"
                + "<img src=\"img/a.png\" alt=\"A\" width=\"10\"><img src=\"data:image/png;base64,iVBORw0KGgo=\" alt=\"B\">"
                + "<table><tr><th colspan=\"2\">h</th></tr><tr><td>1</td><td>2</td></tr></table>"
                + "<ul><li>one</li></ul><pre><code>a &lt; b</code></pre>"
                + "<span style=\"color:red\" data-x=\"1\" aria-label=\"l\">styled</span></div>";
        assertThat(sanitize(html)).isEqualTo(html);
    }

    @Test
    void dropsUnknownTagsButKeepsTheirText() {
        assertThat(sanitize("<custom-el foo=\"1\">text</custom-el>")).isEqualTo("text");
        assertThat(sanitize("<form><button>Go</button></form>")).isEqualTo("Go");
    }

    @Test
    void escapesStrayLessThan() {
        assertThat(sanitize("a < b and 1<2")).isEqualTo("a &lt; b and 1&lt;2");
    }

    @Test
    void writesAttributesNormalized() {
        assertThat(sanitize("<A HREF=x.html TITLE='say \"hi\"' title=second>x</A>"))
                .isEqualTo("<a href=\"x.html\" title=\"say &quot;hi&quot;\">x</a>");
    }

    @Test
    void isLinear() {
        String[] inputs = {
                "<".repeat(200_000), "<a ".repeat(70_000), "<a href=\"".repeat(20_000), "<!--".repeat(50_000),
                "<script>".repeat(25_000), "</".repeat(100_000), "<a b=c ".repeat(30_000), "&#".repeat(100_000),
                "<a href=\"" + "&#x6A".repeat(40_000) + "\">",
        };
        for (String in : inputs) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> sanitize(in));
        }
    }
}
