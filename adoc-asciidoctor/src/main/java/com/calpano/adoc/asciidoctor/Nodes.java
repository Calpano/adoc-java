package com.calpano.adoc.asciidoctor;

import java.util.List;
import java.util.Map;

/** Makes nodes, for extensions. */
public final class Nodes {

    private Nodes() {}

    /** A block whose content is read as its kind usually is: {@code paragraph}, {@code listing}, {@code pass}, ... */
    public static Block block(Block parent, String context, List<String> lines, Map<String, ?> attributes) {
        return block(parent, context, contentModel(context), lines, attributes);
    }

    /** @param contentModel {@code compound}, {@code simple}, {@code verbatim}, {@code raw} or {@code empty} */
    public static Block block(
            Block parent, String context, String contentModel, List<String> lines, Map<String, ?> attributes) {
        Attrs attrs = attributes == null ? new Attrs() : new Attrs(attributes);
        Block block = new Block(parent, context, contentModel, lines, attrs);
        Object title = block.attributes.get("title");
        if (title != null) {
            block.setTitle(title.toString());
        }
        block.style = attrs.str("style");
        block.id = attrs.str("id");
        block.commitSubs();
        return block;
    }

    private static String contentModel(String context) {
        return switch (context) {
            case "listing", "literal" -> "verbatim";
            case "stem", "pass" -> "raw";
            case "open", "example", "quote", "sidebar" -> "compound";
            case "image", "audio", "video", "page_break", "thematic_break", "toc", "floating_title" -> "empty";
            default -> "simple";
        };
    }

    /** An image, with the attribute {@code target} and perhaps a {@code title}. */
    public static Block image(Block parent, Map<String, ?> attributes) {
        Attrs attrs = new Attrs(attributes);
        String target = attrs.str("target");
        if (target == null) {
            throw new IllegalArgumentException("an image needs a target");
        }
        if (attrs.get("alt") == null) {
            String alt = Str.stem(target, parent.document.v20).replace('_', ' ').replace('-', ' ');
            attrs.put("default-alt", alt);
            attrs.put("alt", alt);
        }
        Object title = attrs.remove("title");
        Object caption = title == null ? null : attrs.remove("caption");
        Block block = block(parent, "image", List.of(), attrs);
        if (title != null) {
            block.setTitle(title.toString());
            block.assignCaption(caption == null ? null : caption.toString(), "figure");
        }
        return block;
    }

    /** A section, one level below its parent. */
    public static Section section(Block parent, String title, Map<String, ?> attributes) {
        Section section = new Section(parent, parent.level() + 1);
        section.sectname = parent.document.doctype.equals("book") && section.level == 1 ? "chapter" : "section";
        section.setTitle(title);
        section.numbered = parent.document.hasAttr("sectnums") ? "true" : null;
        section.id = attributes == null ? null : new Attrs(attributes).str("id");
        if (section.id == null && parent.document.hasAttr("sectids")) {
            section.id = Section.generateId(section.title(), parent.document);
        }
        if (attributes != null) {
            section.attributes.putAll(attributes);
        }
        return section;
    }

    /** @param context {@code ulist}, {@code olist} or {@code colist} */
    public static ListBlock list(Block parent, String context) {
        return new ListBlock(parent, context);
    }

    public static ListBlock.Item item(ListBlock list, String text) {
        ListBlock.Item item = new ListBlock.Item(list, text);
        list.items.add(item);
        return item;
    }

    /** Formatted text: {@code strong}, {@code emphasis}, {@code monospaced}, {@code unquoted}, ... */
    public static Inline quoted(Node parent, String type, String text, Map<String, ?> attributes) {
        return new Inline(parent, "quoted", text, type, attributes == null ? null : new Attrs(attributes));
    }

    public static Inline link(Node parent, String target, String text, Map<String, ?> attributes) {
        return new Inline(parent, "anchor", text, "link", attributes == null ? null : new Attrs(attributes))
                .target(target);
    }

    public static Inline inlineImage(Node parent, String target, Map<String, ?> attributes) {
        Attrs attrs = attributes == null ? new Attrs() : new Attrs(attributes);
        if (attrs.get("alt") == null) {
            String alt = Str.stem(target, parent.document.v20).replace('_', ' ').replace('-', ' ');
            attrs.put("default-alt", alt);
            attrs.put("alt", alt);
        }
        return new Inline(parent, "image", null, "image", attrs).target(target);
    }

    /** Reads AsciiDoc into blocks below {@code parent}. */
    public static Block parse(Block parent, List<String> lines) {
        Parser.parseBlocks(new Reader(lines, null, parent.document.log), parent);
        return parent;
    }
}
