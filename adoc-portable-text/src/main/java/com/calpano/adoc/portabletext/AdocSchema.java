package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Schema.Field;
import com.calpano.portabletext.Schema.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * The schema for AsciiDoc: that of @portabletext/markdown, with the same names, and what AsciiDoc has
 * beyond Markdown. There is a place in it for all that a document says.
 */
public final class AdocSchema {

    private static final Type BLOCK = Type.of("block");
    private static final Field ANCHOR = Field.string("anchor");
    private static final Field CONTENT = Field.array("content");
    /** {@code simple} or {@code compound}, where it is not the one that the content suggests. */
    private static final Field MODEL = Field.string("contentModel");
    /** What else there is in the line of attributes, by name. */
    private static final Field ATTRIBUTES = Field.object("attributes");

    private static final Type CELL = Type.of("cell", Field.array("value"), Field.number("colSpan"),
            Field.number("rowSpan"), Field.string("style"), Field.string("align"), Field.string("verticalAlign"), Field.string("background"));

    public static final Schema DEFAULT = Schema.empty()
            .withBlockFields(Field.bool("checked"), Field.string("title"), Field.array("titleContent", BLOCK), ANCHOR,
                    ATTRIBUTES, Field.object("list"), CONTENT)
            .withStyles("normal", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote")
            .withLists("number", "bullet", "task", "callout")
            .withDecorators("strong", "em", "code", "strike-through", "underline", "highlight", "subscript", "superscript")
            .withAnnotations(
                    Type.of("link", Field.string("href"), Field.string("title"), Field.bool("bare"),
                            Field.string("macro"), ATTRIBUTES),
                    Type.of("phrase", Field.string("of"), Field.string("role"), ANCHOR),
                    Type.of("index-entry", ATTRIBUTES),
                    Type.of("literal"))
            .withBlockObjects(
                    block("document-attributes", Field.string("author"), Field.string("revision"),
                            Field.array("entries")),
                    block("manpage-name", Field.string("title"), Field.array("names"), Field.string("purpose"), ANCHOR),
                    titled("callout", Field.string("tone"), CONTENT, MODEL),
                    titled("code", Field.string("language"), Field.string("code"), Field.string("source"),
                            Field.bool("literal")),
                    titled("quote", CONTENT, MODEL, Field.string("attribution"), Field.array("attributionContent", BLOCK),
                            Field.string("citetitle"), Field.array("citetitleContent", BLOCK)),
                    titled("verse", CONTENT, Field.string("attribution"), Field.array("attributionContent", BLOCK),
                            Field.string("citetitle"), Field.array("citetitleContent", BLOCK)),
                    titled("horizontal-rule"),
                    titled("page-break"),
                    titled("toc"),
                    titled("html", Field.string("html"), Field.string("source")),
                    titled("image", Field.string("src"), Field.string("alt"), Field.string("width"),
                            Field.string("height"), Field.string("link")),
                    titled("table", Field.number("headerRows"), Field.number("footerRows"), Field.array("alignment"),
                            Field.array("verticalAlignment"), Field.array("widths"),
                            Field.array("rows", Type.of("row", Field.array("cells", CELL)))),
                    titled("definition-list", Field.array("items", Type.of("definition",
                            Field.array("terms", BLOCK), CONTENT, MODEL))),
                    titled("example", CONTENT, MODEL, Field.bool("collapsible")),
                    titled("sidebar", CONTENT, MODEL),
                    titled("open", CONTENT, MODEL),
                    titled("math", Field.string("notation"), Field.string("formula")),
                    titled("video", Field.string("src"), Field.string("poster"), Field.string("width"),
                            Field.string("height")),
                    titled("audio", Field.string("src")))
            .withInlineObjects(marked(
                    Type.of("image", Field.string("src"), Field.string("alt"), Field.string("title"),
                            Field.string("width"), Field.string("height"), Field.string("link"), ANCHOR, ATTRIBUTES),
                    Type.of("icon", Field.string("name"), ATTRIBUTES),
                    Type.of("math", Field.string("notation"), Field.string("formula")),
                    Type.of("footnote", CONTENT, ANCHOR, Field.bool("reference")),
                    Type.of("anchor", ANCHOR, Field.string("text")),
                    Type.of("bibliography-anchor", ANCHOR, Field.string("text")),
                    Type.of("index-term", Field.array("terms"), ATTRIBUTES),
                    Type.of("key", Field.array("keys")),
                    Type.of("button", Field.string("text")),
                    Type.of("menu", Field.array("path")),
                    Type.of("html", Field.string("html"))));

    private AdocSchema() {}

    private static Type block(String name, Field... fields) {
        return new Type(name, List.of(fields));
    }

    /** With marks, which the specification has on spans only. */
    private static Type[] marked(Type... types) {
        Type[] result = new Type[types.length];
        for (int i = 0; i < types.length; i++) {
            List<Field> all = new ArrayList<>(types[i].fields());
            all.add(Field.array("marks"));
            result[i] = new Type(types[i].name(), all);
        }
        return result;
    }

    private static Type titled(String name, Field... fields) {
        List<Field> all = new ArrayList<>(List.of(fields));
        all.add(Field.string("title"));
        all.add(Field.array("titleContent", BLOCK));
        all.add(ANCHOR);
        all.add(ATTRIBUTES);
        return new Type(name, all);
    }
}
