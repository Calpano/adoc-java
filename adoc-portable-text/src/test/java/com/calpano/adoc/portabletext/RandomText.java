package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Makes up Portable Text that has AsciiDoc for all of it, with text that looks like AsciiDoc. */
final class RandomText {

    private static final String[] PIECES = {
        "word", "two words", "a", " ", "  ", "*", "**", "_", "__", "`", "``", "#", "##", "^", "~", "+", "++", " +", "*a*", "_b_",
        "`c`", "a*b*c", "{empty}", "{x}", "\\", "\\*", "[", "]", "[a]", "[[id]]", "<<ref>>", "<<a,b>>", "<b>", "<u>", "</u>", "&",
        "&amp;", "&#169;", "&copy;", "http://x.org", "https://x.org/a_b?c=d&e=f", "a@b.org", "mailto:a@b.c[d]", "link:x[y]",
        "xref:x[y]", "image:x.png[]", "image::x.png[]", "include::x[]", "ifdef::x[]", "endif::[]", "* item", ". item", "- item",
        "1. item", "a. item", "a:: b", "term::", "= Title", "== Title", "====", "----", "....", "____", "****", "++++", "|===",
        "--", "'''", "---", "***", "<<<", "//", "// c", "////", ":a: b", ":!a:", ".Title", "NOTE: x", "TIP: y", "[NOTE]", "toc::[]",
        "don't", "'q'", "\"q\"", "\"`q`\"", "'`q`'", "(C)", "(R)", "(TM)", "->", "=>", "<-", "<=", "...", "a--b", "a -- b", "((x))",
        "(((x)))", "pass:[x]", "+++x+++", "$$x$$", "stem:[x]", "kbd:[x]", "btn:[x]", "footnote:[x]", "anchor:x[]", "|", "!", "a|b",
        "!===", "äö", "😀", "—", "’", "x=y", ",", "a,b", ":", ";", "%", "$", "/", "?", "!", "<1>", "<.>", "<!--1-->",
        "{counter:x}", "{set:a:b}", "[x]", "[ ] z", "[*]", "indexterm:[a]", "menu:a[b]", "\u00a0", "\u200b", "icon:x[]", "[.r]#x#",
        "{sp}", "{nbsp}", "{doctitle}", "I.", "i)", "+x+", "^x^", "~x~", "x^2^", "\"", "'", "''", "'a", "a'", "_a", "a_", "*a", "a*"};
    private static final String[] MARKS = {
        "strong", "em", "code", "underline", "strike-through", "highlight", "subscript", "superscript", "custom-mark",
        "strong", "em", "code", "odd mark"};
    private static final String[] VALUES = {"x", "a b", "a,b", "1", "", "x=y", "\"q\"", "{x}", "[b]", "it's", "ä", "a]"};
    private static final String[] ROLES = {"red", "big red", "x-y", "a_b"};
    private static final String[] HREFS = {
        "https://example.org", "http://x.org/a_b*c?d=e&f=[g]", "#anchor", "other.adoc", "other.adoc#x", "mailto:a@b.org",
        "a b.html", "x.html", "/a/b", "https://x.org/(y)", "ftp://x.org/", "../x.png"};

    private final Random random;

    RandomText(long seed) {
        random = new Random(seed);
    }

    private <T> T one(T[] of) {
        return of[random.nextInt(of.length)];
    }

    private boolean chance(double of) {
        return random.nextDouble() < of;
    }

    String text(boolean breaks) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(5); i >= 0; i--) {
            out.append(one(PIECES)).append(chance(0.5) ? " " : "");
        }
        return breaks && chance(0.1) ? out.append("\n").append(one(PIECES)).toString() : out.toString();
    }

    private Block inline(String style, boolean breaks) {
        List<Node> children = new ArrayList<>();
        List<ObjectNode> definitions = new ArrayList<>();
        for (int i = random.nextInt(4); i >= 0; i--) {
            if (chance(0.08)) {
                children.add(inlineObject());
                continue;
            }
            List<String> marks = new ArrayList<>();
            while (chance(0.3) && marks.size() < 3) {
                marks.add(one(MARKS));
            }
            if (chance(0.15)) {
                Map<String, Object> link = new LinkedHashMap<>();
                link.put("href", one(HREFS));
                if (chance(0.2)) {
                    link.put("title", one(new String[] {"A title", "a \"b\" c", "x=y, z"}));
                }
                definitions.add(new ObjectNode("link", "d" + definitions.size(), link));
                marks.add(definitions.getLast().key());
            }
            if (chance(0.1)) {
                definitions.add(annotation("d" + definitions.size()));
                marks.add(definitions.getLast().key());
            }
            String text = chance(0.6) ? one(new String[] {"plain words", " and ", "some text ", "x", "see"}) : text(breaks);
            children.add(new Span(null, text, marks));
        }
        Block block = new Block(Block.TYPE, null, style, children, definitions, null, null, Map.of());
        return chance(0.02) ? block.with("custom", List.of(one(VALUES))) : block;
    }

    private ObjectNode annotation(String key) {
        Map<String, Object> fields = new LinkedHashMap<>();
        String type = one(new String[] {"phrase", "index-entry", "literal", "comment", "link"});
        switch (type) {
            case "phrase" -> {
                if (chance(0.4)) {
                    fields.put("of", one(new String[] {"strong", "em", "code", "subscript"}));
                }
                fields.put("role", one(ROLES));
                if (chance(0.3)) {
                    fields.put("anchor", "p" + random.nextInt(1000));
                }
            }
            case "index-entry" -> {
                if (chance(0.3)) {
                    fields.put("attributes", Map.of("see", "other"));
                }
            }
            case "comment" -> fields.put("text", one(VALUES));
            case "link" -> {
                fields.put("href", one(HREFS));
                switch (random.nextInt(4)) {
                    case 0 -> fields.put("attributes", attributes("role", "window", "options"));
                    case 1 -> fields.put("bare", chance(0.5));
                    case 2 -> fields.put("macro", "link");
                    default -> fields.put("custom", 1);
                }
            }
            default -> {
                // It has no fields.
            }
        }
        return new ObjectNode(type, key, fields);
    }

    private Map<String, Object> attributes(String... names) {
        Map<String, Object> all = new LinkedHashMap<>();
        for (String name : names) {
            if (chance(0.5)) {
                all.put(name, switch (name) {
                    case "role" -> one(ROLES);
                    case "options" -> one(new String[] {"x", "x,y"});
                    default -> one(VALUES);
                });
            }
        }
        if (all.isEmpty()) {
            all.put("role", "r");
        }
        return all;
    }

    /** The block with what AsciiDoc has in a line of attributes. */
    private Block attributed(Block block) {
        Block result = block;
        if (chance(0.15)) {
            result = result.with("attributes", attributes("style", "role", "options", "name", "reftext"));
        }
        if (chance(0.05)) {
            result = result.with("title", "ab").with("titleContent", List.of(Block.of("normal", Span.of("a", "em"), Span.of("b")).toJson()));
        }
        return result;
    }

    private ObjectNode inlineObject() {
        return switch (random.nextInt(13)) {
            case 4 -> object("anchor", "anchor", "i" + random.nextInt(1000));
            case 5 -> object("anchor", "anchor", "i" + random.nextInt(1000), "text", one(VALUES));
            case 6 -> object("index-term", "terms", List.of(one(VALUES), "b"));
            case 7 -> object("key", "keys", List.of("Ctrl", one(new String[] {"T", "]", "+"})));
            case 8 -> object("menu", "path", List.of("File", "Save"));
            case 9 -> object("icon", "name", "tags", "attributes", attributes("role", "size"));
            case 10 -> object("html", "html", one(new String[] {"<b>", "</b>", "<br>", "<!-- x -->", "&loz;"}));
            case 11 -> object("image", "src", "a.png", "attributes", attributes("role", "float"), "anchor", "im" + random.nextInt(1000));
            case 12 -> object("button", "text", one(VALUES));
            case 0 -> object("image", "src", "a.png", "alt", one(new String[] {"An image", "x, \"y\" z"}));
            case 1 -> object("math", "notation", "latexmath", "formula", one(new String[] {"x^2", "a_{1} < [b]"}));
            case 2 -> object("footnote", "content", List.of(inline("normal", false).toJson()));
            default -> object("thing", "a", 1, "b", List.of(text(false)));
        };
    }

    private static long keys;

    static ObjectNode object(String type, Object... fields) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            map.put((String) fields[i], fields[i + 1]);
        }
        return new ObjectNode(type, String.format("%012x", keys++), map);
    }

    List<Node> nodes(int depth) {
        List<Node> nodes = new ArrayList<>();
        int count = 1 + random.nextInt(depth == 0 ? 6 : 3);
        while (nodes.size() < count) {
            switch (random.nextInt(depth > 1 ? 4 : 10)) {
                case 9 -> {
                    if (chance(0.15)) {
                        nodes.add(object("document-attributes", "entries", List.of(object("attribute", "name",
                                one(new String[] {"foo", "experimental", "icons", "imagesdir", "hardbreaks-option"}), "value",
                                one(new String[] {"a", "", "a b"})).toJson())));
                    } else {
                        nodes.add(block(depth));
                    }
                }
                case 0 -> nodes.add(inline(one(new String[] {"h1", "h2", "h3", "h4", "h5", "h6"}), true));
                case 1 -> nodes.add(inline(one(new String[] {"blockquote", "normal", "lead"}), true));
                case 2 -> list(nodes);
                case 3 -> {
                    Block block = inline("normal", true);
                    if (chance(0.15)) {
                        block = block.with("title", text(false).strip().isEmpty() ? "T" : text(false) + "t");
                    }
                    if (chance(0.15)) {
                        block = block.with("anchor", "id" + random.nextInt(1000));
                    }
                    nodes.add(attributed(block));
                }
                default -> nodes.add(block(depth));
            }
        }
        return nodes;
    }

    private void list(List<Node> nodes) {
        int level = chance(0.05) ? 3 : 1;
        String[] kinds = new String[6];
        for (int i = 1 + random.nextInt(5); i > 0; i--) {
            if (kinds[level] == null) {
                kinds[level] = one(new String[] {"bullet", "number", "task", "bullet", "number", "callout"});
            }
            Block item = inline(chance(0.03) ? "h2" : "normal", true).withList(kinds[level].equals("number") || kinds[level].equals("callout")
                    ? kinds[level] : chance(0.02) ? "square" : one(new String[] {"bullet", "task"}), level);
            if (chance(0.1)) {
                Map<String, Object> head = new LinkedHashMap<>();
                head.put("attributes", attributes("role", "style", "start"));
                item = item.with("list", chance(0.2) ? Map.of() : head);
            }
            if (chance(0.15)) {
                item = item.with("content", content(2));
            }
            nodes.add(item.listItem().equals("task") ? item.with("checked", chance(0.5)) : item);
            int next = Math.max(1, Math.min(5, level + random.nextInt(4) - 2 + (chance(0.5) ? 1 : 0)));
            next = chance(0.05) ? Math.min(5, level + 2) : Math.min(next, level + 1);
            for (int deeper = next + 1; deeper < kinds.length; deeper++) {
                kinds[deeper] = null;
            }
            level = next;
        }
    }

    private List<Object> content(int depth) {
        return nodes(depth + 1).stream().map(it -> (Object) it.toJson()).toList();
    }

    private ObjectNode block(int depth) {
        ObjectNode object = switch (random.nextInt(16)) {
            case 11 -> object("quote", "content", content(depth), "attribution", one(VALUES));
            case 12 -> object("open", "content", content(depth));
            case 13 -> object("verse", "content", List.of(inline("normal", false).toJson()));
            case 14 -> object("page-break");
            case 15 -> object("code", "code", code() + one(new String[] {" ", "\n", "\n\n", "\t\nx ", "\r\n"}), "literal", true);
            case 0 -> object("code", "language", one(new String[] {"java", "c++", "x y"}), "code", code());
            case 1 -> object("code", "code", code());
            case 2 -> object("horizontal-rule");
            case 3 -> object("html", "html", "<div>\n" + one(PIECES) + "</div>");
            case 4 -> object("image", "src", "a/b.png", "alt", one(new String[] {"An image", "x, \"y\" [z]"}), "width", "20%");
            case 5 -> object("callout", "tone", one(new String[] {"note", "tip", "warning", "odd"}), "content", content(depth));
            case 6 -> object("example", "content", content(depth));
            case 7 -> object("sidebar", "content", content(depth));
            case 8 -> object("definition-list", "items", List.of(
                    object("definition", "terms", List.of(inline("normal", false).toJson()), "content", content(depth)).toJson(),
                    object("definition", "terms", List.of(inline("normal", false).toJson(), inline("normal", false).toJson()),
                            "content", List.of(inline("normal", true).toJson())).toJson()));
            case 9 -> object("thing", "x", text(true), "y", content(depth));
            default -> table(depth);
        };
        if (chance(0.15) && !object.type().equals("thing")) {
            object = object.with("attributes", attributes("role", "options", "name"));
        }
        if (chance(0.1) && List.of("example", "sidebar", "open", "quote").contains(object.type())) {
            object = object.with("contentModel", "simple").with("content", List.of(inline("normal", false).toJson()));
        }
        return chance(0.2) && !List.of("horizontal-rule", "html", "thing", "page-break").contains(object.type())
                ? object.with("title", one(new String[] {"A title", "x *y* z", ".a"})) : object;
    }

    private String code() {
        StringBuilder out = new StringBuilder("x");
        for (int i = random.nextInt(4); i > 0; i--) {
            out.append('\n').append("  ".repeat(random.nextInt(3))).append(one(PIECES).strip());
        }
        return out.append("\ny").toString();
    }

    private ObjectNode table(int depth) {
        int columns = 1 + random.nextInt(3);
        List<Object> rows = new ArrayList<>();
        int count = 2 + random.nextInt(2);
        for (int i = 0; i < count; i++) {
            List<Object> cells = new ArrayList<>();
            for (int c = 0; c < columns; c++) {
                List<Object> value = i > 0 && chance(0.2) ? content(depth) : List.of(inline("normal", true).toJson());
                ObjectNode cell = object("cell", "value", value);
                if (chance(0.1)) {
                    cell = cell.with("style", one(new String[] {"header", "strong", "asciidoc"}));
                }
                if (chance(0.1)) {
                    cell = cell.with(one(new String[] {"align", "background"}), "center");
                }
                cells.add(cell.toJson());
            }
            rows.add(object("row", "cells", cells).toJson());
        }
        return object("table", "headerRows", random.nextInt(2), "rows", rows);
    }
}
