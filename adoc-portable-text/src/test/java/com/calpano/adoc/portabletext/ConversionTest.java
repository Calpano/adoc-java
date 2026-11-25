package com.calpano.adoc.portabletext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConversionTest {

    private static final AdocToPortableText.Options COUNTING =
            AdocToPortableText.Options.defaults().withKeys(Keys.counting());

    /** Short, and without keys: {@code h1:text|strong:text}, {@code type{json}}. */
    private static String shorthand(List<? extends Node> nodes) {
        List<String> out = new ArrayList<>();
        for (Node node : nodes) {
            switch (node) {
                case Block block -> {
                    StringBuilder text = new StringBuilder(block.style());
                    if (block.isListItem()) {
                        text.append(' ').append(block.listItem()).append(block.level());
                    }
                    block.more().forEach((name, value) -> text.append(' ').append(name).append('=').append(value));
                    text.append(':');
                    for (Node child : block.children()) {
                        text.append(' ').append(child instanceof Span span ? span(block, span) : shorthand(List.of(child)));
                    }
                    out.add(text.toString());
                }
                case ObjectNode object -> {
                    StringBuilder text = new StringBuilder(object.type()).append('{');
                    object.fields().forEach((name, value) -> text.append(text.charAt(text.length() - 1) == '{' ? "" : ", ")
                            .append(name).append('=').append(!object.nodes(name).isEmpty()
                                    ? "(" + shorthand(object.nodes(name)) + ")" : value));
                    out.add(text.append('}').toString());
                }
                case Span span -> out.add(span.text());
            }
        }
        return String.join(" / ", out);
    }

    private static String span(Block block, Span span) {
        List<String> marks = new ArrayList<>();
        for (String mark : span.marksOrNone()) {
            ObjectNode definition = block.markDef(mark);
            marks.add(definition == null ? mark : definition.fields().values().toString());
        }
        String text = "\"" + span.text().replace("\n", "\\n") + "\"";
        return marks.isEmpty() ? text : String.join("+", marks) + text;
    }

    private static String read(String adoc) {
        return shorthand(AdocToPortableText.convert(adoc));
    }

    @Test
    @DisplayName("the example of @portabletext/markdown, in AsciiDoc")
    void example() {
        assertThat(Json.write(AdocToPortableText.convert("= Hello *world*", COUNTING))).isEqualTo("""
                [{"_type":"block","_key":"k2","style":"h1","children":[\
                {"_type":"span","_key":"k0","text":"Hello ","marks":[]},\
                {"_type":"span","_key":"k1","text":"world","marks":["strong"]}],"markDefs":[]}]""");
        String adoc = "= Hello World\n\nThis is *bold* and _italic_ text with a https://example.com[link].\n\n"
                + "* First item\n* Second item";
        assertThat(PortableTextToAdoc.convert(AdocToPortableText.convert(adoc))).isEqualTo(adoc);
    }

    @ParameterizedTest
    @CsvSource(delimiterString = "=>", quoteCharacter = '\0', value = {
        "a `b` [.underline]#c# [.line-through]#d# #e# H~2~O x^2^ => "
                + "normal: \"a \" code\"b\" \" \" underline\"c\" \" \" strike-through\"d\" \" \" highlight\"e\" \" H\" subscript\"2\" \"O x\" superscript\"2\"",
        "*a _b_* => normal: strong\"a \" strong+em\"b\"",
        "https://x.org[a *b*] => normal: [https://x.org]\"a \" [https://x.org]+strong\"b\"",
        "https://x.org => normal: [https://x.org]\"https://x.org\"",
        "link:++a b++[x] => normal: [a b]\"x\"",
        "mailto:a@b.org[x,title=\"T\"] => normal: [mailto:a@b.org, T]\"x\"",
        "link:a.html[x,title=\"T\"] => normal: [a.html, T]\"x\"",
        "xref:other.adoc#x[y] xref:z[] => normal: [other.adoc#x]\"y\" \" \" [#z, true]\"[z]\"",
        "don't -- (C) ... -> => normal: \"don't -- (C) ... ->\"",
        "\"`q`\" &copy; &#8364; {plus} => normal: \"“q” © € +\"",
        "a +++<u>b</u>+++ => normal: \"a \" html{html=<u>} \"b\" html{html=</u>}",
        "`it's` pass:[it's] => normal: code\"it’s\" \" \" []\"it's\"",
        "[.r]#a# [#i.r]*b* => normal: [r]\"a\" \" \" [strong, r, i]+strong\"b\"",
        "a[[i]] [[j,k]]b ((c)) (((d,e))) => normal: \"a\" anchor{anchor=i} \" \" anchor{anchor=j, text=k} \"b \" []\"c\" \" \" index-term{terms=[d, e]}",
        "icon:x[2x] https://x.org[a,role=r] https://x.org[https://x.org] => normal: icon{name=x, attributes={size=2x}} \" \" [https://x.org, {role=r}]\"a\" \" \" [https://x.org, false]\"https://x.org\"",
        "a footnote:i[b] footnote:i[] => normal: \"a \" footnote{content=(normal: \"b\"), anchor=i} \" \" footnote{content=(normal: \"b\"), anchor=i, reference=true}",
        "image:a/b.png[] image:c.png[C,10] => normal: image{src=a/b.png} \" \" image{src=c.png, alt=C, width=10}",
        "stem:[x^2] latexmath:[a < b] => normal: math{notation=asciimath, formula=x^2} \" \" math{notation=latexmath, formula=a < b}",
        "a.footnote:[A _b_.] => normal: \"a.\" footnote{content=(normal: \"A \" em\"b\" \".\")}",
        "{undefined} pass:c[*a*] => normal: \"{undefined} *a*\"",
        "[.json-object]`+{\"_type\":\"x\",\"a\":1}+` => normal: x{a=1}",
        "''' => horizontal-rule{}",
        "image::a.png[A] => image{src=a.png, alt=A}",
        "video::a.mp4[width=10] => video{src=a.mp4, width=10}",
        "NOTE: Hi. => callout{tone=note, content=(normal: \"Hi.\")}",
    })
    void inline(String adoc, String expected) {
        assertThat(read(adoc.strip())).isEqualTo(expected.strip());
    }

    @Test
    void blocks() {
        assertThat(read("= A\n\np\n\n== B\n\n=== C\n\n[discrete]\n====== D"))
                .isEqualTo("h1: \"A\" / normal: \"p\" / h2: \"B\" / h3: \"C\" / h6: \"D\"");
        assertThat(read("a\nb +\nc")).isEqualTo("normal: \"a b\\nc\"");
        assertThat(read("____\na\n\nb\n____")).isEqualTo("blockquote: \"a\" / blockquote: \"b\"");
        assertThat(read("[verse]\na\nb")).isEqualTo("verse{content=(normal: \"a\\nb\")}");
        assertThat(read("* a\n** b\n. c\n* d\n\n[start=3]\n. e\n* [x] f\n* [ ] g"))
                .isEqualTo("normal bullet1: \"a\" / normal bullet2: \"b\" / normal number3: \"c\" / normal bullet1: \"d\" / "
                        + "normal number1 list={attributes={start=3}}: \"e\" / normal task2 checked=true: \"f\" / normal task2 checked=false: \"g\"");
        assertThat(read("[source,java]\n----\n\na\n b <1>\n\n----")).isEqualTo("code{language=java, code=a\n b <1>}");
        assertThat(read("....\na\n....")).isEqualTo("code{code=a, literal=true}");
        assertThat(read("++++\n<b>&amp;</b>\n++++")).isEqualTo("html{html=<b>&amp;</b>}");
        assertThat(read("[stem]\n++++\nx < 1\n++++")).isEqualTo("math{notation=asciimath, formula=x < 1}");
        assertThat(read(".T\n[#i]\n====\na\n\n* b\n====")).isEqualTo(
                "example{content=(normal: \"a\" / normal bullet1: \"b\"), title=T, anchor=i}");
        assertThat(read("****\na\n****")).isEqualTo("sidebar{content=(normal: \"a\")}");
        assertThat(read("a:: b\nc::\nd::\n+\n----\ne\n----")).isEqualTo(
                "definition-list{items=(definition{terms=(normal: \"a\"), content=(normal: \"b\")} / "
                        + "definition{terms=(normal: \"c\" / normal: \"d\"), content=(code{code=e})})}");
        assertThat(read("[cols=\"<,^\"]\n|===\n|a |b\n\n2+|c\na|* d\n|\n|===")).isEqualTo(
                "table{headerRows=1, alignment=[left, center], rows=("
                        + "row{cells=(cell{value=(normal: \"a\")} / cell{value=(normal: \"b\")})} / "
                        + "row{cells=(cell{value=(normal: \"c\"), colSpan=2})} / "
                        + "row{cells=(cell{value=(normal bullet1: \"d\")} / cell{value=(normal: \"\")})})}");
        assertThat(read("[#x]\n.T\na")).isEqualTo("normal title=T anchor=x: \"a\"");
        assertThat(read("<<_b>>\n\n== B")).isEqualTo("normal: [#_b, true]\"B\" / h2 anchor=_b: \"B\"");
        assertThat(read("{empty}")).isEqualTo("normal: \"\"");
        assertThat(read("")).isEmpty();
        assertThat(read("[source,json:object]\n----\n{\"_type\":\"chart\",\"data\":[1]}\n----")).isEqualTo("chart{data=[1]}");
    }

    private static List<Degradation.Type> lost(String adoc, Schema schema) {
        List<Degradation.Type> types = new ArrayList<>();
        AdocToPortableText.convert(adoc, AdocToPortableText.Options.defaults().withSchema(schema).withDegradations(
                report -> report.degradations().forEach(it -> types.add(it.type()))));
        return types;
    }

    @ParameterizedTest
    @CsvSource(delimiterString = "=>", quoteCharacter = '\0', value = {
        "*a* => DECORATOR_DROPPED", "https://x.org[a] => ANNOTATION_DROPPED", "== a => STYLE_FALLBACK",
        "* a => LIST_FLATTENED", "''' => HORIZONTAL_RULE_TO_TEXT", "image::a.png[] => IMAGE_TO_TEXT",
        "NOTE: a => CALLOUT_FALLBACK,STYLE_FALLBACK", "a:: b => DEFINITION_LIST_FLATTENED", "stem:[x] => MATH_TO_TEXT",
        "a footnote:[b] => FOOTNOTE_TO_TEXT", "video::a[] => MEDIA_TO_LINK", "a[[x]] => ANCHOR_DROPPED",
        "((x))(((y))) => INDEX_TERM_DROPPED", "[.x]#a# => ROLE_DROPPED", "toc::[] => PLACEHOLDER_DROPPED"})
    @DisplayName("what the schema does not have is said, and its text stays")
    void degradations(String adoc, String types) {
        Schema schema = Schema.empty();
        String toc = adoc.startsWith("toc") ? ":toc: macro\n\n" : "";
        assertThat(lost(toc + adoc.strip(), schema).stream().distinct().map(Degradation.Type::name).toList())
                .containsExactlyInAnyOrder(types.strip().split(","));
    }

    @Test
    @DisplayName("nothing is said when nothing is lost")
    void lossless() {
        assertThat(lost("= A\n\na *b*\n\n* c\n\n----\nd\n----\n\n|===\n|e\n|===", AdocSchema.DEFAULT)).isEmpty();
    }

    @Test
    void reports() {
        assertThatThrownBy(() -> AdocToPortableText.convert("== a\n\n*b* and *c*", AdocToPortableText.Options.defaults()
                .withSchema(Schema.empty()).withDegradations(report -> {
                    throw new IllegalStateException(report.message());
                })))
                .hasMessage("AsciiDoc could not be converted without loss:\n"
                        + "- `==` heading became a normal paragraph: the schema has no `h2` style\n"
                        + "- Removed strong formatting, kept the text: the schema has no such decorator (2×, \"b\", \"c\")");
    }

    @Test
    void matchers() {
        Schema schema = AdocSchema.DEFAULT.withStyles("normal", "heading 2");
        Matchers matchers = Matchers.defaults()
                .withStyle("h2", context -> context.schema().styles().contains("heading 2") ? "heading 2" : null)
                .withType("blockquote", (context, value, inline) -> new ObjectNode("quote", context.keys().get(), value))
                .withType("list", (context, value, inline) -> new ObjectNode("list", context.keys().get(), value));
        assertThat(shorthand(AdocToPortableText.convert("== A\n\n[quote,B,C]\nd\n\n* [x] e\n* f\n+\ng",
                        AdocToPortableText.Options.defaults().withSchema(schema).withMatchers(matchers))))
                .isEqualTo("heading 2: \"A\" / quote{content=(normal: \"d\"), attribution=B, citetitle=C} / "
                        + "list{kind=task, items=(list-item{checked=true, content=(normal: \"e\")} / "
                        + "list-item{content=(normal: \"f\" / normal: \"g\")})}");
    }

    @Test
    void options() {
        AdocToPortableText.Options options = AdocToPortableText.Options.defaults();
        assertThat(shorthand(AdocToPortableText.convert("don't -- (C) +++<i>x</i>+++",
                        options.withTypography(AdocToPortableText.Typography.UNICODE)
                                .withInlineHtml(AdocToPortableText.InlineHtml.TEXT))))
                .isEqualTo("normal: \"don’t\u2009—\u2009© <i>x</i>\"");
        assertThat(read("[.lead]\na [.x]#b#")).isEqualTo("normal attributes={role=lead}: \"a \" [x]\"b\"");
        assertThat(shorthand(AdocToPortableText.convert("[.lead]\na [.x]#b#",
                        options.withSchema(AdocSchema.DEFAULT.withStyles("normal", "lead").withDecorators("x")))))
                .isEqualTo("lead: \"a \" x\"b\"");
    }

    // ------------------------------------------------------------------ to AsciiDoc

    private static String write(Node... nodes) {
        return PortableTextToAdoc.convert(List.of(nodes));
    }

    @Test
    @DisplayName("what need not be escaped is not")
    void escapes() {
        assertThat(write(Block.of("normal", Span.of("It's 2 * 3, a_b & c: (see [1]) #5 -- e.g. x/y?"))))
                .isEqualTo("It's 2 * 3, a_b & c: (see [1]) #5 -- e.g. x/y?");
        assertThat(write(Block.of("normal", Span.of("* not an item")))).isEqualTo("{empty}* not an item");
        assertThat(write(Block.of("normal", Span.of("not *bold* text")))).isEqualTo("not ++*bold*++ text");
        assertThat(write(Block.of("normal", Span.of("see https://x.org now")))).isEqualTo("see ++https://x.org++ now");
        assertThat(write(Block.of("normal", Span.of("{name}")))).isEqualTo("\\{name}");
        assertThat(write(Block.of("normal", Span.of("a"), Span.of("b", "strong"), Span.of(" c "), Span.of("d", "em"))))
                .isEqualTo("a**b** c _d_");
        assertThat(write(Block.of("h2", Span.of("a\nb")))).isEqualTo("== apass:[<br>]b");
        assertThat(write(Block.of("normal", Span.of("")))).isEqualTo("{empty}");
        assertThat(write(Block.of("normal", Span.of("a*b", "code")))).isEqualTo("`a*b`");
        assertThat(write(Block.of("normal", Span.of("*b*", "code")))).isEqualTo("`+*b*+`");
        assertThat(write()).isEmpty();
    }

    @Test
    void structures() {
        assertThat(write(Block.of("h1", Span.of("A")), Block.of("h2", Span.of("B")), Block.of("h4", Span.of("C")),
                        Block.of("h1", Span.of("D")), Block.of("h3", Span.of("E"))))
                .isEqualTo("= A\n\n== B\n\n[discrete]\n==== C\n\n[discrete]\n= D\n\n=== E");
        assertThat(write(Block.item("bullet", 1, Span.of("a")), Block.item("number", 2, Span.of("b")),
                        Block.item("task", 1, Span.of("c")).with("checked", true), Block.item("number", 1, Span.of("d"))))
                .isEqualTo("* a\n. b\n* [x] c\n\n//-\n\n. d");
        assertThat(write(Block.item("bullet", 1, Span.of("a")), Block.item("number", 2, Span.of("b")),
                        Block.item("bullet", 2, Span.of("c"))))
                .isEqualTo("* a\n. b\n\n+\n//-\n** c");
        assertThat(write(Block.of("blockquote", Span.of("a")), Block.of("blockquote", Span.of("b")), Block.of("normal", Span.of("c"))))
                .isEqualTo("____\na\n\nb\n____\n\nc");
        assertThat(write(RandomText.object("code", "language", "java", "code", "x\n----\ninclude::a[]")))
                .isEqualTo("[source,java]\n-----\nx\n----\n\\include::a[]\n-----");
        assertThat(write(RandomText.object("image", "src", "a.png", "alt", "A \"b\"", "title", "T")))
                .isEqualTo(".T\nimage::a.png[alt=\"A \\\"b\\\"\"]");
        assertThat(write(new ObjectNode("chart", "k", Map.of("data", List.of(1)))))
                .isEqualTo("[source,json:object]\n----\n{\"_type\":\"chart\",\"_key\":\"k\",\"data\":[1]}\n----");
        assertThat(write(new ObjectNode("image", "k", Map.of("asset", "x"))))
                .as("an image that is not what AsciiDoc has").startsWith("[source,json:object]");
        assertThat(write(Block.of("normal", Span.of("a "), new ObjectNode("x", "k", Map.of()))))
                .isEqualTo("a [.json-object]`{\"_type\":\"x\",\"_key\":\"k\"}`".replace("`{", "``pass:c[{").replace("}`", "}]``"));
    }

    @Test
    @DisplayName("what there is no AsciiDoc for is in comments, which nobody sees, and comes back")
    void notes() {
        Block block = Block.of("normal", Span.of("a", "c"), Span.of("b", "no name")).withMarkDefs(
                List.of(new ObjectNode("comment", "c", Map.of("text", "x"))));
        List<Node> nodes = List.of(block, Block.item("square", 2, Span.of("d")), Block.of("no name", Span.of("e")));
        String adoc = PortableTextToAdoc.convert(nodes, PortableTextToAdoc.Options.defaults().withDegradations(report -> {
            throw new AssertionError(report.message());
        }));
        assertThat(adoc.replaceAll("pass:\\[<!--/?pt:.*?-->]", "")).isEqualTo("ab\n\n[level=\"2\"]\n* d\n\ne");
        assertThat(Canonical.same(AdocToPortableText.convert(adoc), nodes)).isTrue();
        assertThat(com.calpano.adoc.asciidoctor.Asciidoctor.convert(adoc, com.calpano.adoc.asciidoctor.Asciidoctor.Options.defaults()))
                .contains("<li>\n<p><!--pt:block");
    }

    @ParameterizedTest
    @DisplayName("what AsciiDoc says is said again, as it was")
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "= T\nA B <a@b.org>; C D\nv1, 2020-01-01: R\n:x: y\n:!z:\n\np",
        "* a\n+\nb\n* c\n+\n----\nd\n----",
        "* a\n** b\n\n+\nc",
        ".T\n[square]\n* a",
        "[loweralpha%reversed,start=\"3\"]\n. a",
        "a:: b\n+\nc",
        "[qanda]\na:: b",
        "[quote,attribution=\"A\",citetitle=\"C\"]\n____\na\n____",
        "[verse,attribution=\"A\"]\n____\na\n  b\n____",
        "[abstract]\n--\na\n--",
        "--\na\n--",
        "[sidebar]\na",
        "[NOTE]\n====\na\n====",
        ".a *b*\n[#i.r%o,x=\"y\"]\nc",
        "....\na\n....",
        "[source]\n----\na\n----",
        "[source%linenums,java,highlight=\"1\"]\n----\na\n----",
        ":v: 1\n\n[source,java,subs=\"+attributes\"]\n----\n{v}\n----",
        "toc::[]",
        "<<<",
        "a\n\n:x: y\n\nb",
        "----\na <1>\n----\n\n<1> b",
        "[cols=\"1,^.^3\",frame=\"none\"]\n|===\n|a h|b\n>|c a|\nd\n|===",
        "[appendix]\n== A",
        "== A\n\n[discrete]\n=== B",
        "[bibliography]\n* [[[a,1]]] b",
        ":experimental:\n\nkbd:[Ctrl+T] btn:[OK] menu:File[Save > As]",
        "image::a.png[float=\"left\"]",
        "a +++<kbd>+++b+++</kbd>+++",
        "See <<a>>.\n\n[#a]\n== A *b*",
    })
    void faithful(String adoc) {
        assertThat(lost(adoc, AdocSchema.DEFAULT)).isEmpty();
        String back = PortableTextToAdoc.convert(AdocToPortableText.convert(adoc));
        assertThat(back.replaceAll("[\\[\\],\"]", "").replace("float=left", "").replaceAll("\\s+", ""))
                .isEqualTo(adoc.replaceAll("[\\[\\],\"]", "").replace("float=left", "").replaceAll("\\s+", ""));
    }

    @Test
    void renderers() {
        Renderers renderers = Renderers.defaults()
                .withType("chart", (object, inline, nested) -> "chart::" + object.get("id") + "[]")
                .withType("box", (object, inline, nested) -> "[.box]\n--\n" + nested.render(object.nodes("content")) + "\n--")
                .withStyle("lead", (block, children) -> "[.big]\n" + children)
                .withMark("comment", (definition, children, text) -> children + " (" + definition.get("text") + ")")
                .withListItem("number", (block, children, depth, index) -> index + ". " + children)
                .withHardBreak("{nbsp}+\n")
                .withUnknownType((object, inline, nested) -> "// " + object.type())
                .withBlockSpacing((current, next) -> next.type().equals("chart") ? "\n" : null);
        Block block = Block.of("lead", Span.of("a\n"), Span.of("b", "c")).withMarkDefs(
                List.of(new ObjectNode("comment", "c", Map.of("text", "x"))));
        assertThat(PortableTextToAdoc.convert(List.of(block, RandomText.object("chart", "id", 7),
                                RandomText.object("box", "content", List.of(Block.of("normal", Span.of("in")).toJson())),
                                RandomText.object("other"), Block.item("number", 1, Span.of("d")), Block.item("number", 1, Span.of("e"))),
                        PortableTextToAdoc.Options.defaults().withRenderers(renderers)))
                .isEqualTo("[.big]\na{nbsp}+\nb (x)\nchart::7[]\n\n[.box]\n--\nin\n--\n\n// other\n\n1. d\n2. e");
    }

    @Test
    @DisplayName("a schema keeps what it does not have as JSON")
    void schema() {
        assertThat(PortableTextToAdoc.convert(List.of(new ObjectNode("horizontal-rule", "k", Map.of())),
                        PortableTextToAdoc.Options.defaults().withSchema(Schema.empty())))
                .isEqualTo("[source,json:object]\n----\n{\"_type\":\"horizontal-rule\",\"_key\":\"k\"}\n----");
    }

    @Test
    @DisplayName("documents do not reach files")
    void secure() {
        assertThat(read("include::/etc/passwd[]")).isEqualTo("normal: [/etc/passwd, {role=include}, true]\"/etc/passwd\"").doesNotContain("root:");
        assertThat(PortableText.toPlainText(AdocToPortableText.convert("{user-home}"))).doesNotContain("/");
    }
}
