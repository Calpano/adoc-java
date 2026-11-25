package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Schema.Field;
import com.calpano.portabletext.Schema.Type;

/**
 * The schema for AsciiDoc: that of @portabletext/markdown, with the same names, and what AsciiDoc has
 * beyond Markdown.
 */
public final class AdocSchema {

    private static final Type BLOCK = Type.of("block");
    private static final Field TITLE = Field.string("title");
    private static final Field ANCHOR = Field.string("anchor");
    private static final Field CONTENT = Field.array("content");
    private static final Type IMAGE = Type.of("image", Field.string("src"), Field.string("alt"), TITLE,
            Field.string("width"), Field.string("height"), Field.string("link"), ANCHOR);
    private static final Type INLINE_IMAGE = Type.of("image", Field.string("src"), Field.string("alt"), TITLE,
            Field.string("width"), Field.string("height"), Field.string("link"));
    private static final Type MATH = Type.of("math", Field.string("notation"), Field.string("formula"), TITLE, ANCHOR);

    public static final Schema DEFAULT = Schema.empty()
            .withBlockFields(Field.bool("checked"), TITLE, ANCHOR)
            .withStyles("normal", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote")
            .withLists("number", "bullet", "task")
            .withDecorators("strong", "em", "code", "strike-through", "underline", "highlight", "subscript", "superscript")
            .withAnnotations(Type.of("link", Field.string("href"), TITLE))
            .withBlockObjects(
                    Type.of("callout", Field.string("tone"), CONTENT, TITLE, ANCHOR),
                    Type.of("code", Field.string("language"), Field.string("code"), TITLE, ANCHOR),
                    Type.of("horizontal-rule"),
                    Type.of("html", Field.string("html")),
                    IMAGE,
                    Type.of("table", Field.number("headerRows"), Field.number("footerRows"), Field.array("alignment"),
                            Field.array("rows", Type.of("row", Field.array("cells", Type.of("cell",
                                    Field.array("value"), Field.number("colSpan"), Field.number("rowSpan"))))),
                            TITLE, ANCHOR),
                    Type.of("definition-list", Field.array("items", Type.of("definition",
                            Field.array("terms", BLOCK), Field.array("content"))), TITLE, ANCHOR),
                    Type.of("example", CONTENT, Field.bool("collapsible"), TITLE, ANCHOR),
                    Type.of("sidebar", CONTENT, TITLE, ANCHOR),
                    MATH,
                    Type.of("video", Field.string("src"), Field.string("poster"), Field.string("width"),
                            Field.string("height"), TITLE, ANCHOR),
                    Type.of("audio", Field.string("src"), TITLE, ANCHOR))
            .withInlineObjects(
                    INLINE_IMAGE,
                    Type.of("math", Field.string("notation"), Field.string("formula")),
                    Type.of("footnote", CONTENT));

    private AdocSchema() {}
}
