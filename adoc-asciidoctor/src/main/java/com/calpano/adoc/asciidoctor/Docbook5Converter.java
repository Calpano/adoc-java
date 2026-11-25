package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** {@code converter/docbook5.rb}. AsciiMath is kept as it is written, as Asciidoctor does without its gem. */
final class Docbook5Converter implements Converter {

    private record ListTags(String list, String entry, String label, String term, String item) {}

    private static final Map<String, ListTags> DLIST_TAGS = Map.of(
            "qanda", new ListTags("qandaset", "qandaentry", "question", "simpara", "answer"),
            "glossary", new ListTags(null, "glossentry", null, "glossterm", "glossdef"));
    private static final ListTags VARIABLE_LIST = new ListTags("variablelist", "varlistentry", null, "term", "listitem");

    /** @param phrase whether a role goes on a {@code phrase} inside, rather than on the element */
    private record Tags(String open, String close, boolean phrase) {}

    private static final Map<String, Tags> QUOTE_TAGS = Map.of(
            "monospaced", new Tags("<literal>", "</literal>", false),
            "emphasis", new Tags("<emphasis>", "</emphasis>", true),
            "strong", new Tags("<emphasis role=\"strong\">", "</emphasis>", true),
            "double", new Tags("<quote role=\"double\">", "</quote>", true),
            "single", new Tags("<quote role=\"single\">", "</quote>", true),
            "mark", new Tags("<emphasis role=\"marked\">", "</emphasis>", false),
            "superscript", new Tags("<superscript>", "</superscript>", false),
            "subscript", new Tags("<subscript>", "</subscript>", false));
    private static final Tags PLAIN = new Tags("", "", true);
    private static final Pattern COPYRIGHT = Rx.rx("^(.+?)(?: ((?:\\d{4}-)?\\d{4}))?$");
    private static final Pattern IMAGE_MACRO = Rx.rx("^image::?(\\S|\\S.*?\\S)\\[(.+)?\\]$");

    private final boolean v20;

    Docbook5Converter(boolean v20) {
        this.v20 = v20;
    }

    @Override
    public String block(Block node) {
        return switch (node.context) {
            case "section" -> section((Section) node);
            case "admonition" -> "<" + node.attr("name", "") + common(node) + ">\n" + title(node) + enclosed(node) + "\n</"
                    + node.attr("name", "") + ">";
            case "audio", "toc" -> null;
            case "colist" -> colist((ListBlock) node);
            case "dlist" -> dlist((ListBlock) node);
            case "example" -> example(node);
            case "floating_title" -> "<bridgehead" + common(node) + " renderas=\"sect" + node.level + "\">" + node.title()
                    + "</bridgehead>";
            case "image" -> image(node);
            case "listing" -> listing(node);
            case "literal" -> literal(node);
            case "pass" -> node.content();
            case "stem" -> stem(node);
            case "olist" -> olist((ListBlock) node);
            case "open" -> open(node);
            case "page_break" -> "<simpara><?asciidoc-pagebreak?></simpara>";
            case "paragraph" -> node.hasTitle()
                    ? formal(node, node.content())
                    : "<simpara" + common(node) + ">" + node.content() + "</simpara>";
            case "preamble" -> node.document.doctype.equals("book")
                    ? "<preface" + common(node) + ">\n<title>" + orEmpty(node.title()) + "</title>\n" + node.content()
                            + "\n</preface>"
                    : node.content();
            case "quote" -> blockquote(node, () -> enclosed(node));
            case "sidebar" -> "<sidebar" + common(node) + ">\n" + title(node) + enclosed(node) + "\n</sidebar>";
            case "table" -> table((Table) node);
            case "thematic_break" -> "<simpara><?asciidoc-hr?></simpara>";
            case "ulist" -> ulist((ListBlock) node);
            case "verse" -> blockquote(node, () -> "<literallayout>" + node.content() + "</literallayout>");
            case "video" -> video(node);
            default -> throw new IllegalStateException(node.context);
        };
    }

    @Override
    public String inline(Inline node) {
        return switch (node.context) {
            case "quoted" -> quoted(node);
            case "anchor" -> anchor(node);
            case "break" -> node.text + "<?asciidoc-br?>";
            case "button" -> "<guibutton>" + node.text + "</guibutton>";
            case "callout" -> "<co" + common(node.id, null, null) + "/>";
            case "footnote" -> "xref".equals(node.type)
                    ? "<footnoteref linkend=\"" + node.target + "\"/>"
                    : "<footnote" + common(node.id, null, null) + "><simpara>" + node.text + "</simpara></footnote>";
            case "image" -> inlineImage(node);
            case "indexterm" -> indexterm(node);
            case "kbd" -> kbd(node);
            case "menu" -> menu(node);
            default -> throw new IllegalStateException(node.context);
        };
    }

    // ------------------------------------------------------------------ pieces

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }

    private static String common(String id, String role, String reftext) {
        String attrs = (id == null ? "" : " xml:id=\"" + id + "\"") + (role == null ? "" : " role=\"" + role + "\"");
        if (reftext == null) {
            return attrs;
        }
        String text = reftext;
        if (text.contains("<")) {
            text = Rx.XML_SANITIZE.matcher(text).replaceAll("");
            if (text.contains(" ")) {
                text = Str.strip(Str.squeeze(text, ' '));
            }
        }
        return attrs + " xreflabel=\"" + text.replace("\"", "&quot;") + "\"";
    }

    private static String common(Node node) {
        return common(node.id, node.role(), node.reftext());
    }

    private static String title(Block node) {
        return node.hasTitle() ? "<title>" + node.title() + "</title>\n" : "";
    }

    private static String enclosed(Block node) {
        return node.contentModel.equals("compound") ? node.content() : "<simpara>" + node.content() + "</simpara>";
    }

    private static String formal(Block node, String content) {
        return "<formalpara" + common(node) + ">\n<title>" + node.title() + "</title>\n<para>" + content
                + "</para>\n</formalpara>";
    }

    private static String figure(Block node, String content) {
        return node.hasTitle()
                ? "<figure" + common(node) + ">\n<title>" + node.title() + "</title>\n" + content + "\n</figure>"
                : "<informalfigure" + common(node) + ">\n" + content + "\n</informalfigure>";
    }

    private static String imageSize(Attrs attrs) {
        if (attrs.has("scaledwidth")) {
            return " width=\"" + attrs.str("scaledwidth", "") + "\"";
        }
        if (attrs.has("scale")) {
            return " scale=\"" + attrs.str("scale", "") + "\"";
        }
        return (attrs.has("width") ? " contentwidth=\"" + attrs.str("width", "") + "\"" : "")
                + (attrs.has("height") ? " contentdepth=\"" + attrs.str("height", "") + "\"" : "");
    }

    private String linked(Node node, String src, String content) {
        if (!node.hasAttr("link")) {
            return content;
        }
        String href = node.attr("link", "");
        return "<link xl:href=\"" + (!v20 && href.equals("self") ? src : href) + "\">" + content + "</link>";
    }

    // ------------------------------------------------------------------ documents

    private static String instruction(Document node, String name, String levels) {
        return "<?asciidoc-" + name
                + (node.hasAttr(levels) ? " maxdepth=\"" + node.attr(levels, "") + "\"" : "") + "?>";
    }

    @Override
    public String document(Document node) {
        List<String> result = new ArrayList<>();
        result.add("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        if (node.hasAttr("toc")) {
            result.add(instruction(node, "toc", "toclevels"));
        }
        if (node.hasAttr("sectnums")) {
            result.add(instruction(node, "numbered", "sectnumlevels"));
        }
        String lang = node.hasAttr("nolang") ? "" : " xml:lang=\"" + node.attr("lang", "en") + "\"";
        boolean manpage = node.doctype.equals("manpage");
        String root = manpage ? "article" : node.doctype;
        int rootAt = result.size();
        String id = node.id;
        Block rootAbstract = rootAbstract(node);
        if (!node.hasAttr("noheader")) {
            result.add(info(node, rootAbstract));
        }
        if (manpage) {
            refentry(node, result);
        }
        addUnlessEmpty(result, node.docinfo("header"));
        body(node, rootAbstract, result);
        addUnlessEmpty(result, node.docinfo("footer"));
        if (manpage) {
            result.add("</refentry>");
        }
        if (id == null) {
            // A reference to the top may just have given it one.
            id = node.id;
            node.id = null;
        }
        result.add(rootAt, "<" + root + " xmlns=\"http://docbook.org/ns/docbook\" xmlns:xl=\"http://www.w3.org/1999/xlink\""
                + " version=\"5.0\"" + lang + common(id, null, null) + ">");
        result.add("</" + root + ">");
        return String.join("\n", result);
    }

    private static void addUnlessEmpty(List<String> result, String text) {
        if (!text.isEmpty()) {
            result.add(text);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object list) {
        return list == null ? List.of() : (List<String>) list;
    }

    private static void refentry(Document node, List<String> result) {
        result.add("<refentry>");
        result.add("<refmeta>");
        if (node.hasAttr("mantitle")) {
            result.add("<refentrytitle>" + node.applyReftextSubs(node.attr("mantitle", "")) + "</refentrytitle>");
        }
        if (node.hasAttr("manvolnum")) {
            result.add("<manvolnum>" + node.attr("manvolnum", "") + "</manvolnum>");
        }
        result.add("<refmiscinfo class=\"source\">" + node.attr("mansource", "&#160;") + "</refmiscinfo>");
        result.add("<refmiscinfo class=\"manual\">" + node.attr("manmanual", "&#160;") + "</refmiscinfo>");
        result.add("</refmeta>");
        result.add("<refnamediv>");
        strings(node.attributes.get("mannames")).forEach(name -> result.add("<refname>" + name + "</refname>"));
        if (node.hasAttr("manpurpose")) {
            result.add("<refpurpose>" + node.attr("manpurpose", "") + "</refpurpose>");
        }
        result.add("</refnamediv>");
    }

    private static void body(Document node, Block rootAbstract, List<String> result) {
        Block removed = null;
        Block from = null;
        if (rootAbstract != null) {
            from = (Block) rootAbstract.parent;
            while (from != node && from.blocks.size() == 1) {
                from = (Block) from.parent;
            }
            removed = from.blocks.removeFirst();
        }
        if (!node.blocks.isEmpty()) {
            result.add(node.blocks.stream().map(Block::convert).filter(Objects::nonNull).collect(Collectors.joining("\n")));
        }
        if (removed != null) {
            ((Block) rootAbstract.parent).blocks.addFirst(rootAbstract);
        }
    }

    @Override
    public String embedded(Document node) {
        List<String> result = new ArrayList<>();
        body(node, rootAbstract(node), result);
        return String.join("\n", result);
    }

    /** The abstract at the start, which belongs to the information about the document. */
    private static Block rootAbstract(Document doc) {
        if (doc.blocks.isEmpty()) {
            return null;
        }
        Block first = doc.blocks.getFirst();
        if (first.context.equals("preamble")) {
            if (first.blocks.isEmpty()) {
                return null;
            }
            first = first.blocks.getFirst();
        } else if (first instanceof Section section) {
            if ("abstract".equals(section.sectname)) {
                return section;
            }
            if (!"preface".equals(section.sectname) || section.blocks.isEmpty()) {
                return null;
            }
            first = section.blocks.getFirst();
        }
        return "abstract".equals(first.style) && first.context.equals("open") ? first : null;
    }

    private String info(Document doc, Block rootAbstract) {
        List<String> result = new ArrayList<>();
        result.add("<info>");
        if (!doc.notitle()) {
            String title = doc.doctitle(false, true);
            String separator = doc.attr("title-separator", ":");
            int at = title == null || separator.isEmpty() ? -1 : title.lastIndexOf(separator + " ");
            result.add(at < 0
                    ? "<title>" + orEmpty(title) + "</title>"
                    : "<title>" + title.substring(0, at) + "</title>\n<subtitle>"
                            + title.substring(at + separator.length() + 1) + "</subtitle>");
        }
        String date = doc.hasAttr("revdate")
                ? doc.attr("revdate") : doc.hasAttr("reproducible") ? null : doc.attr("docdate");
        if (date != null) {
            result.add("<date>" + date + "</date>");
        }
        if (doc.hasAttr("copyright")) {
            Matcher m = Rx.match(COPYRIGHT, doc.attr("copyright"));
            result.add("<copyright>");
            result.add("<holder>" + (m == null ? "" : m.group(1)) + "</holder>");
            if (m != null && m.group(2) != null) {
                result.add("<year>" + m.group(2) + "</year>");
            }
            result.add("</copyright>");
        }
        if (doc.header != null) {
            headerInfo(doc, result);
        }
        if (rootAbstract != null) {
            rootAbstract.attributes.put("root-option", "");
            result.add(block(rootAbstract));
            rootAbstract.attributes.remove("root-option");
        }
        result.add("</info>");
        return String.join("\n", result);
    }

    private void headerInfo(Document doc, List<String> result) {
        List<Document.Author> authors = doc.authors();
        if (authors.size() > 1) {
            result.add("<authorgroup>");
            authors.forEach(author -> result.add(author(doc, author)));
            result.add("</authorgroup>");
        } else if (!authors.isEmpty()) {
            result.add(author(doc, authors.getFirst()));
            if (authors.getFirst().initials() != null) {
                result.add("<authorinitials>" + authors.getFirst().initials() + "</authorinitials>");
            }
        }
        if (doc.hasAttr("revdate") && (doc.hasAttr("revnumber") || doc.hasAttr("revremark"))) {
            result.add("<revhistory>\n<revision>");
            for (String[] part : new String[][] {
                {"revnumber", "revnumber"}, {"date", "revdate"}, {"authorinitials", "authorinitials"},
                {"revremark", "revremark"}
            }) {
                if (doc.hasAttr(part[1])) {
                    result.add("<" + part[0] + ">" + doc.attr(part[1], "") + "</" + part[0] + ">");
                }
            }
            result.add("</revision>\n</revhistory>");
        }
        if (doc.attr("back-cover-image") != null) {
            String front = cover(doc, "front");
            result.add(front == null ? "<cover role=\"front\"/>" : front);
            result.add(cover(doc, "back"));
        } else if (doc.attr("front-cover-image") != null) {
            result.add(cover(doc, "front"));
        }
        if (doc.hasAttr("orgname")) {
            result.add("<orgname>" + doc.attr("orgname", "") + "</orgname>");
        }
        if (!v20 && doc.attr("keywords") != null) {
            List<String> keywords = Str.split(doc.attr("keywords"), ",").stream()
                    .map(Str::strip).filter(keyword -> !keyword.isEmpty()).toList();
            if (!keywords.isEmpty()) {
                result.add("<keywordset>");
                keywords.forEach(keyword -> result.add("<keyword>" + keyword + "</keyword>"));
                result.add("</keywordset>");
            }
        }
        addUnlessEmpty(result, doc.docinfo("head"));
    }

    private static String author(Document doc, Document.Author author) {
        List<String> result = new ArrayList<>();
        result.add("<author>");
        result.add("<personname>");
        if (author.firstname() != null) {
            result.add("<firstname>" + doc.subReplacements(author.firstname()) + "</firstname>");
        }
        if (author.middlename() != null) {
            result.add("<othername>" + doc.subReplacements(author.middlename()) + "</othername>");
        }
        if (author.lastname() != null) {
            result.add("<surname>" + doc.subReplacements(author.lastname()) + "</surname>");
        }
        result.add("</personname>");
        if (author.email() != null) {
            result.add("<email>" + author.email() + "</email>");
        }
        result.add("</author>");
        return String.join("\n", result);
    }

    private static String cover(Document doc, String face) {
        String image = doc.attr(face + "-cover-image");
        if (image == null) {
            return null;
        }
        String size = "";
        Matcher m = image.contains(":") ? Rx.match(IMAGE_MACRO, image) : null;
        if (m != null) {
            image = doc.imageUri(m.group(1), "imagesdir");
            if (m.group(2) != null) {
                size = imageSize(new AttributeList(m.group(2), null, doc.v20).parse(List.of("alt", "width", "height")));
            }
        }
        return "<cover role=\"" + face + "\">\n<mediaobject>\n<imageobject>\n<imagedata fileref=\"" + image + "\"" + size
                + "/>\n</imageobject>\n</mediaobject>\n</cover>";
    }

    private static String section(Section node) {
        String tag = node.sectname;
        if (node.document.doctype.equals("manpage")) {
            tag = "section".equals(tag) ? "refsection" : "synopsis".equals(tag) ? "refsynopsisdiv" : tag;
        }
        String title = node.special && (node.option("notitle") || node.option("untitled"))
                ? "" : "<title>" + node.title() + "</title>\n";
        return "<" + tag + common(node) + ">\n" + title + node.content() + "\n</" + tag + ">";
    }

    // ------------------------------------------------------------------ blocks

    private static void addTitle(Block node, List<String> result) {
        if (node.hasTitle()) {
            result.add("<title>" + node.title() + "</title>");
        }
    }

    private static String colist(ListBlock node) {
        List<String> result = new ArrayList<>();
        result.add("<calloutlist" + common(node) + ">");
        addTitle(node, result);
        for (ListBlock.Item item : node.items) {
            result.add("<callout arearefs=\"" + item.attr("coids", "") + "\">");
            result.add("<para>" + item.text() + "</para>");
            addContent(item, result);
            result.add("</callout>");
        }
        result.add("</calloutlist>");
        return String.join("\n", result);
    }

    private static void addContent(Block item, List<String> result) {
        if (!item.blocks.isEmpty()) {
            result.add(item.content());
        }
    }

    private static void addDescription(ListBlock.Item description, List<String> result) {
        if (description != null) {
            if (description.hasText()) {
                result.add("<simpara>" + description.text() + "</simpara>");
            }
            addContent(description, result);
        }
    }

    private static String dlist(ListBlock node) {
        List<String> result = new ArrayList<>();
        if ("horizontal".equals(node.style)) {
            String tag = node.hasTitle() ? "table" : "informaltable";
            result.add("<" + tag + common(node) + " tabstyle=\"horizontal\" frame=\"none\" colsep=\"0\" rowsep=\"0\">\n"
                    + title(node) + "<tgroup cols=\"2\">\n<colspec colwidth=\"" + node.attr("labelwidth", "15")
                    + "*\"/>\n<colspec colwidth=\"" + node.attr("itemwidth", "85") + "*\"/>\n<tbody valign=\"top\">");
            for (ListBlock.Pair pair : node.pairs) {
                result.add("<row>\n<entry>");
                pair.terms.forEach(term -> result.add("<simpara>" + term.text() + "</simpara>"));
                result.add("</entry>\n<entry>");
                addDescription(pair.description, result);
                result.add("</entry>\n</row>");
            }
            result.add("</tbody>\n</tgroup>\n</" + tag + ">");
            return String.join("\n", result);
        }
        ListTags tags = node.style == null ? VARIABLE_LIST : DLIST_TAGS.getOrDefault(node.style, VARIABLE_LIST);
        if (tags.list() != null) {
            result.add("<" + tags.list() + common(node) + ">");
            addTitle(node, result);
        }
        for (ListBlock.Pair pair : node.pairs) {
            result.add("<" + tags.entry() + ">");
            if (tags.label() != null) {
                result.add("<" + tags.label() + ">");
            }
            pair.terms.forEach(term -> result.add("<" + tags.term() + ">" + term.text() + "</" + tags.term() + ">"));
            if (tags.label() != null) {
                result.add("</" + tags.label() + ">");
            }
            result.add("<" + tags.item() + ">");
            addDescription(pair.description, result);
            result.add("</" + tags.item() + ">");
            result.add("</" + tags.entry() + ">");
        }
        if (tags.list() != null) {
            result.add("</" + tags.list() + ">");
        }
        return String.join("\n", result);
    }

    private static String example(Block node) {
        return node.hasTitle()
                ? "<example" + common(node) + ">\n<title>" + node.title() + "</title>\n" + enclosed(node) + "\n</example>"
                : "<informalexample" + common(node) + ">\n" + enclosed(node) + "\n</informalexample>";
    }

    private String image(Block node) {
        String align = node.hasAttr("align") ? " align=\"" + node.attr("align", "") + "\"" : "";
        String src = node.imageUri(node.attr("target", ""), "imagesdir");
        String media = "<mediaobject>\n<imageobject>\n<imagedata fileref=\"" + src + "\"" + imageSize(node.attributes) + align
                + "/>\n</imageobject>\n<textobject><phrase>" + node.alt() + "</phrase></textobject>\n</mediaobject>";
        return figure(node, v20 ? media : linked(node, src, media));
    }

    private String listing(Block node) {
        boolean informal = !node.hasTitle();
        String common = common(node);
        String own = informal ? common : "";
        String content;
        if ("source".equals(node.style)) {
            String numbering = v20 ? node.hasAttr("linenums") ? "yes" : null : node.option("linenums") ? "yes" : null;
            numbering = numbering == null
                    ? " linenumbering=\"unnumbered\""
                    : " linenumbering=\"numbered\"" + (node.hasAttr("start")
                            ? " startinglinenumber=\"" + Str.toInt(node.attr("start")) + "\"" : "");
            content = node.hasAttr("language")
                    ? "<programlisting" + own + " language=\"" + node.attr("language", "") + "\"" + numbering + ">"
                            + node.content() + "</programlisting>"
                    : "<screen" + own + numbering + ">" + node.content() + "</screen>";
        } else {
            content = "<screen" + own + ">" + node.content() + "</screen>";
        }
        return informal
                ? content
                : "<formalpara" + common + ">\n<title>" + node.title() + "</title>\n<para>\n" + content
                        + "\n</para>\n</formalpara>";
    }

    private static String literal(Block node) {
        return node.hasTitle()
                ? "<formalpara" + common(node) + ">\n<title>" + node.title()
                        + "</title>\n<para>\n<literallayout class=\"monospaced\">" + node.content()
                        + "</literallayout>\n</para>\n</formalpara>"
                : "<literallayout" + common(node) + " class=\"monospaced\">" + node.content() + "</literallayout>";
    }

    private static String stem(Block node) {
        List<String> subs = node.subs;
        List<String> without = new ArrayList<>(subs);
        without.remove("specialcharacters");
        node.subs = without;
        String equation = node.content();
        node.subs = subs;
        String math = "<mathphrase><![CDATA[" + equation + "]]></mathphrase>";
        if (!"asciimath".equals(node.style)) {
            math = "<alt><![CDATA[" + equation + "]]></alt>\n" + math;
        }
        return node.hasTitle()
                ? "<equation" + common(node) + ">\n<title>" + node.title() + "</title>\n" + math + "\n</equation>"
                : "<informalequation" + common(node) + ">\n" + math + "\n</informalequation>";
    }

    private static String olist(ListBlock node) {
        List<String> result = new ArrayList<>();
        result.add("<orderedlist" + common(node) + (node.style == null ? "" : " numeration=\"" + node.style + "\"")
                + (node.hasAttr("start") ? " startingnumber=\"" + node.attr("start", "") + "\"" : "") + ">");
        addTitle(node, result);
        for (ListBlock.Item item : node.items) {
            result.add("<listitem" + common(item.id, item.role(), null) + ">");
            result.add("<simpara>" + item.text() + "</simpara>");
            addContent(item, result);
            result.add("</listitem>");
        }
        result.add("</orderedlist>");
        return String.join("\n", result);
    }

    private static String open(Block node) {
        Block parent = (Block) node.parent;
        if ("abstract".equals(node.style)) {
            if (parent == node.document && node.document.doctype.equals("book")) {
                node.document.log.warn("abstract block cannot be used in a document without a doctitle when doctype is "
                        + "book. Excluding block content.");
                return "";
            }
            String result = "<abstract>\n" + title(node) + enclosed(node) + "\n</abstract>";
            boolean inIntro = parent.context.equals("open")
                    ? "partintro".equals(parent.style)
                    : parent instanceof Section section && "partintro".equals(section.sectname);
            return !node.option("root") && inIntro && node == parent.blocks.getFirst()
                    ? "<info>\n" + result + "\n</info>" : result;
        }
        if ("partintro".equals(node.style)) {
            if (node.level == 0 && parent.context.equals("section") && node.document.doctype.equals("book")) {
                return "<partintro" + common(node) + ">\n" + title(node) + enclosed(node) + "\n</partintro>";
            }
            node.document.log.error("partintro block can only be used when doctype is book and must be a child of a book "
                    + "part. Excluding block content.");
            return "";
        }
        boolean compound = node.contentModel.equals("compound");
        String common = common(node.id, node.role(), node.id == null ? null : node.reftext());
        if (node.hasTitle()) {
            String space = compound ? "\n" : "";
            return "<formalpara" + common + ">\n<title>" + node.title() + "</title>\n<para>" + space + node.content() + space
                    + "</para>\n</formalpara>";
        }
        if (node.id == null && node.role() == null) {
            return enclosed(node);
        }
        return compound
                ? "<para" + common + ">\n" + node.content() + "\n</para>"
                : "<simpara" + common + ">" + node.content() + "</simpara>";
    }

    private static String blockquote(Block node, Supplier<String> content) {
        String tag = node.role() != null && List.of(node.role().split(" ")).contains("epigraph") ? "epigraph" : "blockquote";
        List<String> result = new ArrayList<>();
        result.add("<" + tag + common(node) + ">");
        addTitle(node, result);
        if (node.hasAttr("attribution") || node.hasAttr("citetitle")) {
            result.add("<attribution>");
            if (node.hasAttr("attribution")) {
                result.add(node.attr("attribution", ""));
            }
            if (node.hasAttr("citetitle")) {
                result.add("<citetitle>" + node.attr("citetitle", "") + "</citetitle>");
            }
            result.add("</attribution>");
        }
        result.add(content.get());
        result.add("</" + tag + ">");
        return String.join("\n", result);
    }

    private static String table(Table node) {
        List<String> result = new ArrayList<>();
        String frame = node.attr("frame", "all", "table-frame");
        String grid = node.attr("grid", null, "table-grid");
        boolean landscape = "landscape".equals(node.attr("orientation", null, "table-orientation"));
        String tag = node.hasTitle() ? "table" : "informaltable";
        result.add("<" + tag + common(node) + (node.option("pgwide") ? " pgwide=\"1\"" : "") + " frame=\""
                + (frame.equals("ends") ? "topbot" : frame) + "\" rowsep=\""
                + ("none".equals(grid) || "cols".equals(grid) ? 0 : 1) + "\" colsep=\""
                + ("none".equals(grid) || "rows".equals(grid) ? 0 : 1) + "\"" + (landscape ? " orient=\"land\"" : "") + ">");
        if (node.option("unbreakable")) {
            result.add("<?dbfo keep-together=\"always\"?>");
        } else if (node.option("breakable")) {
            result.add("<?dbfo keep-together=\"auto\"?>");
        }
        addTitle(node, result);
        String widthKey = "colpcwidth";
        if (node.attr("width") != null) {
            for (String name : List.of("dbhtml", "dbfo", "dblatex")) {
                result.add("<?" + name + " table-width=\"" + node.attr("width") + "\"?>");
            }
            widthKey = "colabswidth";
        }
        result.add("<tgroup cols=\"" + node.attr("colcount", "") + "\">");
        for (Table.Column column : node.columns) {
            result.add("<colspec colname=\"col_" + column.attr("colnumber") + "\" colwidth=\"" + column.attr(widthKey, "")
                    + "*\"/>");
        }
        node.sectionsOfRows().forEach((name, rows) -> {
            if (!rows.isEmpty()) {
                result.add("<t" + name + ">");
                for (List<Table.Cell> row : rows) {
                    result.add("<row>");
                    row.forEach(cell -> result.add(cell(cell, name.equals("head"))));
                    result.add("</row>");
                }
                result.add("</t" + name + ">");
            }
        });
        result.add("</tgroup>");
        result.add("</" + tag + ">");
        if (node.body.isEmpty()) {
            node.document.log.warn("tables must have at least one body row");
        }
        return String.join("\n", result);
    }

    private static String cell(Table.Cell cell, boolean head) {
        int column = Str.toInt(((Table.Column) cell.parent).attributes.get("colnumber"));
        String start = "<entry align=\"" + cell.attr("halign", "") + "\" valign=\"" + cell.attr("valign", "") + "\""
                + (cell.colspan == null
                        ? "" : " namest=\"col_" + column + "\" nameend=\"col_" + (column + cell.colspan - 1) + "\"")
                + (cell.rowspan == null ? "" : " morerows=\"" + (cell.rowspan - 1) + "\"") + ">";
        String content;
        if (head) {
            content = cell.text();
        } else if ("asciidoc".equals(cell.style)) {
            content = cell.nestedContent();
        } else if ("literal".equals(cell.style)) {
            content = "<literallayout class=\"monospaced\">" + cell.text() + "</literallayout>";
        } else {
            boolean strong = "header".equals(cell.style);
            String open = strong ? "<simpara><emphasis role=\"strong\">" : "<simpara>";
            String close = strong ? "</emphasis></simpara>" : "</simpara>";
            List<String> paragraphs = cell.paragraphs();
            content = paragraphs.isEmpty() ? "" : open + String.join(close + open, paragraphs) + close;
        }
        Document doc = cell.document;
        return start + content + (doc.hasAttr("cellbgcolor")
                ? "<?dbfo bgcolor=\"" + doc.attr("cellbgcolor", "") + "\"?></entry>" : "</entry>");
    }

    private static String ulist(ListBlock node) {
        List<String> result = new ArrayList<>();
        if ("bibliography".equals(node.style)) {
            result.add("<bibliodiv" + common(node) + ">");
            addTitle(node, result);
            for (ListBlock.Item item : node.items) {
                result.add("<bibliomixed>");
                result.add("<bibliomisc>" + item.text() + "</bibliomisc>");
                addContent(item, result);
                result.add("</bibliomixed>");
            }
            result.add("</bibliodiv>");
            return String.join("\n", result);
        }
        boolean checklist = node.option("checklist");
        String mark = checklist ? "none" : node.style;
        result.add("<itemizedlist" + common(node) + (mark == null ? "" : " mark=\"" + mark + "\"") + ">");
        addTitle(node, result);
        for (ListBlock.Item item : node.items) {
            String box = checklist && item.hasAttr("checkbox") ? item.hasAttr("checked") ? "&#10003; " : "&#10063; " : "";
            result.add("<listitem" + common(item.id, item.role(), null) + ">");
            result.add("<simpara>" + box + item.text() + "</simpara>");
            addContent(item, result);
            result.add("</listitem>");
        }
        result.add("</itemizedlist>");
        return String.join("\n", result);
    }

    private String video(Block node) {
        String poster = node.attr("poster");
        if (v20 || Arrays.asList("vimeo", "youtube", "wistia").contains(poster)) {
            return null;
        }
        String start = node.attr("start");
        String end = node.attr("end");
        String time = start == null && end == null ? "" : "#t=" + orEmpty(start) + (end == null ? "" : "," + end);
        String size = imageSize(node.attributes) + (node.hasAttr("align") ? " align=\"" + node.attr("align", "") + "\"" : "");
        return figure(node, "<mediaobject>\n<videoobject>\n<videodata fileref=\"" + node.mediaUri(node.attr("target", "")) + time
                + "\"" + size + "/>\n</videoobject>"
                + (Str.empty(poster)
                        ? "" : "\n<imageobject>\n<imagedata fileref=\"" + node.mediaUri(poster) + "\"" + size
                                + "/>\n</imageobject>")
                + "\n</mediaobject>");
    }

    // ------------------------------------------------------------------ inlines

    private static String anchor(Inline node) {
        switch (node.type) {
            case "ref" -> {
                String reftext = node.reftext();
                return "<anchor" + common(node.id, null, reftext == null ? "[" + node.id + "]" : reftext) + "/>";
            }
            case "xref" -> {
                String path = node.attr("path");
                if (path != null) {
                    return "<link xl:href=\"" + node.target + "\">" + (node.text == null ? path : node.text) + "</link>";
                }
                String linkend = node.attr("refid");
                if (Str.empty(linkend)) {
                    Document root = node.document;
                    while (root.isNested()) {
                        root = root.parentDocument;
                    }
                    if (root.id == null) {
                        root.id = "__" + root.doctype + "-root__";
                    }
                    linkend = root.id;
                }
                return node.text == null
                        ? "<xref linkend=\"" + linkend + "\"/>"
                        : "<link linkend=\"" + linkend + "\">" + node.text + "</link>";
            }
            case "bibref" -> {
                String reftext = node.reftext();
                String text = "[" + (reftext == null ? node.id : reftext) + "]";
                return "<anchor" + common(node.id, null, text) + "/>" + text;
            }
            default -> {
                return "<link xl:href=\"" + node.target + "\">" + node.text + "</link>";
            }
        }
    }

    private String inlineImage(Inline node) {
        boolean icon = "icon".equals(node.type);
        String src = icon ? node.iconUri(node.target) : node.imageUri(node.target, "imagesdir");
        String image = "<inlinemediaobject" + common(v20 ? null : node.id, node.role(), null)
                + ">\n<imageobject>\n<imagedata fileref=\"" + src + "\"" + imageSize(node.attributes)
                + "/>\n</imageobject>\n<textobject><phrase>" + node.alt() + "</phrase></textobject>\n</inlinemediaobject>";
        return icon ? image : linked(node, src, image);
    }

    private static String indexterm(Inline node) {
        String related = "";
        if (node.attr("see") != null) {
            related = "\n<see>" + node.attr("see") + "</see>";
        } else if (node.attributes.get("see-also") != null) {
            related = strings(node.attributes.get("see-also")).stream()
                    .map(also -> "\n<seealso>" + also + "</seealso>").collect(Collectors.joining());
        }
        if ("visible".equals(node.type)) {
            return term(List.of(node.text), related) + node.text;
        }
        List<String> terms = strings(node.attributes.get("terms"));
        List<String> first = terms.subList(0, Math.min(3, terms.size()));
        StringBuilder result = new StringBuilder(term(first.isEmpty() ? List.of("") : first, related));
        if (node.document.option("indexterm-promotion")) {
            for (int i = 1; i < first.size(); i++) {
                result.append('\n').append(term(first.subList(i, first.size()), ""));
            }
        }
        return result.toString();
    }

    private static String term(List<String> terms, String related) {
        StringBuilder out = new StringBuilder("<indexterm>\n");
        List<String> tags = List.of("primary", "secondary", "tertiary");
        for (int i = 0; i < terms.size(); i++) {
            out.append('<').append(tags.get(i)).append('>').append(orEmpty(terms.get(i))).append("</").append(tags.get(i)).append('>');
        }
        return out.append(related).append("\n</indexterm>").toString();
    }

    private static String kbd(Inline node) {
        List<String> keys = strings(node.attributes.get("keys"));
        return keys.size() == 1
                ? "<keycap>" + keys.getFirst() + "</keycap>"
                : "<keycombo><keycap>" + String.join("</keycap><keycap>", keys) + "</keycap></keycombo>";
    }

    private static String menu(Inline node) {
        String menu = "<guimenu>" + node.attr("menu", "") + "</guimenu>";
        String item = node.attr("menuitem");
        List<String> submenus = strings(node.attributes.get("submenus"));
        if (submenus.isEmpty() && item == null) {
            return menu;
        }
        return "<menuchoice>" + menu + " "
                + submenus.stream().map(sub -> "<guisubmenu>" + sub + "</guisubmenu> ").collect(Collectors.joining())
                + "<guimenuitem>" + orEmpty(item) + "</guimenuitem></menuchoice>";
    }

    private String quoted(Inline node) {
        if ("asciimath".equals(node.type)) {
            return "<inlineequation><mathphrase><![CDATA[" + node.text + "]]></mathphrase></inlineequation>";
        }
        if ("latexmath".equals(node.type)) {
            return "<inlineequation><alt><![CDATA[" + node.text + "]]></alt><mathphrase><![CDATA[" + node.text
                    + "]]></mathphrase></inlineequation>";
        }
        Tags tags = QUOTE_TAGS.getOrDefault(node.type, PLAIN);
        String open = v20 && tags.open().startsWith("<quote") ? "<quote>" : tags.open();
        String text = node.role() == null
                ? open + node.text + tags.close()
                : tags.phrase()
                        ? open + "<phrase role=\"" + node.role() + "\">" + node.text + "</phrase>" + tags.close()
                        : Str.chop(open) + " role=\"" + node.role() + "\">" + node.text + tags.close();
        return node.id == null ? text : "<anchor" + common(node.id, null, null) + "/>" + text;
    }
}
