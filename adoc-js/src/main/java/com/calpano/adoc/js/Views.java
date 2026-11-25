package com.calpano.adoc.js;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Attrs;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Document;
import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.asciidoctor.ListBlock;
import com.calpano.adoc.asciidoctor.Node;
import com.calpano.adoc.asciidoctor.Nodes;
import com.calpano.adoc.asciidoctor.PreprocessorReader;
import com.calpano.adoc.asciidoctor.Reader;
import com.calpano.adoc.asciidoctor.Section;
import java.util.ArrayList;
import java.util.List;
import jsinterop.annotations.JsType;

/** What {@code nodes.js} does with nodes, as functions. Attributes are names and values in turns. */
@JsType(namespace = "adocjs")
public final class Views {

    private Views() {}

    static Attrs attrs(Object[] flat) {
        Attrs attrs = new Attrs();
        for (int i = 0; flat != null && i < flat.length; i += 2) {
            attrs.put((String) flat[i], flat[i + 1]);
        }
        return attrs;
    }

    static Object[] flat(Attrs attrs) {
        List<Object> flat = new ArrayList<>();
        attrs.forEach((name, value) -> {
            if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
                flat.add(name);
                flat.add(value instanceof Integer ? (Object) ((Integer) value).doubleValue() : value);
            }
        });
        return flat.toArray();
    }

    /** {@code document}, {@code section}, {@code list}, {@code list_item}, {@code block}, {@code inline} or {@code node}. */
    public static String kind(Object node) {
        return node instanceof Document ? "document"
                : node instanceof Section ? "section"
                : node instanceof ListBlock ? "list"
                : node instanceof ListBlock.Item ? "list_item"
                : node instanceof Block ? "block"
                : node instanceof Inline ? "inline" : "node";
    }

    // ------------------------------------------------------------------ nodes

    public static String context(Object node) {
        return ((Node) node).context();
    }

    public static Object parent(Object node) {
        return ((Node) node).parent();
    }

    public static Object document(Object node) {
        return ((Node) node).document();
    }

    public static String id(Object node) {
        return ((Node) node).id();
    }

    public static void setId(Object node, String id) {
        ((Node) node).setId(id);
    }

    public static String role(Object node) {
        return ((Node) node).role();
    }

    /** @param inherited the name on the document to look for when the node does not have it, or {@code null} */
    public static Object attribute(Object node, String name, String inherited) {
        Node it = (Node) node;
        Object value = it.attributes().get(name);
        if (value == null && inherited != null) {
            value = it.document().attributes().get(inherited);
        }
        return value instanceof Integer number ? (Object) number.doubleValue() : value;
    }

    public static boolean hasAttribute(Object node, String name) {
        return ((Node) node).hasAttr(name);
    }

    public static void setAttribute(Object node, String name, Object value) {
        ((Node) node).attributes().put(name, value);
    }

    public static void removeAttribute(Object node, String name) {
        ((Node) node).attributes().remove(name);
    }

    public static Object[] attributes(Object node) {
        return flat(((Node) node).attributes());
    }

    public static boolean option(Object node, String name) {
        return ((Node) node).option(name);
    }

    /** @param subs {@code null} for those of a paragraph */
    public static String applySubs(Object node, String text, String[] subs) {
        return subs == null ? ((Node) node).applySubs(text) : ((Node) node).applySubs(text, List.of(subs));
    }

    public static String imageUri(Object node, String target, String dirKey) {
        return ((Node) node).imageUri(target, dirKey);
    }

    public static String systemPath(Object node, String target, String start) {
        return ((Node) node).normalizeSystemPath(target, start, "path");
    }

    // ------------------------------------------------------------------ blocks

    public static String style(Object block) {
        return ((Block) block).style();
    }

    public static void setStyle(Object block, String style) {
        ((Block) block).setStyle(style);
    }

    public static int level(Object block) {
        return ((Block) block).level();
    }

    public static String title(Object block) {
        return ((Block) block).title();
    }

    public static String captionedTitle(Object block) {
        return ((Block) block).captionedTitle();
    }

    public static void setTitle(Object block, String title) {
        ((Block) block).setTitle(title);
    }

    public static boolean hasTitle(Object block) {
        return ((Block) block).hasTitle();
    }

    public static String[] lines(Object block) {
        return ((Block) block).lines().toArray(new String[0]);
    }

    public static String content(Object block) {
        return ((Block) block).content();
    }

    public static String convert(Object node) {
        return node instanceof Inline inline ? inline.convert() : ((Block) node).convert();
    }

    public static Object[] blocks(Object block) {
        return block instanceof ListBlock list && !list.items().isEmpty()
                ? list.items().toArray() : ((Block) block).blocks().toArray();
    }

    public static void append(Object block, Object child) {
        ((Block) block).add((Block) child);
    }

    public static void replace(Object block, int at, Object child) {
        ((Block) block).blocks().set(at, (Block) child);
    }

    public static void remove(Object block, int at) {
        ((Block) block).blocks().remove(at);
    }

    public static Object[] find(Object block, String context) {
        return ((Block) block).find(context).toArray();
    }

    public static Object[] sections(Object block) {
        return ((Block) block).sections().toArray();
    }

    public static String itemText(Object item) {
        return ((ListBlock.Item) item).text();
    }

    public static void setItemText(Object item, String text) {
        ((ListBlock.Item) item).setText(text);
    }

    public static String inlineText(Object inline) {
        return ((Inline) inline).text();
    }

    public static String inlineType(Object inline) {
        return ((Inline) inline).type();
    }

    public static String inlineTarget(Object inline) {
        return ((Inline) inline).target();
    }

    // ------------------------------------------------------------------ documents

    public static String baseDir(Object document) {
        return ((Document) document).baseDir();
    }

    public static String backend(Object document) {
        return ((Document) document).backend();
    }

    public static String doctype(Object document) {
        return ((Document) document).doctype();
    }

    public static int safe(Object document) {
        return ((Document) document).safe();
    }

    public static String doctitle(Object document) {
        return ((Document) document).doctitle(false, false);
    }

    public static String setDocumentAttribute(Object document, String name, String value) {
        return ((Document) document).setAttribute(name, value);
    }

    public static boolean deleteAttribute(Object document, String name) {
        return ((Document) document).deleteAttribute(name);
    }

    public static String counter(Object document, String name, String seed) {
        return String.valueOf(((Document) document).counter(name, seed));
    }

    public static Object reference(Object document, String id) {
        return ((Document) document).reference(id);
    }

    public static void log(Object document, String severity, String text) {
        Document it = (Document) document;
        it.log(Asciidoctor.Severity.valueOf(severity), it.location(), text);
    }

    // ------------------------------------------------------------------ readers

    public static boolean hasMoreLines(Object reader) {
        return ((Reader) reader).hasMoreLines();
    }

    public static String readLine(Object reader) {
        return ((Reader) reader).readLine();
    }

    public static String peekLine(Object reader) {
        return ((Reader) reader).peekLine();
    }

    public static String[] readLines(Object reader) {
        return ((Reader) reader).readLines().toArray(new String[0]);
    }

    public static String[] readerLines(Object reader) {
        return ((Reader) reader).lines().toArray(new String[0]);
    }

    public static void setReaderLines(Object reader, String[] lines) {
        ((Reader) reader).setLines(List.of(lines));
    }

    public static void pushInclude(Object reader, String[] lines, String file, String path, int line, Object[] attributes) {
        ((PreprocessorReader) reader).pushInclude(List.of(lines), file, path, line, attrs(attributes));
    }

    // ------------------------------------------------------------------ new nodes

    public static Object createBlock(Object parent, String context, String[] lines, Object[] attributes, String contentModel) {
        return contentModel == null
                ? Nodes.block((Block) parent, context, List.of(lines), attrs(attributes))
                : Nodes.block((Block) parent, context, contentModel, List.of(lines), attrs(attributes));
    }

    public static Object createImage(Object parent, Object[] attributes) {
        return Nodes.image((Block) parent, attrs(attributes));
    }

    public static Object createSection(Object parent, String title, Object[] attributes) {
        return Nodes.section((Block) parent, title, attrs(attributes));
    }

    public static Object createList(Object parent, String context) {
        return Nodes.list((Block) parent, context);
    }

    public static Object createItem(Object list, String text) {
        return Nodes.item((ListBlock) list, text);
    }

    public static Object createQuoted(Object parent, String type, String text, Object[] attributes) {
        return Nodes.quoted((Node) parent, type, text, attrs(attributes));
    }

    public static Object createLink(Object parent, String target, String text, Object[] attributes) {
        return Nodes.link((Node) parent, target, text, attrs(attributes));
    }

    public static Object createInlineImage(Object parent, String target, Object[] attributes) {
        return Nodes.inlineImage((Node) parent, target, attrs(attributes));
    }

    public static Object parse(Object parent, String[] lines) {
        return Nodes.parse((Block) parent, List.of(lines));
    }
}
