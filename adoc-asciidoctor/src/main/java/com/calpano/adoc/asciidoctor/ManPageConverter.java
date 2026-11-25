package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** {@code converter/manpage.rb}: man pages, for groff. */
final class ManPageConverter implements Converter {

    private enum Space {
        PRESERVE,
        NORMALIZE,
        COLLAPSE
    }

    /** Marks what is troff already, until {@link #manify} has dealt with the rest. */
    private static final String ESC = "\u001b";

    private static final String ESC_BS = ESC + "\\";
    private static final String ESC_FS = ESC + ".";
    private static final Pattern LITERAL_BACKSLASH = Rx.rx("\\A\\\\|(" + ESC + ")?\\\\");
    private static final Pattern LEADING_PERIOD = Rx.rx("^\\.");
    private static final Pattern ESCAPED_MACRO = Rx.rx("^(?:" + ESC + "\\\\c\\n)?" + ESC
            + "\\.((?:URL|MTO) \".*?\" \".*?\" )( |[^\\s]*)(.*?)(?: *" + ESC + "\\\\c)?$");
    private static final Pattern MALFORMED_MACRO = Rx.rx("(" + ESC + "\\\\c) (" + ESC + "\\.(?:URL|MTO) )");
    private static final Pattern MOCK_MACRO = Rx.rx("</?(" + ESC + "\\\\[^>]+)>");
    private static final Pattern EM_DASH = Rx.rx("&#8212;(?:&#8203;)?");
    private static final Pattern ELLIPSIS = Rx.rx("&#8230;(?:&#8203;)?");
    private static final Pattern WRAPPED_INDENT = Rx.rx("[ \\t]*\\n[ \\t]*");
    private static final Pattern XML_MARKUP = Rx.rx("&#?[a-z\\d]+;|<");
    private static final Pattern PCDATA = Rx.rx(
            "(&#?[a-z\\d]+;|<" + ESC + "\\\\f\\(CR.*?</" + ESC + "\\\\fP>|<[^>]+>)|([^&<]+)");
    private static final Pattern SPACES = Rx.rx("  +");
    private static final Map<String, String> MATH = Map.of("asciimath", "\\$", "latexmath", "\\[");

    private final boolean v20;
    private boolean resolvingXref;

    ManPageConverter(boolean v20) {
        this.v20 = v20;
    }

    @Override
    public String block(Block node) {
        return switch (node.context) {
            case "section" -> section((Section) node);
            case "admonition" -> ".if n .sp\n.RS 4\n.it 1 an-trap\n.nr an-no-space-flag 1\n.nr an-break-flag 1\n.br\n.ps +1\n.B "
                    + node.attr("textlabel", "")
                    + (node.hasTitle() ? "\\fP: " + manify(node.title()) : "")
                    + "\n.ps -1\n.br\n" + enclosed(node) + "\n.sp .5v\n.RE";
            case "colist" -> colist((ListBlock) node);
            case "dlist" -> dlist((ListBlock) node);
            case "example" -> headOr(node, Block::captionedTitle) + "\n.RS 4\n" + enclosed(node) + "\n.RE";
            case "sidebar" -> headOr(node, Block::title) + "\n.RS 4\n" + enclosed(node) + "\n.RE";
            case "floating_title" -> ".SS \"" + manify(node.title()) + "\"";
            case "image" -> headOr(node, Block::captionedTitle) + "\n[" + manify(node.alt()) + "]";
            case "listing" -> head(node, Block::captionedTitle) + verbatim(node);
            case "literal" -> head(node, Block::title) + verbatim(node);
            case "olist" -> list((ListBlock) node, true);
            case "ulist" -> list((ListBlock) node, false);
            case "open" -> "abstract".equals(node.style) || "partintro".equals(node.style)
                    ? enclosed(node) : node.content();
            case "page_break" -> ".bp";
            case "paragraph" -> headOr(node, Block::title) + "\n" + manify(node.content(), Space.NORMALIZE);
            case "pass", "preamble" -> node.content();
            case "quote" -> quote(node);
            case "stem" -> stem(node);
            case "table" -> table((Table) node);
            case "thematic_break" -> ".sp\n.ce\n\\l'\\n(.lu*25u/100u\\(ap'";
            case "toc" -> null;
            case "verse" -> verse(node);
            case "video" -> headOr(node, Block::title) + "\n<" + node.mediaUri(node.attr("target", ""))
                    + (node.hasAttr("start") ? "&start=" + node.attr("start", "") : "")
                    + (node.hasAttr("end") ? "&end=" + node.attr("end", "") : "") + "> (video)";
            default -> {
                node.document.log.warn("missing convert handler for " + node.context
                        + " node in manpage backend (Asciidoctor::Converter::ManPageConverter)");
                yield null;
            }
        };
    }

    @Override
    public String inline(Inline node) {
        return switch (node.context) {
            case "quoted" -> quoted(node);
            case "anchor" -> anchor(node);
            case "break" -> node.text + "\n" + ESC_FS + "br";
            case "button" -> "<" + ESC_BS + "fB>[" + ESC_BS + "0" + node.text + ESC_BS + "0]</" + ESC_BS + "fP>";
            case "callout" -> "<" + ESC_BS + "fB>(" + node.text + ")<" + ESC_BS + "fP>";
            case "footnote" -> node.attr("index") != null
                    ? "[" + node.attr("index") + "]" : "xref".equals(node.type) ? "[" + node.text + "]" : null;
            case "image" -> "[" + node.alt() + "]" + (node.hasAttr("link") ? " <" + node.attr("link", "") + ">" : "");
            case "indexterm" -> "visible".equals(node.type) ? node.text : "";
            case "kbd" -> "<" + ESC_BS + "f(CR>" + String.join(ESC_BS + "0+" + ESC_BS + "0", strings(node.attributes.get("keys")))
                    + "</" + ESC_BS + "fP>";
            case "menu" -> menu(node);
            default -> throw new IllegalStateException(node.context);
        };
    }

    // ------------------------------------------------------------------ text

    private static String manify(String text) {
        return manify(text, Space.COLLAPSE);
    }

    /** Text for troff. A text must go through this once only. */
    private static String manify(String text, Space space) {
        String str = switch (space) {
            case PRESERVE -> {
                String spaced = text.replace("\t", "        ");
                yield Rx.gsub(SPACES, spaced, m -> m.start() == 0 || spaced.charAt(m.start() - 1) == '\n'
                        ? m.group() : ESC_BS + "&" + m.group());
            }
            case NORMALIZE -> WRAPPED_INDENT.matcher(text).replaceAll("\n");
            case COLLAPSE -> collapse(text);
        };
        str = Rx.gsub(LITERAL_BACKSLASH, str, m -> m.group(1) != null ? m.group() : "\\(rs");
        str = ELLIPSIS.matcher(str).replaceAll(Matcher.quoteReplacement(".\\|.\\|."));
        str = LEADING_PERIOD.matcher(str).replaceAll(Matcher.quoteReplacement("\\&."));
        str = Rx.gsub(ESCAPED_MACRO, str, m -> {
            String rest = Str.lstrip(m.group(3));
            return rest.isEmpty()
                    ? "." + m.group(1) + "\"" + m.group(2) + "\""
                    : "." + m.group(1) + "\"" + Str.rstrip(m.group(2)) + "\"\n" + rest;
        });
        str = str.replace("-", "\\-")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&#43;", "+")
                .replace("&#160;", "\\~")
                .replace("&#169;", "\\(co")
                .replace("&#174;", "\\(rg")
                .replace("&#8482;", "\\(tm")
                .replace("&#176;", "\\(de")
                .replace("&#8201;", " ")
                .replace("&#8211;", "\\(en");
        str = EM_DASH.matcher(str).replaceAll(Matcher.quoteReplacement("\\(em"));
        str = str.replace("&#8216;", "\\(oq")
                .replace("&#8217;", "\\(cq")
                .replace("&#8220;", "\\(lq")
                .replace("&#8221;", "\\(rq")
                .replace("&#8592;", "\\(<-")
                .replace("&#8594;", "\\(->")
                .replace("&#8656;", "\\(lA")
                .replace("&#8658;", "\\(rA")
                .replace("&#8203;", "\\:")
                .replace("&amp;", "&")
                .replace("'", "\\*(Aq");
        str = MOCK_MACRO.matcher(str).replaceAll("$1");
        return Str.rstrip(str.replace(ESC_BS, "\\").replace(ESC_FS, "."));
    }

    /** Ruby's {@code tr_s}: every run of whitespace is a space. */
    private static String collapse(String text) {
        return text.replaceAll("[\\n\\t ]+", " ");
    }

    private static String uppercase(String text) {
        return Rx.matches(XML_MARKUP, text)
                ? Rx.gsub(PCDATA, text, m -> m.group(2) != null ? m.group(2).toUpperCase(Locale.ROOT) : m.group(1))
                : text.toUpperCase(Locale.ROOT);
    }

    private static String head(Block node, Function<Block, String> title) {
        return node.hasTitle() ? ".sp\n.B " + manify(title.apply(node)) + "\n.br\n" : "";
    }

    private static String headOr(Block node, Function<Block, String> title) {
        return node.hasTitle() ? ".sp\n.B " + manify(title.apply(node)) + "\n.br" : ".sp";
    }

    private static String enclosed(Block node) {
        return node.contentModel.equals("compound")
                ? node.content()
                : ".sp\n" + manify(node.content(), Space.NORMALIZE);
    }

    private static String verbatim(Block node) {
        return ".sp\n.if n .RS 4\n.nf\n.fam C\n" + manify(node.content(), Space.PRESERVE) + "\n.fam\n.fi\n.if n .RE";
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object list) {
        return list == null ? List.of() : (List<String>) list;
    }

    // ------------------------------------------------------------------ documents

    @Override
    public String document(Document node) {
        if (!node.hasAttr("mantitle")) {
            throw new IllegalStateException("doctype must be set to manpage when using manpage backend");
        }
        String title = Rx.INVALID_SECTION_ID_CHARS.matcher(node.attr("mantitle", "")).replaceAll("");
        String volume = node.attr("manvolnum", "1");
        String name = node.attr("manname", title);
        String manual = node.attr("manmanual");
        String source = node.attr("mansource");
        String date = node.hasAttr("reproducible") ? null : node.attr("docdate");
        String none = "\\ \\&";
        List<String> result = new ArrayList<>();
        result.add("'\\\" t\n.\\\"     Title: " + title + "\n.\\\"    Author: "
                + (node.hasAttr("authors") ? node.attr("authors", "") : "[see the \"AUTHOR(S)\" section]")
                + "\n.\\\" Generator: Asciidoctor " + node.attr("asciidoctor-version"));
        if (date != null) {
            result.add(".\\\"      Date: " + date);
        }
        result.add(".\\\"    Manual: " + (manual == null ? none : collapse(manual)) + "\n.\\\"    Source: "
                + (source == null ? none : collapse(source)) + "\n.\\\"  Language: English\n.\\\"");
        result.add(".TH \"" + manify(name.toUpperCase(Locale.ROOT)) + "\" \"" + volume + "\" \""
                + (date == null ? "" : date) + "\" \"" + (source == null ? none : manify(source)) + "\" \""
                + (manual == null ? none : manify(manual)) + "\"");
        result.add("""
                .ie \\n(.g .ds Aq \\(aq
                .el       .ds Aq '
                .ss \\n[.ss] 0
                .nh
                .ad l
                .de URL
                \\fI\\\\$2\\fP <\\\\$1>\\\\$3
                ..
                .als MTO URL
                .if \\n[.g] \\{\\
                .  mso www.tmac
                .  am URL
                .    ad l
                .  .
                .  am MTO
                .    ad l
                .  .
                .  LINKSTYLE\s""" + node.attr("man-linkstyle", "blue R < >") + "\n.\\}");
        if (!node.hasAttr("noheader") && node.hasAttr("manpurpose")) {
            Object names = node.attributes.get("mannames");
            result.add(".SH \"" + node.attr("manname-title", "NAME").toUpperCase(Locale.ROOT) + "\"\n"
                    + (names == null ? List.of(name) : strings(names)).stream()
                            .map(one -> manify(one).replace("\\-", "-")).collect(Collectors.joining(", "))
                    + " \\- " + manify(node.attr("manpurpose", ""), Space.NORMALIZE));
        }
        result.add(node.content());
        footnotes(node, result);
        List<Document.Author> authors = node.authors();
        if (!authors.isEmpty()) {
            result.add(".SH \"AUTHOR" + (authors.size() > 1 ? "S" : "") + "\"");
            authors.forEach(author -> result.add(".sp\n" + author.name()));
        }
        return String.join("\n", result);
    }

    @Override
    public String embedded(Document node) {
        List<String> result = new ArrayList<>();
        result.add(node.content());
        footnotes(node, result);
        return String.join("\n", result);
    }

    private static void footnotes(Document node, List<String> result) {
        if (node.catalog.footnotes.isEmpty() || node.hasAttr("nofootnotes")) {
            return;
        }
        result.add(".SH \"NOTES\"");
        for (Document.Footnote note : node.catalog.footnotes) {
            result.add(".IP [" + note.index() + "]");
            result.add(note.text().contains(ESC + "\\c " + ESC + ".")
                    ? Str.chomp(manify(MALFORMED_MACRO.matcher(note.text()).replaceAll("$1\n$2") + " ", Space.NORMALIZE), " ")
                    : manify(note.text(), Space.NORMALIZE));
        }
    }

    private static String section(Section node) {
        return (node.level > 1
                        ? ".SS \"" + manify(node.captionedTitle())
                        : ".SH \"" + manify(uppercase(node.title())))
                + "\"\n" + node.content();
    }

    // ------------------------------------------------------------------ blocks

    private static String colist(ListBlock node) {
        List<String> result = new ArrayList<>();
        if (node.hasTitle()) {
            result.add(headOr(node, Block::title));
        }
        result.add(".TS\ntab(:);\nr lw(\\n(.lu*75u/100u).");
        int num = 0;
        for (ListBlock.Item item : node.items) {
            result.add("\\fB(" + ++num + ")\\fP\\h'-2n':T{");
            result.add(manify(item.text(), Space.NORMALIZE));
            if (!item.blocks.isEmpty()) {
                result.add(item.content());
            }
            result.add("T}");
        }
        result.add(".TE");
        return String.join("\n", result);
    }

    /** The content of an item, without a space above when there is no text for it to be apart from. */
    private String content(ListBlock.Item item, boolean hasText) {
        String content = item.content();
        return !v20 && !hasText && content.startsWith(".sp\n") ? content.substring(4) : content;
    }

    private String dlist(ListBlock node) {
        List<String> result = new ArrayList<>();
        if (node.hasTitle()) {
            result.add(headOr(node, Block::title));
        }
        int counter = 0;
        for (ListBlock.Pair pair : node.pairs) {
            counter++;
            List<String> terms = pair.terms.stream().map(ListBlock.Item::text).toList();
            result.add(".sp\n" + ("qanda".equals(node.style)
                            ? counter + ". " + manify(String.join(" ", terms))
                            : manify(String.join(", ", terms), Space.NORMALIZE))
                    + "\n.RS 4");
            ListBlock.Item description = pair.description;
            if (description != null) {
                if (description.hasText()) {
                    result.add(manify(description.text(), Space.NORMALIZE));
                }
                if (!description.blocks.isEmpty()) {
                    result.add(content(description, description.hasText()));
                }
            }
            result.add(".RE");
        }
        return String.join("\n", result);
    }

    private String list(ListBlock node, boolean ordered) {
        List<String> result = new ArrayList<>();
        if (node.hasTitle()) {
            result.add(headOr(node, Block::title));
        }
        int number = ordered ? Str.toInt(node.attr("start", "1")) : 0;
        for (ListBlock.Item item : node.items) {
            String text = manify(item.text(), Space.NORMALIZE);
            result.add(".sp\n.RS 4\n.ie n \\{\\\n\\h'-04'" + (ordered ? " " + number + ".\\h'+01'" : "\\(bu\\h'+03'")
                    + "\\c\n.\\}\n.el \\{\\\n.  sp -1\n.  IP " + (ordered ? "\" " + number + ".\" 4.2" : "\\(bu 2.3")
                    + "\n.\\}" + (text.isEmpty() && !v20 ? "" : "\n" + text));
            if (!item.blocks.isEmpty()) {
                result.add(content(item, !text.isEmpty()));
            }
            result.add(".RE");
            number++;
        }
        return String.join("\n", result);
    }

    private static String attribution(Block node) {
        return node.hasAttr("attribution")
                ? (node.hasAttr("citetitle") ? node.attr("citetitle", "") + " " : "") + "\\(em " + node.attr("attribution", "")
                : null;
    }

    private static String quote(Block node) {
        String attribution = attribution(node);
        return (node.hasTitle() ? ".sp\n.RS 3\n.B " + manify(node.title()) + "\n.br\n.RE\n" : "")
                + ".RS 3\n.ll -.6i\n" + enclosed(node) + "\n.br\n.RE\n.ll"
                + (attribution == null ? "" : "\n.RS 5\n.ll -.10i\n" + attribution + "\n.RE\n.ll");
    }

    private static String verse(Block node) {
        String attribution = attribution(node);
        return head(node, Block::title) + ".sp\n.nf\n" + manify(node.content(), Space.PRESERVE) + "\n.fi\n.br"
                + (attribution == null ? "" : "\n.in +.5i\n.ll -.5i\n" + attribution + "\n.in\n.ll");
    }

    private static String stem(Block node) {
        String open = MATH.getOrDefault(node.style, "");
        String close = open.replace('[', ']');
        String equation = node.content();
        if (equation.startsWith(open) && equation.endsWith(close)) {
            int length = equation.length() - open.length() - close.length();
            equation = length < 0 ? "" : equation.substring(open.length(), open.length() + length);
        }
        return headOr(node, Block::title) + "\n" + manify(equation, Space.PRESERVE) + " (" + node.style + ")";
    }

    /** The formats of a cell; more than one when a cell that spans rows pushed another aside. */
    private static List<String> formats(List<List<List<String>>> headers, int row, int cell) {
        while (headers.size() <= row) {
            headers.add(new ArrayList<>());
        }
        List<List<String>> header = headers.get(row);
        while (header.size() <= cell) {
            header.add(null);
        }
        if (header.get(cell) == null) {
            header.set(cell, new ArrayList<>());
        }
        return header.get(cell);
    }

    private String table(Table node) {
        StringBuilder result = new StringBuilder();
        if (node.hasTitle()) {
            result.append(".sp\n.it 1 an-trap\n.nr an-no-space-flag 1\n.nr an-break-flag 1\n.br\n.B ")
                    .append(manify(node.captionedTitle())).append('\n');
        }
        result.append(".TS\nallbox tab(:);");
        String before = v20 ? "T{\n.sp\n" : "T{\n";
        List<List<List<String>>> headers = new ArrayList<>();
        List<StringBuilder> texts = new ArrayList<>();
        int index = 0;
        for (Map.Entry<String, List<List<Table.Cell>>> part : node.sectionsOfRows().entrySet()) {
            boolean body = part.getKey().equals("body");
            for (List<Table.Cell> row : part.getValue()) {
                StringBuilder text = new StringBuilder();
                texts.add(text);
                for (int i = 0; i < row.size(); i++) {
                    Table.Cell cell = row.get(i);
                    if (formats(headers, index, i).equals(List.of("^t"))) {
                        text.append(before).append("T}:");
                    }
                    text.append(before);
                    String format = cell.attr("halign", "left").charAt(0) + (body ? "t" : "tB");
                    boolean free = formats(headers, index, i).isEmpty();
                    formats(headers, index, free ? i : i + 1).add(format);
                    text.append(body ? content(cell) : manify(cell.text(), Space.NORMALIZE)).append('\n');
                    for (int j = 0; cell.colspan != null && j < cell.colspan - 1; j++) {
                        formats(headers, index, i + 1 + j).add("st");
                    }
                    for (int j = 0; cell.rowspan != null && j < cell.rowspan - 1; j++) {
                        boolean below = headers.size() > index + 1 + j
                                && headers.get(index + 1 + j).size() > i
                                && headers.get(index + 1 + j).get(i) != null
                                && !headers.get(index + 1 + j).get(i).isEmpty();
                        formats(headers, index + 1 + j, below ? i + 1 : i).add("^t");
                    }
                    text.append(i < row.size() - 1 ? "T}:" : "T}\n");
                }
                index++;
            }
        }
        List<List<String>> first = headers.isEmpty() ? List.of() : headers.getFirst();
        if (!node.head.isEmpty() && !texts.isEmpty()) {
            result.append('\n').append(first.stream().map(formats -> formats == null ? "" : String.join(" ", formats))
                    .collect(Collectors.joining(" "))).append('.');
            result.append('\n').append(texts.removeFirst()).append(".T&");
        }
        result.append('\n').append(first.stream().map(formats -> "lt").collect(Collectors.joining(" "))).append(".\n");
        texts.forEach(result::append);
        return result.append(".TE\n.sp").toString();
    }

    private static String content(Table.Cell cell) {
        if ("asciidoc".equals(cell.style)) {
            return cell.nestedContent();
        }
        if ("literal".equals(cell.style)) {
            return ".nf\n" + manify(cell.text(), Space.PRESERVE) + "\n.fi";
        }
        return cell.paragraphs().stream().map(part -> manify(part, Space.NORMALIZE)).collect(Collectors.joining("\n.sp\n"));
    }

    // ------------------------------------------------------------------ inlines

    private String anchor(Inline node) {
        switch (node.type) {
            case "link" -> {
                boolean mail = node.target.startsWith("mailto:");
                String target = mail ? node.target.substring(7) : node.target;
                String text = target.equals(node.text) ? "" : node.text.replace("\"", ESC_BS + "(dq");
                if (mail) {
                    target = target.replaceFirst("@", Matcher.quoteReplacement(ESC_BS + "(at"));
                }
                return ESC_BS + "c\n" + ESC_FS + (mail ? "MTO" : "URL") + " \"" + target + "\" \"" + text + "\" ";
            }
            case "xref" -> {
                return node.text == null ? xrefText(node) : node.text;
            }
            default -> {
                return "";
            }
        }
    }

    private String xrefText(Inline node) {
        String refid = node.attr("refid");
        Node ref = node.document.catalog.refs.get(refid);
        boolean top = ref == null && Str.empty(refid);
        if (top) {
            Document root = node.document;
            while (root.isNested()) {
                root = root.parentDocument;
            }
            ref = root;
        }
        String text = null;
        if (ref != null && !resolvingXref) {
            resolvingXref = true;
            text = ref.xreftext(node.attr("xrefstyle", null, "xrefstyle"));
            if (text != null && ref instanceof Section section && section.level < 2 && text.equals(section.title())) {
                text = uppercase(text);
            }
            resolvingXref = false;
        }
        return text != null ? text : top ? "[^top]" : "[" + refid + "]";
    }

    private static String menu(Inline node) {
        String caret = ESC_BS + "0" + ESC_BS + "(fc" + ESC_BS + "0";
        String open = "<" + ESC_BS + "fI>";
        String close = "</" + ESC_BS + "fP>";
        String menu = node.attr("menu", "");
        String item = node.attr("menuitem");
        List<String> submenus = strings(node.attributes.get("submenus"));
        if (submenus.isEmpty()) {
            return open + menu + (item == null ? "" : caret + item) + close;
        }
        return open + menu + close + caret
                + submenus.stream().map(sub -> open + sub + close).collect(Collectors.joining(caret))
                + caret + open + (item == null ? "" : item) + close;
    }

    private static String quoted(Inline node) {
        String open = switch (node.type) {
            case "emphasis" -> "fI";
            case "strong" -> "fB";
            case "monospaced" -> "f(CR";
            case "single" -> "(oq";
            case "double" -> "(lq";
            default -> null;
        };
        if (open == null) {
            return node.text;
        }
        String close = open.startsWith("f") ? "fP" : open.equals("(oq") ? "(cq" : "(rq";
        return "<" + ESC_BS + open + ">" + node.text + "</" + ESC_BS + close + ">";
    }
}
