package com.calpano.adoc.asciidoctor;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code converter/html5.rb}. */
final class Html5Converter implements Converter {

    private record Tags(String open, String close, boolean tag) {}

    private static final Map<String, Tags> QUOTE_TAGS = Map.of(
            "monospaced", new Tags("<code>", "</code>", true),
            "emphasis", new Tags("<em>", "</em>", true),
            "strong", new Tags("<strong>", "</strong>", true),
            "double", new Tags("&#8220;", "&#8221;", false),
            "single", new Tags("&#8216;", "&#8217;", false),
            "mark", new Tags("<mark>", "</mark>", true),
            "superscript", new Tags("<sup>", "</sup>", true),
            "subscript", new Tags("<sub>", "</sub>", true),
            "asciimath", new Tags("\\$", "\\$", false),
            "latexmath", new Tags("\\(", "\\)", false));
    private static final Tags NO_TAGS = new Tags("", "", false);
    private static final Pattern DROP_ANCHOR = Rx.rx("<(?:a\\b[^>]*|/a)>");
    private static final Pattern LEADING_ANCHORS = Rx.rx("^(?:<a id=\"[^\"]+\"></a>)+");
    private static final Pattern STEM_BREAK = Rx.rx(" *\\\\\\n(?:\\\\?\\n)*|\\n\\n+");
    private static final Pattern SVG_PREAMBLE = Rx.rxm("\\A.*?(?=<svg[\\s>])");
    private static final Pattern SVG_START_TAG = Rx.rx("\\A<svg(?:\\s[^>]*)?>");
    private static final Pattern DIMENSION = Rx.rx("\\s(?:width|height|style)=([\"']).*?\\1");
    private static final String WEBFONTS =
            "Open+Sans:300,300italic,400,400italic,600,600italic%7CNoto+Serif:400,400italic,700,700italic%7C";

    private final boolean xml;
    private final String slash;
    private final boolean v20;
    private final boolean next;
    private boolean resolvingXref;

    Html5Converter(boolean xml, boolean v20, boolean next) {
        this.next = next;
        this.xml = xml;
        this.v20 = v20;
        this.slash = xml ? "/" : "";
    }

    @Override
    public String block(Block node) {
        String html = tag(node);
        return next && !node.context.equals("pass") && html.startsWith("<") && !html.startsWith("<!")
                ? withData(node, html)
                : html;
    }

    /** Puts the block's {@code data-} attributes at the end of the tag that the block starts with. */
    private static String withData(Block node, String html) {
        StringBuilder data = new StringBuilder();
        node.attributes.forEach((name, value) -> {
            if (name.startsWith("data-") && !name.endsWith("-option")) {
                data.append(' ').append(name).append("=\"").append(encode(String.valueOf(value))).append('"');
            }
        });
        if (data.isEmpty()) {
            return html;
        }
        int end = 0;
        boolean quoted = false;
        while (quoted || html.charAt(end) != '>') {
            quoted ^= html.charAt(end) == '"';
            end++;
        }
        return new StringBuilder(html).insert(html.charAt(end - 1) == '/' ? end - 1 : end, data).toString();
    }

    private String tag(Block node) {
        return switch (node.context) {
            case "paragraph" -> paragraph(node);
            case "section" -> section((Section) node);
            case "listing" -> listing(node);
            case "literal" -> literal(node);
            case "ulist" -> ulist((ListBlock) node);
            case "olist" -> olist((ListBlock) node);
            case "dlist" -> dlist((ListBlock) node);
            case "colist" -> colist((ListBlock) node);
            case "admonition" -> admonition(node);
            case "audio" -> audio(node);
            case "example" -> example(node);
            case "floating_title" -> floatingTitle(node);
            case "image" -> image(node);
            case "open" -> open(node);
            case "page_break" -> v20 ? "<div style=\"page-break-after: always;\"></div>" : "<div class=\"page-break\"></div>";
            case "pass" -> node.content();
            case "preamble" -> preamble(node);
            case "quote" -> quote(node, "<blockquote>\n" + node.content() + "\n</blockquote>", "quoteblock");
            case "sidebar" -> "<div" + id(node) + " class=\"sidebarblock" + role(node) + "\">\n<div class=\"content\">\n"
                    + title(node) + node.content() + "\n</div>\n</div>";
            case "stem" -> stem(node);
            case "table" -> table((Table) node);
            case "thematic_break" -> "<hr" + (v20 || node.role() == null ? "" : " class=\"" + node.role() + "\"") + slash + ">";
            case "toc" -> toc(node);
            case "verse" -> quote(node, "<pre class=\"content\">" + node.content() + "</pre>", "verseblock");
            case "video" -> video(node);
            default -> throw new IllegalStateException(node.context);
        };
    }

    @Override
    public String inline(Inline node) {
        return switch (node.context) {
            case "quoted" -> quoted(node);
            case "anchor" -> anchor(node);
            case "break" -> node.text + "<br" + slash + ">";
            case "button" -> "<b class=\"button\">" + node.text + "</b>";
            case "callout" -> callout(node);
            case "footnote" -> footnote(node);
            case "image" -> inlineImage(node);
            case "indexterm" -> "visible".equals(node.type) ? node.text : "";
            case "kbd" -> kbd(node);
            case "menu" -> menu(node);
            default -> throw new IllegalStateException(node.context);
        };
    }

    // ------------------------------------------------------------------ pieces

    private static String id(Node node) {
        return node.id == null ? "" : " id=\"" + node.id + "\"";
    }

    private static String role(Node node) {
        return node.role() == null ? "" : " " + node.role();
    }

    private static String title(Block node) {
        return node.hasTitle() ? "<div class=\"title\">" + node.title() + "</div>\n" : "";
    }

    private static String titleLine(Block node) {
        return node.hasTitle() ? "\n<div class=\"title\">" + node.title() + "</div>" : "";
    }

    private static String classes(String... names) {
        return String.join(" ", Arrays.stream(names).filter(java.util.Objects::nonNull).toList());
    }

    /** Asciidoctor 2.0 says how wide a column is in CSS. */
    private String width(String percent) {
        return v20 ? " style=\"width: " + percent + "%;\"" : " width=\"" + percent + "%\"";
    }

    private static String attribute(Node node, String name) {
        return node.hasAttr(name) ? " " + name + "=\"" + node.attr(name, "") + "\"" : "";
    }

    private String flag(String name) {
        return xml ? " " + name + "=\"" + name + "\"" : " " + name;
    }

    private String flag(Node node, String option, String name) {
        return node.option(option) ? flag(name) : "";
    }

    private static String encode(String value) {
        return value.replace("\"", "&quot;");
    }

    /** {@code https:} unless the document says otherwise, with the colon. */
    private static String scheme(Document doc) {
        String scheme = doc.attr("asset-uri-scheme", "https");
        return scheme.isEmpty() ? "" : scheme + ":";
    }

    private static String linkConstraints(Node node) {
        String rel = node.option("nofollow") ? "nofollow" : null;
        String window = node.attr("window");
        if (window != null) {
            boolean noopener = window.equals("_blank") || node.option("noopener");
            return " target=\"" + window + "\""
                    + (noopener ? " rel=\"" + (rel == null ? "" : rel + " ") + "noopener\"" : "");
        }
        return rel == null ? "" : " rel=\"" + rel + "\"";
    }

    // ------------------------------------------------------------------ documents

    @Override
    public String document(Document node) {
        String br = "<br" + slash + ">";
        String scheme = scheme(node);
        String cdn = scheme + "//cdnjs.cloudflare.com/ajax/libs";
        boolean linkcss = node.hasAttr("linkcss");
        String maxWidth = node.hasAttr("max-width") ? " style=\"max-width: " + node.attr("max-width") + ";\"" : "";
        boolean reproducible = node.hasAttr("reproducible");
        List<String> result = new ArrayList<>();
        result.add("<!DOCTYPE html>");
        result.add("<html" + (xml ? " xmlns=\"http://www.w3.org/1999/xhtml\"" : "")
                + (node.hasAttr("nolang") ? "" : " lang=\"" + node.attr("lang", "en") + "\"") + ">");
        result.add("<head>\n<meta charset=\"" + node.attr("encoding", "UTF-8") + "\"" + slash + ">\n"
                + "<meta http-equiv=\"X-UA-Compatible\" content=\"IE=edge\"" + slash + ">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"" + slash + ">");
        if (v20 || !reproducible) {
            meta(result, "generator", "Asciidoctor " + node.attr("asciidoctor-version"));
        }
        meta(result, "application-name", node.attr("app-name"));
        meta(result, "description", node.attr("description"));
        meta(result, "keywords", node.attr("keywords"));
        if (node.hasAttr("authors")) {
            meta(result, "author", Rx.XML_SANITIZE.matcher(node.subReplacements(node.attr("authors", ""))).replaceAll(""));
        }
        meta(result, "copyright", node.attr("copyright"));
        if (node.hasAttr("favicon")) {
            String href = node.attr("favicon", "");
            String type = "image/x-icon";
            if (href.isEmpty()) {
                href = "favicon.ico";
            } else {
                String ext = Str.extname(href, null, v20);
                type = ext == null || ext.equals(".ico") ? type : "image/" + ext.substring(1);
            }
            result.add("<link rel=\"icon\" type=\"" + type + "\" href=\"" + href + "\"" + slash + ">");
        }
        result.add("<title>" + node.doctitle(true, true) + "</title>");
        String stylesheet = node.attr("stylesheet");
        if ("".equals(stylesheet) || "DEFAULT".equals(stylesheet)) {
            String webfonts = node.attr("webfonts");
            if (webfonts != null) {
                result.add("<link rel=\"stylesheet\" href=\"" + scheme + "//fonts.googleapis.com/css?family="
                        + (webfonts.isEmpty() ? WEBFONTS + (v20 ? "Droid" : "Noto") + "+Sans+Mono:400,700" : webfonts) + "\"" + slash + ">");
            }
            if (linkcss) {
                result.add("<link rel=\"stylesheet\" href=\""
                        + node.normalizeWebPath("asciidoctor.css", node.attr("stylesdir"), false) + "\"" + slash + ">");
            } else {
                result.add("<style>\n" + defaultStylesheet(v20) + "\n</style>");
            }
        } else if (stylesheet != null) {
            if (linkcss) {
                result.add("<link rel=\"stylesheet\" href=\""
                        + node.normalizeWebPath(stylesheet, node.attr("stylesdir"), true) + "\"" + slash + ">");
            } else {
                String css = node.readContents(stylesheet, node.attr("stylesdir"), false, "stylesheet", false);
                result.add("<style>\n" + (css == null ? "" : css) + "\n</style>");
            }
        }
        if (node.isAttr("icons", "font")) {
            String href = node.hasAttr("iconfont-remote")
                    ? node.attr("iconfont-cdn", cdn + "/font-awesome/4.7.0/css/font-awesome.min.css")
                    : node.normalizeWebPath(
                            node.attr("iconfont-name", "font-awesome") + ".css", node.attr("stylesdir"), false);
            result.add("<link rel=\"stylesheet\" href=\"" + href + "\"" + slash + ">");
        }
        SyntaxHighlighter highlighter = node.syntaxHighlighter;
        boolean highlighterInfo = highlighter != null && highlighter.hasDocinfo();
        if (highlighterInfo) {
            result.add(highlighter.docinfo(true, node, cdn, slash));
        }
        int codeStyle = result.size();
        addUnlessEmpty(result, node.docinfo("head"));
        result.add("</head>");
        boolean sectioned = node.hasSections();
        boolean autoToc = sectioned && node.hasAttr("toc") && node.isAttr("toc-placement", "auto");
        result.add("<body" + id(node) + " class=\"" + classes(
                node.doctype,
                autoToc && node.hasAttr("toc-class") ? node.attr("toc-class") : null,
                autoToc && node.hasAttr("toc-class") ? "toc-" + node.attr("toc-position", "header") : null,
                node.hasAttr("role") ? node.attr("role", "") : null) + "\">");
        addUnlessEmpty(result, node.docinfo("header"));
        if (!node.hasAttr("noheader")) {
            result.add("<div id=\"header\"" + maxWidth + ">");
            boolean manpage = node.doctype.equals("manpage");
            if (manpage) {
                result.add("<h1>" + orEmpty(node.doctitle(false, false)) + " Manual Page</h1>");
            } else if (node.header != null) {
                if (!node.notitle()) {
                    result.add("<h1>" + node.header.title() + "</h1>");
                }
                details(node, br, result);
            }
            if (autoToc) {
                result.add("<div id=\"toc\" class=\"" + node.attr("toc-class", "toc") + "\">\n<div id=\"toctitle\">"
                        + node.attr("toc-title", "") + "</div>\n" + orEmpty(outline(node, null, null)) + "\n</div>");
            }
            if (manpage && node.hasAttr("manpurpose")) {
                result.add(manname(node));
            }
            result.add("</div>");
        }
        result.add("<div id=\"content\"" + maxWidth + ">\n" + node.content() + "\n</div>");
        footnotes(node, maxWidth, result);
        if (!node.hasAttr("nofooter")) {
            result.add("<div id=\"footer\"" + maxWidth + ">");
            result.add("<div id=\"footer-text\">");
            if (node.hasAttr("revnumber")) {
                result.add(node.attr("version-label", "") + " " + node.attr("revnumber", "") + br);
            }
            if (node.hasAttr("last-update-label") && !reproducible) {
                result.add(node.attr("last-update-label", "") + " " + node.attr("docdatetime", ""));
            }
            result.add("</div>");
            result.add("</div>");
        }
        if (highlighterInfo) {
            result.add(highlighter.docinfo(false, node, cdn, slash));
        }
        if (node.hasAttr("stem")) {
            String eqnums = node.attr("eqnums", "none");
            result.add(MATHJAX.formatted(eqnums.isEmpty() ? "AMS" : eqnums, cdn));
        }
        addUnlessEmpty(result, node.docinfo("footer"));
        result.add("</body>");
        result.add("</html>");
        String styles = node.codeFormat == null ? null : node.codeFormat.docinfo(node, linkcss, slash);
        if (styles != null) {
            result.add(codeStyle, styles);
        }
        return String.join("\n", result);
    }

    private static final String MATHJAX = """
            <script type="text/x-mathjax-config">
            MathJax.Hub.Config({
              messageStyle: "none",
              tex2jax: {
                inlineMath: [["\\\\\\\\(", "\\\\\\\\)"]],
                displayMath: [["\\\\\\\\[", "\\\\\\\\]"]],
                ignoreClass: "nostem|nolatexmath"
              },
              asciimath2jax: {
                delimiters: [["\\\\\\\\$", "\\\\\\\\$"]],
                ignoreClass: "nostem|noasciimath"
              },
              TeX: { equationNumbers: { autoNumber: "%s" } }
            })
            MathJax.Hub.Register.StartupHook("AsciiMath Jax Ready", function () {
              MathJax.InputJax.AsciiMath.postfilterHooks.Add(function (data, node) {
                if ((node = data.script.parentNode) && (node = node.parentNode) && node.classList.contains("stemblock")) {
                  data.math.root.display = "block"
                }
                return data
              })
            })
            </script>
            <script src="%s/mathjax/2.7.9/MathJax.js?config=TeX-MML-AM_CHTML"></script>""".replace("\\\\\\\\", "\\\\");

    private void meta(List<String> result, String name, String content) {
        if (content != null) {
            result.add("<meta name=\"" + name + "\" content=\"" + content + "\"" + slash + ">");
        }
    }

    private static void addUnlessEmpty(List<String> result, String text) {
        if (!text.isEmpty()) {
            result.add(text);
        }
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }

    private static String defaultStylesheet(boolean v20) {
        try (InputStream in = Html5Converter.class.getResourceAsStream(
                v20 ? "asciidoctor-2.0.css" : "asciidoctor-default.css")) {
            return Str.rstrip(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void details(Document node, String br, List<String> result) {
        List<String> details = new ArrayList<>();
        int i = 1;
        for (Document.Author author : node.authors()) {
            String n = i > 1 ? String.valueOf(i) : "";
            details.add("<span id=\"author" + n + "\" class=\"author\">" + node.subReplacements(author.name()) + "</span>" + br);
            if (author.email() != null) {
                details.add("<span id=\"email" + n + "\" class=\"email\">" + node.subMacros(author.email()) + "</span>" + br);
            }
            i++;
        }
        if (node.hasAttr("revnumber")) {
            details.add("<span id=\"revnumber\">" + node.attr("version-label", "").toLowerCase(Locale.ROOT) + " "
                    + node.attr("revnumber", "") + (node.hasAttr("revdate") ? "," : "") + "</span>");
        }
        if (node.hasAttr("revdate")) {
            details.add("<span id=\"revdate\">" + node.attr("revdate", "") + "</span>");
        }
        if (node.hasAttr("revremark")) {
            details.add(br + "<span id=\"revremark\">" + node.attr("revremark", "") + "</span>");
        }
        if (!details.isEmpty()) {
            result.add("<div class=\"details\">");
            result.addAll(details);
            result.add("</div>");
        }
    }

    private void footnotes(Document node, String maxWidth, List<String> result) {
        if (node.catalog.footnotes.isEmpty() || node.hasAttr("nofootnotes")) {
            return;
        }
        result.add("<div id=\"footnotes\"" + maxWidth + ">\n<hr" + slash + ">");
        for (Document.Footnote note : node.catalog.footnotes) {
            result.add("<div class=\"footnote\" id=\"_footnotedef_" + note.index() + "\">\n<a href=\"#_footnoteref_"
                    + note.index() + "\">" + note.index() + "</a>. " + note.text() + "\n</div>");
        }
        result.add("</div>");
    }

    @Override
    public String embedded(Document node) {
        List<String> result = new ArrayList<>();
        String attrs = id(node) + (v20 || node.role() == null ? "" : " class=\"" + node.role() + "\"");
        if (node.doctype.equals("manpage")) {
            if (!node.notitle()) {
                result.add("<h1" + attrs + ">" + orEmpty(node.doctitle(false, false)) + " Manual Page</h1>");
            }
            if (node.hasAttr("manpurpose")) {
                result.add(manname(node));
            }
        } else if (node.header != null && !node.notitle()) {
            result.add("<h1" + attrs + ">" + node.header.title() + "</h1>");
        }
        String placement = node.attr("toc-placement");
        if (node.hasSections() && node.hasAttr("toc") && !"macro".equals(placement) && !"preamble".equals(placement)) {
            result.add("<div id=\"toc\" class=\"toc\">\n<div id=\"toctitle\">" + node.attr("toc-title", "") + "</div>\n"
                    + orEmpty(outline(node, null, null)) + "\n</div>");
        }
        result.add(node.content());
        if (!next || !node.isNested()) {
            footnotes(node, "", result);
        }
        return String.join("\n", result);
    }

    private static String manname(Document node) {
        String title = node.attr("manname-title", "Name");
        List<Section> sections = node.sections();
        if (!sections.isEmpty()) {
            String next = sections.getFirst().title();
            if (next.equals(next.toUpperCase(Locale.ROOT))) {
                title = title.toUpperCase(Locale.ROOT);
            }
        }
        String mannameId = node.attr("manname-id");
        return "<h2" + (mannameId == null ? "" : " id=\"" + mannameId + "\"") + ">" + title
                + "</h2>\n<div class=\"sectionbody\">\n<p>" + String.join(", ", strings(node.attributes.get("mannames")))
                + " - " + node.attr("manpurpose", "") + "</p>\n</div>";
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object list) {
        return list == null ? List.of() : (List<String>) list;
    }

    private static int sectnumlevels(Document document) {
        Object value = document.attributes.get("sectnumlevels");
        return value == null ? 3 : Str.toInt(value);
    }

    /** A section's title with its number or caption in front. */
    private static String numberedTitle(Section section, int sectnumlevels) {
        if (section.caption() != null) {
            return section.captionedTitle();
        }
        if (section.numbered == null || section.level > sectnumlevels) {
            return section.title();
        }
        Document document = section.document;
        String number = section.sectnum();
        String signifier = null;
        if (section.level < 2 && document.doctype.equals("book")) {
            if ("chapter".equals(section.sectname)) {
                signifier = document.attributes.str("chapter-signifier");
            } else if ("part".equals(section.sectname)) {
                signifier = document.attributes.str("part-signifier");
                number = section.sectnum(null, ":");
            }
        }
        return (signifier == null ? "" : signifier + " ") + number + " " + section.title();
    }

    private String outline(Block node, Integer toclevels, Integer sectnumlevels) {
        if (!node.hasSections()) {
            return null;
        }
        List<Section> sections = node.sections();
        boolean parts = !v20 && node instanceof Document doc && doc.isMultipart();
        int level = parts ? 0 : sections.getFirst().level;
        int numlevels = sectnumlevels == null ? sectnumlevels(node.document) : sectnumlevels;
        int levels;
        if (toclevels != null) {
            levels = toclevels;
        } else if (node.document.attributes.get("toclevels") != null) {
            levels = Str.toInt(node.document.attributes.get("toclevels"));
            levels = levels < 1 && !parts && !v20 ? 1 : levels;
        } else {
            levels = 2;
        }
        List<String> result = new ArrayList<>();
        result.add("<ul class=\"sectlevel" + level + "\">");
        for (Section section : sections) {
            int own = !v20 && section.hasAttr("toclevels") ? Str.toInt(section.attr("toclevels")) : levels;
            if (!v20 && section.level > own) {
                continue;
            }
            String title = numberedTitle(section, numlevels);
            if (title.contains("<a")) {
                title = DROP_ANCHOR.matcher(title).replaceAll("");
            }
            String open = v20 || section.level == level ? "<li>" : "<li class=\"sectlevel" + section.level + "\">";
            String link = open + "<a href=\"#" + (section.id == null ? "" : section.id) + "\">" + title + "</a>";
            String child = section.level < own ? outline(section, own, numlevels) : null;
            if (child == null) {
                result.add(link + "</li>");
            } else {
                result.add(link);
                result.add(child);
                result.add("</li>");
            }
        }
        if (!v20 && result.size() == 1) {
            return null;
        }
        result.add("</ul>");
        return String.join("\n", result);
    }

    private String section(Section node) {
        Attrs docAttrs = node.document.attributes;
        String title = numberedTitle(node, sectnumlevels(node.document));
        if (node.id != null) {
            if (docAttrs.get("sectlinks") != null) {
                Matcher m = title.startsWith("<a ") ? Rx.match(LEADING_ANCHORS, title) : null;
                String leading = m == null ? "" : m.group();
                title = leading + "<a class=\"link\" href=\"#" + node.id + "\">" + title.substring(leading.length()) + "</a>";
            }
            String anchors = docAttrs.str("sectanchors");
            if (anchors != null) {
                String anchor = "<a class=\"anchor\" href=\"#" + node.id + "\"></a>";
                title = anchors.equals("after") ? title + anchor : anchor + title;
            }
        }
        if (node.level == 0) {
            return "<h1" + id(node) + " class=\"sect0" + role(node) + "\">" + title + "</h1>\n" + node.content();
        }
        int h = node.level + 1;
        String content = node.content();
        return "<div class=\"sect" + node.level + role(node) + "\">\n<h" + h + id(node) + ">" + title + "</h" + h + ">\n"
                + (node.level == 1 ? "<div class=\"sectionbody\">\n" + content + "\n</div>" : content) + "\n</div>";
    }

    private String preamble(Block node) {
        Document doc = node.document;
        String toc = "";
        if (doc.isAttr("toc-placement", "preamble") && doc.hasSections() && doc.hasAttr("toc")) {
            toc = "\n<div id=\"toc\" class=\"" + doc.attr("toc-class", "toc") + "\">\n<div id=\"toctitle\">"
                    + doc.attr("toc-title", "") + "</div>\n" + orEmpty(outline(doc, null, null)) + "\n</div>";
        }
        return "<div id=\"preamble\">\n<div class=\"sectionbody\">\n" + node.content() + "\n</div>" + toc + "\n</div>";
    }

    private String toc(Block node) {
        Document doc = node.document;
        if (!doc.isAttr("toc-placement", "macro") || !doc.hasSections() || !doc.hasAttr("toc")) {
            return "<!-- toc disabled -->";
        }
        String tocId = node.id == null ? "toc" : node.id;
        String title = node.hasTitle() ? node.title() : doc.attr("toc-title", "");
        Integer levels = node.hasAttr("levels") ? Str.toInt(node.attr("levels")) : null;
        String role = node.hasAttr("role") ? node.attr("role", "") : doc.attr("toc-class", "toc");
        return "<div id=\"" + tocId + "\" class=\"" + role + "\">\n<div id=\"" + tocId + "title\" class=\"title\">" + title
                + "</div>\n" + orEmpty(outline(doc, levels, null)) + "\n</div>";
    }

    // ------------------------------------------------------------------ blocks

    private String paragraph(Block node) {
        String attrs = id(node) + " class=\"paragraph" + role(node) + "\"";
        return "<div" + attrs + ">\n" + title(node) + "<p>" + node.content() + "</p>\n</div>";
    }

    private String admonition(Block node) {
        String name = node.attr("name", "");
        String text = node.attr("textlabel", "");
        String label;
        if (!node.document.hasAttr("icons")) {
            label = "<div class=\"title\">" + text + "</div>";
        } else if (node.document.isAttr("icons", "font") && !node.hasAttr("icon")) {
            label = "<i class=\"fa icon-" + name + "\" title=\"" + text + "\"></i>";
        } else {
            label = "<img src=\"" + node.iconUri(name) + "\"" + (v20 ? "" : " title=\"" + text + "\"") + " alt=\"" + text + "\"" + slash + ">";
        }
        return "<div" + id(node) + " class=\"admonitionblock " + name + role(node)
                + "\">\n<table>\n<tr>\n<td class=\"icon\">\n" + label + "\n</td>\n<td class=\"content\">\n" + title(node)
                + node.content() + "\n</td>\n</tr>\n</table>\n</div>";
    }

    private static String timeAnchor(Block node) {
        String start = node.attr("start");
        String end = node.attr("end");
        return start == null && end == null ? "" : "#t=" + orEmpty(start) + (end == null ? "" : "," + end);
    }

    private String audio(Block node) {
        return "<div" + id(node) + " class=\"audioblock" + role(node) + "\">\n" + title(node)
                + "<div class=\"content\">\n<audio src=\"" + node.mediaUri(node.attr("target", "")) + timeAnchor(node) + "\""
                + flag(node, "autoplay", "autoplay") + (node.option("nocontrols") ? "" : flag("controls"))
                + flag(node, "loop", "loop") + ">\nYour browser does not support the audio tag.\n</audio>\n</div>\n</div>";
    }

    private static String blocks(Block item) {
        return item.blocks.isEmpty() ? "" : "\n" + item.content();
    }

    private String colist(ListBlock node) {
        List<String> result = new ArrayList<>();
        result.add("<div" + id(node) + " class=\"" + classes("colist", node.style, node.role()) + "\">");
        if (node.hasTitle()) {
            result.add("<div class=\"title\">" + node.title() + "</div>");
        }
        if (node.document.hasAttr("icons")) {
            result.add("<table>");
            boolean font = node.document.isAttr("icons", "font");
            int num = 0;
            for (ListBlock.Item item : node.items) {
                num++;
                String label = font
                        ? "<i class=\"conum\" data-value=\"" + num + "\"></i><b>" + num + "</b>"
                        : "<img src=\"" + node.iconUri("callouts/" + num) + "\" alt=\"" + num + "\"" + slash + ">";
                result.add("<tr>\n<td>" + label + "</td>\n<td>" + item.text() + blocks(item) + "</td>\n</tr>");
            }
            result.add("</table>");
        } else {
            result.add("<ol>");
            for (ListBlock.Item item : node.items) {
                result.add("<li>\n<p>" + item.text() + "</p>" + blocks(item) + "\n</li>");
            }
            result.add("</ol>");
        }
        result.add("</div>");
        return String.join("\n", result);
    }

    private static void description(ListBlock.Item dd, List<String> result) {
        if (dd != null) {
            if (dd.hasText()) {
                result.add("<p>" + dd.text() + "</p>");
            }
            if (!dd.blocks.isEmpty()) {
                result.add(dd.content());
            }
        }
    }

    private String dlist(ListBlock node) {
        List<String> result = new ArrayList<>();
        boolean qanda = "qanda".equals(node.style);
        boolean horizontal = "horizontal".equals(node.style);
        result.add("<div" + id(node) + " class=\"" + (qanda
                ? classes("qlist", "qanda", node.role())
                : horizontal ? classes("hdlist", node.role()) : classes("dlist", node.style, node.role())) + "\">");
        if (node.hasTitle()) {
            result.add("<div class=\"title\">" + node.title() + "</div>");
        }
        if (qanda) {
            result.add("<ol>");
            for (ListBlock.Pair pair : node.pairs) {
                result.add("<li>");
                pair.terms.forEach(dt -> result.add("<p><em>" + dt.text() + "</em></p>"));
                description(pair.description, result);
                result.add("</li>");
            }
            result.add("</ol>");
        } else if (horizontal) {
            result.add("<table>");
            if (node.hasAttr("labelwidth") || node.hasAttr("itemwidth")) {
                result.add("<colgroup>");
                for (String name : List.of("labelwidth", "itemwidth")) {
                    result.add("<col" + (node.hasAttr(name)
                            ? width(Str.chomp(node.attr(name, ""), "%")) : "") + slash + ">");
                }
                result.add("</colgroup>");
            }
            for (ListBlock.Pair pair : node.pairs) {
                result.add("<tr>");
                result.add("<td class=\"hdlist1" + (node.option("strong") ? " strong" : "") + "\">");
                boolean first = true;
                for (ListBlock.Item dt : pair.terms) {
                    if (!first) {
                        result.add("<br" + slash + ">");
                    }
                    result.add(dt.text());
                    first = false;
                }
                result.add("</td>");
                result.add("<td class=\"hdlist2\">");
                description(pair.description, result);
                result.add("</td>");
                result.add("</tr>");
            }
            result.add("</table>");
        } else {
            result.add("<dl>");
            String dtClass = node.style == null ? " class=\"hdlist1\"" : "";
            for (ListBlock.Pair pair : node.pairs) {
                pair.terms.forEach(dt -> result.add("<dt" + dtClass + ">" + dt.text() + "</dt>"));
                if (pair.description != null) {
                    result.add("<dd>");
                    description(pair.description, result);
                    result.add("</dd>");
                }
            }
            result.add("</dl>");
        }
        result.add("</div>");
        return String.join("\n", result);
    }

    private String example(Block node) {
        if (node.option("collapsible")) {
            return "<details" + id(node) + (node.role() == null ? "" : " class=\"" + node.role() + "\"")
                    + (node.option("open") ? " open" : "") + ">\n<summary class=\"title\">"
                    + (node.hasTitle() ? node.title() : "Details") + "</summary>\n<div class=\"content\">\n" + node.content()
                    + "\n</div>\n</details>";
        }
        return "<div" + id(node) + " class=\"exampleblock" + role(node) + "\">\n" + captioned(node)
                + "<div class=\"content\">\n" + node.content() + "\n</div>\n</div>";
    }

    private static String captioned(Block node) {
        return node.hasTitle() ? "<div class=\"title\">" + node.captionedTitle() + "</div>\n" : "";
    }

    private String floatingTitle(Block node) {
        String tag = "h" + (node.level + 1);
        return "<" + tag + id(node) + " class=\"" + classes(node.style, node.role()) + "\">" + node.title() + "</" + tag + ">";
    }

    private String lazy(Node node) {
        return next && node.option("lazy") ? " loading=\"lazy\"" : "";
    }

    private boolean isSvg(Node node, String target, String src) {
        return node.document.safe < Document.SECURE && (v20
                ? node.isAttr("format", "svg") || target.contains(".svg")
                : "svg".equals(node.imageFormat(src)));
    }

    /** Where the image is, or {@code null} where 2.0 asks later or not at all, as the messages tell. */
    private String source(Node node, String target) {
        return v20 && isSvg(node, target, null) && (node.option("inline") || node.option("interactive"))
                ? null
                : node.imageUri(target, "imagesdir");
    }

    /** The {@code img}, {@code object} or {@code svg} of an image. */
    private String picture(Node node, String target, String src, String alt, String attrs) {
        String img = "<img src=\"" + src + "\" alt=\"" + encode(alt) + "\"" + attrs + lazy(node) + slash + ">";
        if (!isSvg(node, target, src)) {
            return img;
        }
        if (node.option("inline")) {
            String svg = svg(node, v20 ? target : src);
            return svg == null ? "<span class=\"alt\">" + alt + "</span>" : svg;
        }
        if (node.option("interactive")) {
            String fallback = node.hasAttr("fallback")
                    ? "<img src=\"" + node.imageUri(node.attr("fallback", ""), "imagesdir") + "\" alt=\"" + encode(alt) + "\""
                            + attrs + lazy(node) + slash + ">"
                    : "<span class=\"alt\">" + alt + "</span>";
            return "<object type=\"image/svg+xml\" data=\""
                    + (src == null ? node.imageUri(target, "imagesdir") : src) + "\"" + attrs + ">" + fallback + "</object>";
        }
        return img;
    }

    private String linked(Node node, String src, String img, boolean icon) {
        String href = node.attr("link");
        if (href == null && next && !icon) {
            href = node.document.attr("image-link");
        }
        if (href == null || href.isEmpty() && !node.hasAttr("link")) {
            return img;
        }
        href = !v20 && href.equals("self") ? src : href;
        return href == null ? img : "<a class=\"image\" href=\"" + href + "\"" + linkConstraints(node) + ">" + img + "</a>";
    }

    private String svg(Node node, String target) {
        String svg;
        if (v20) {
            svg = node.readContents(target, node.document.attr("imagesdir"), true, "SVG", true);
        } else if (target.startsWith("data:") && Rx.matches(Rx.IMAGE_DATA_URI, target)) {
            try {
                byte[] bytes = java.util.Base64.getMimeDecoder().decode(target.substring(target.indexOf(',') + 1));
                // A decoder of its own, because String would replace what is not UTF-8.
                svg = Str.rstrip(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            } catch (IllegalArgumentException | CharacterCodingException broken) {
                node.document.log.warn("could not decode contents of SVG data URI: " + target);
                return null;
            }
        } else {
            svg = node.readContents(target, null, true, "SVG", true);
        }
        if (Str.empty(svg)) {
            return null;
        }
        if (!svg.startsWith("<svg")) {
            svg = SVG_PREAMBLE.matcher(svg).replaceFirst("");
        }
        String oldTag = null;
        String newTag = null;
        for (String dim : List.of("width", "height")) {
            if (!node.hasAttr(dim)) {
                continue;
            }
            if (newTag == null) {
                Matcher m = Rx.match(SVG_START_TAG, svg);
                if (m == null) {
                    continue;
                }
                oldTag = m.group();
                newTag = DIMENSION.matcher(oldTag).replaceAll("");
            }
            newTag = Str.chop(newTag) + " " + dim + "=\"" + node.attr(dim, "") + "\">";
        }
        return newTag == null ? svg : newTag + svg.substring(oldTag.length());
    }

    private String image(Block node) {
        String target = node.attr("target", "");
        String src = source(node, target);
        String img = picture(node, target, src, node.alt(), attribute(node, "width") + attribute(node, "height"));
        img = linked(node, src, img, false);
        return "<div" + id(node) + " class=\"" + classes(
                        "imageblock",
                        node.hasAttr("float") ? node.attr("float", "") : null,
                        node.hasAttr("align") ? "text-" + node.attr("align", "") : null,
                        node.role()) + "\">\n<div class=\"content\">\n" + img + "\n</div>"
                + (node.hasTitle() ? "\n<div class=\"title\">" + node.captionedTitle() + "</div>" : "") + "\n</div>";
    }

    private String listing(Block node) {
        boolean nowrap = node.option("nowrap") || !node.document.hasAttr("prewrap");
        String pre;
        if (!"source".equals(node.style)) {
            pre = "<pre" + (nowrap ? " class=\"nowrap\"" : "") + ">" + node.content() + "</pre>";
        } else {
            String lang = node.attr("language");
            SyntaxHighlighter highlighter = node.document.syntaxHighlighter;
            pre = node.document.codeFormat != null
                    ? node.document.codeFormat.format(node, lang, nowrap)
                    : highlighter != null
                    ? highlighter.format(node, lang, nowrap)
                    : "<pre class=\"highlight" + (nowrap ? " nowrap" : "") + "\"><code"
                            + (lang == null ? "" : " class=\"language-" + lang + "\" data-lang=\"" + lang + "\"") + ">"
                            + node.content() + "</code></pre>";
        }
        return "<div" + id(node) + " class=\"listingblock" + role(node) + "\">\n" + captioned(node)
                + "<div class=\"content\">\n" + pre + "\n</div>\n</div>";
    }

    private String literal(Block node) {
        boolean nowrap = node.option("nowrap") || !node.document.hasAttr("prewrap");
        return "<div" + id(node) + " class=\"literalblock" + role(node) + "\">\n" + title(node)
                + "<div class=\"content\">\n<pre" + (nowrap ? " class=\"nowrap\"" : "") + ">" + node.content()
                + "</pre>\n</div>\n</div>";
    }

    private String stem(Block node) {
        boolean ascii = "asciimath".equals(node.style);
        String open = ascii ? "\\$" : "\\[";
        String close = ascii ? "\\$" : "\\]";
        String equation = node.content();
        if (ascii && equation.contains("\n")) {
            String br = "\n<br" + slash + ">";
            equation = Rx.gsub(STEM_BREAK, equation,
                    m -> close + br.repeat(Math.max(0, Str.count(m.group(), '\n') - 1)) + "\n" + open);
        }
        if (!(equation.startsWith(open) && equation.endsWith(close))) {
            equation = open + equation + close;
        }
        return "<div" + id(node) + " class=\"stemblock" + role(node) + "\">\n" + title(node)
                + "<div class=\"content\">\n" + equation + "\n</div>\n</div>";
    }

    private static String itemTag(ListBlock.Item item) {
        return "<li" + id(item) + (item.role() == null ? "" : " class=\"" + item.role() + "\"") + ">";
    }

    private String olist(ListBlock node) {
        List<String> result = new ArrayList<>();
        result.add("<div" + id(node) + " class=\"" + classes("olist", node.style, node.role()) + "\">");
        if (node.hasTitle()) {
            result.add("<div class=\"title\">" + node.title() + "</div>");
        }
        // 2.0 has no keyword for a style it took from the marker.
        String type = node.style == null || v20 && node.styleFromMarker ? null : switch (node.style) {
            case "loweralpha" -> "a";
            case "lowerroman" -> "i";
            case "upperalpha" -> "A";
            case "upperroman" -> "I";
            default -> null;
        };
        result.add("<ol class=\"" + orEmpty(node.style) + "\"" + (type == null ? "" : " type=\"" + type + "\"")
                + attribute(node, "start") + flag(node, "reversed", "reversed") + ">");
        for (ListBlock.Item item : node.items) {
            result.add(itemTag(item));
            result.add("<p>" + item.text() + "</p>");
            if (!item.blocks.isEmpty()) {
                result.add(item.content());
            }
            result.add("</li>");
        }
        result.add("</ol>");
        result.add("</div>");
        return String.join("\n", result);
    }

    private String ulist(ListBlock node) {
        List<String> result = new ArrayList<>();
        boolean checklist = node.option("checklist");
        String checked = "";
        String unchecked = "";
        String ulClass = node.style == null ? "" : " class=\"" + node.style + "\"";
        if (checklist) {
            ulClass = " class=\"checklist\"";
            if (node.option("interactive")) {
                checked = "<input type=\"checkbox\" data-item-complete=\"1\"" + flag("checked") + slash + "> ";
                unchecked = "<input type=\"checkbox\" data-item-complete=\"0\"" + slash + "> ";
            } else if (node.document.isAttr("icons", "font")) {
                checked = "<i class=\"fa fa-check-square-o\"></i> ";
                unchecked = "<i class=\"fa fa-square-o\"></i> ";
            } else {
                checked = "&#10003; ";
                unchecked = "&#10063; ";
            }
        }
        result.add("<div" + id(node) + " class=\""
                + classes("ulist", checklist ? "checklist" : null, node.style, node.role()) + "\">");
        if (node.hasTitle()) {
            result.add("<div class=\"title\">" + node.title() + "</div>");
        }
        result.add("<ul" + ulClass + ">");
        for (ListBlock.Item item : node.items) {
            result.add(itemTag(item));
            String mark = checklist && item.hasAttr("checkbox") ? item.hasAttr("checked") ? checked : unchecked : "";
            result.add("<p>" + mark + item.text() + "</p>");
            if (!item.blocks.isEmpty()) {
                result.add(item.content());
            }
            result.add("</li>");
        }
        result.add("</ul>");
        result.add("</div>");
        return String.join("\n", result);
    }

    private String open(Block node) {
        if ("abstract".equals(node.style)) {
            if (node.parent == node.document && node.document.doctype.equals("book")) {
                node.document.log.warn("abstract block cannot be used in a document without a doctitle when doctype is "
                        + "book. Excluding block content.");
                return "";
            }
            return "<div" + id(node) + " class=\"quoteblock abstract" + role(node) + "\">\n" + title(node)
                    + "<blockquote>\n" + node.content() + "\n</blockquote>\n</div>";
        }
        if ("partintro".equals(node.style)
                && (node.level > 0 || !node.parent.context.equals("section") || !node.document.doctype.equals("book"))) {
            node.document.log.error("partintro block can only be used when doctype is book and must be a child of a book "
                    + "part. Excluding block content.");
            return "";
        }
        return "<div" + id(node) + " class=\"openblock"
                + (node.style != null && !node.style.equals("open") ? " " + node.style : "") + role(node) + "\">\n"
                + title(node) + "<div class=\"content\">\n" + node.content() + "\n</div>\n</div>";
    }

    private String quote(Block node, String body, String blockClass) {
        String attribution = node.attr("attribution");
        String citetitle = node.attr("citetitle");
        String credit = "";
        if (attribution != null || citetitle != null) {
            credit = "\n<div class=\"attribution\">\n"
                    + (attribution == null
                            ? "" : "&#8212; " + attribution + (citetitle == null ? "" : "<br" + slash + ">\n"))
                    + (citetitle == null ? "" : "<cite>" + citetitle + "</cite>") + "\n</div>";
        }
        return "<div" + id(node) + " class=\"" + classes(blockClass, node.role()) + "\">" + titleLine(node) + "\n" + body
                + credit + "\n</div>";
    }

    private String table(Table node) {
        List<String> result = new ArrayList<>();
        String frame = node.attr("frame", "all", "table-frame");
        String stripes = node.attr("stripes", null, "table-stripes");
        boolean auto = node.option("autowidth");
        int width = Str.toInt(node.attributes.get("tablepcwidth"));
        String widthClass = auto && !node.hasAttr("width") ? "fit-content" : width == 100 ? "stretch" : null;
        result.add("<table" + id(node) + " class=\"" + classes(
                        "tableblock",
                        "frame-" + (frame.equals("topbot") ? "ends" : frame),
                        "grid-" + node.attr("grid", "all", "table-grid"),
                        stripes == null ? null : "stripes-" + stripes,
                        widthClass,
                        node.hasAttr("float") ? node.attr("float", "") : null,
                        node.role()) + "\"" + (widthClass == null ? width(String.valueOf(width)) : "") + ">");
        if (node.hasTitle()) {
            result.add("<caption class=\"title\">" + node.captionedTitle() + "</caption>");
        }
        if (Str.toInt(node.attributes.get("rowcount")) > 0) {
            result.add("<colgroup>");
            for (Table.Column column : node.columns) {
                result.add(auto || column.option("autowidth")
                        ? "<col" + slash + ">"
                        : "<col" + width(column.attr("colpcwidth")) + slash + ">");
            }
            result.add("</colgroup>");
            node.sectionsOfRows().forEach((name, rows) -> {
                if (!rows.isEmpty()) {
                    result.add("<t" + name + ">");
                    for (List<Table.Cell> row : rows) {
                        result.add("<tr>");
                        row.forEach(cell -> result.add(cell(cell, name.equals("head"))));
                        result.add("</tr>");
                    }
                    result.add("</t" + name + ">");
                }
            });
        }
        result.add("</table>");
        return String.join("\n", result);
    }

    private static String cell(Table.Cell cell, boolean head) {
        String content;
        if (head) {
            content = cell.text();
        } else if ("asciidoc".equals(cell.style)) {
            content = "<div class=\"content\">" + cell.nestedContent() + "</div>";
        } else if ("literal".equals(cell.style)) {
            content = "<div class=\"literal\"><pre>" + cell.text() + "</pre></div>";
        } else {
            List<String> paragraphs = cell.paragraphs();
            content = paragraphs.isEmpty()
                    ? ""
                    : "<p class=\"tableblock\">" + String.join("</p>\n<p class=\"tableblock\">", paragraphs) + "</p>";
        }
        String tag = head || "header".equals(cell.style) ? "th" : "td";
        Document doc = cell.document;
        return "<" + tag + " class=\"tableblock halign-" + cell.attr("halign") + " valign-" + cell.attr("valign") + "\""
                + (cell.colspan == null ? "" : " colspan=\"" + cell.colspan + "\"")
                + (cell.rowspan == null ? "" : " rowspan=\"" + cell.rowspan + "\"")
                + (doc.hasAttr("cellbgcolor")
                        ? " style=\"background-color: " + doc.attr("cellbgcolor", "") + ";\"" : "")
                + ">" + content + "</" + tag + ">";
    }

    private String video(Block node) {
        String open = "<div" + id(node) + " class=\"" + classes(
                        "videoblock",
                        node.hasAttr("float") ? node.attr("float", "") : null,
                        node.hasAttr("align") ? "text-" + node.attr("align", "") : null,
                        node.role()) + "\">" + titleLine(node) + "\n<div class=\"content\">\n";
        String close = "\n</div>\n</div>";
        String size = attribute(node, "width") + attribute(node, "height");
        String scheme = scheme(node.document);
        String fullscreen = node.option("nofullscreen") ? "" : flag("allowfullscreen");
        String target = node.attr("target", "");
        Query query = new Query();
        String service = node.attr("poster", "");
        switch (v20 && service.equals("wistia") ? "" : service) {
            case "vimeo" -> {
                String[] parts = target.split("/", 2);
                query.add("h", parts.length > 1 ? parts[1] : node.attr("hash"));
                query.add("autoplay", node.option("autoplay") ? "1" : null);
                query.add("loop", node.option("loop") ? "1" : null);
                query.add("muted", node.option("muted") ? "1" : null);
                return open + "<iframe" + size + " src=\"" + scheme + "//player.vimeo.com/video/" + parts[0] + query
                        + (node.hasAttr("start") ? "#at=" + node.attr("start", "") : "") + "\" frameborder=\"0\"" + fullscreen
                        + "></iframe>" + close;
            }
            case "youtube" -> {
                boolean loop = node.option("loop");
                String[] parts = target.split("/", 2);
                String video = parts[0];
                String list = parts.length > 1 ? parts[1] : node.attr("list");
                String listParam;
                if (list != null) {
                    listParam = "&amp;list=" + list;
                } else {
                    String[] more = video.split(",", 2);
                    video = more[0];
                    String playlist = more.length > 1 ? more[1] : node.attr("playlist");
                    listParam = playlist != null
                            ? "&amp;playlist=" + video + "," + playlist
                            : loop ? "&amp;playlist=" + video : "";
                }
                query.add("rel", node.option("related") ? "1" : "0");
                query.add("start", node.hasAttr("start") ? node.attr("start", "") : null);
                query.add("end", node.hasAttr("end") ? node.attr("end", "") : null);
                query.add("autoplay", node.option("autoplay") ? "1" : null);
                query.add("loop", loop ? "1" : null);
                query.add("mute", node.option("muted") ? "1" : null);
                query.add("controls", node.option("nocontrols") ? "0" : null);
                Query rest = new Query();
                rest.add("fs", node.option("nofullscreen") ? "0" : null);
                rest.add("modestbranding", node.option("modest") ? "1" : null);
                rest.add("theme", node.hasAttr("theme") ? node.attr("theme", "") : null);
                rest.add("hl", node.hasAttr("lang") ? node.attr("lang", "") : null);
                return open + "<iframe" + size + " src=\"" + scheme + "//www.youtube.com/embed/" + video + query + listParam
                        + rest.toString().replaceFirst("\\?", "&amp;")
                        + (v20 ? "\"" : "\" referrerpolicy=\"strict-origin-when-cross-origin\"") + " frameborder=\"0\"" + fullscreen + "></iframe>"
                        + close;
            }
            case "wistia" -> {
                query.add("time", node.hasAttr("start") ? node.attr("start", "") : null);
                query.add("autoPlay", node.option("autoplay") ? "true" : null);
                query.add("endVideoBehavior", node.option("loop") ? "loop" : node.option("reset") ? "reset" : null);
                query.add("muted", node.option("muted") ? "true" : null);
                return open + "<iframe" + size + " src=\"" + scheme + "//fast.wistia.com/embed/iframe/" + target + query
                        + "\" frameborder=\"0\"" + fullscreen + " class=\"wistia_embed\" name=\"wistia_embed\"></iframe>" + close;
            }
            default -> {
                String poster = node.attr("poster");
                String preload = node.attr("preload");
                return open + "<video src=\"" + node.mediaUri(target) + timeAnchor(node) + "\"" + size
                        + (Str.empty(poster) ? "" : " poster=\"" + node.mediaUri(poster) + "\"")
                        + flag(node, "autoplay", "autoplay") + flag(node, "muted", "muted")
                        + (node.option("nocontrols") ? "" : flag("controls")) + flag(node, "loop", "loop")
                        + (v20 ? "" : flag(node, "nopip", "disablepictureinpicture"))
                        + (Str.empty(preload) ? "" : " preload=\"" + preload + "\"")
                        + ">\nYour browser does not support the video tag.\n</video>" + close;
            }
        }
    }

    private static final class Query {
        private final StringBuilder out = new StringBuilder();

        void add(String name, String value) {
            if (value != null) {
                out.append(out.isEmpty() ? "?" : "&amp;").append(name).append('=').append(value);
            }
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }

    // ------------------------------------------------------------------ inlines

    private static String quoted(Inline node) {
        Tags tags = QUOTE_TAGS.getOrDefault(node.type, NO_TAGS);
        String attrs = id(node) + (node.role() == null ? "" : " class=\"" + node.role() + "\"");
        if (attrs.isEmpty()) {
            return tags.open() + node.text + tags.close();
        }
        return tags.tag()
                ? Str.chop(tags.open()) + attrs + ">" + node.text + tags.close()
                : "<span" + attrs + ">" + tags.open() + node.text + tags.close() + "</span>";
    }

    private String anchor(Inline node) {
        switch (node.type) {
            case "xref" -> {
                String path = node.attr("path");
                String role = node.role() == null ? "" : " class=\"" + node.role() + "\"";
                if (path != null) {
                    return "<a href=\"" + node.target + "\"" + role + linkConstraints(node) + ">"
                            + (node.text == null ? path : node.text) + "</a>";
                }
                return "<a href=\"" + node.target + "\"" + role + ">"
                        + (node.text == null ? xrefText(node) : node.text) + "</a>";
            }
            case "ref" -> {
                return "<a id=\"" + node.id + "\"></a>";
            }
            case "bibref" -> {
                String reftext = node.reftext();
                return "<a id=\"" + node.id + "\"></a>[" + (reftext == null ? node.id : reftext) + "]";
            }
            default -> {
                return "<a href=\"" + node.target + "\"" + id(node)
                        + (node.role() == null ? "" : " class=\"" + node.role() + "\"") + attribute(node, "title")
                        + linkConstraints(node) + ">" + node.text + "</a>";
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
            if (text != null && text.contains("<a")) {
                text = DROP_ANCHOR.matcher(text).replaceAll("");
            }
            resolvingXref = false;
        }
        return text != null ? text : top ? "[^top]" : "[" + refid + "]";
    }

    private String callout(Inline node) {
        if (node.document.isAttr("icons", "font")) {
            return "<i class=\"conum\" data-value=\"" + node.text + "\"></i><b>(" + node.text + ")</b>";
        }
        if (node.document.hasAttr("icons")) {
            return "<img src=\"" + node.iconUri("callouts/" + node.text) + "\" alt=\"" + node.text + "\"" + slash + ">";
        }
        Object guard = node.attributes.get("guard");
        return guard instanceof List
                ? "&lt;!--<b class=\"conum\">(" + node.text + ")</b>--&gt;"
                : (guard == null ? "" : guard) + "<b class=\"conum\">(" + node.text + ")</b>";
    }

    private String footnote(Inline node) {
        String tip = next ? node.document.attr("footnote-tip", "View footnote.") : "View footnote.";
        String unresolved = "Unresolved footnote reference.";
        unresolved = next ? node.document.attr("unresolved-footnoteref-tip", unresolved) : unresolved;
        String index = node.attr("index");
        boolean xref = "xref".equals(node.type);
        if (index == null) {
            return xref
                    ? "<sup class=\"footnoteref red\" title=\"" + unresolved + "\">[" + node.text + "]</sup>"
                    : "";
        }
        if (xref) {
            return "<sup class=\"footnoteref\">[<a class=\"footnote\" href=\"#_footnotedef_" + index
                    + "\" title=\"" + tip + "\">" + index + "</a>]</sup>";
        }
        return "<sup class=\"footnote\"" + (node.id == null ? "" : " id=\"_footnote_" + node.id + "\"")
                + ">[<a id=\"_footnoteref_" + index + "\" class=\"footnote\" href=\"#_footnotedef_" + index
                + "\" title=\"" + tip + "\">" + index + "</a>]</sup>";
    }

    private String inlineImage(Inline node) {
        String target = node.target;
        String src = null;
        String img;
        String size = attribute(node, "width") + attribute(node, "height") + attribute(node, "title");
        if ("icon".equals(node.type)) {
            String icons = node.document.attr("icons");
            if ("font".equals(icons)) {
                String set = next ? node.attr("set", "fa", "icon-set") : "fa";
                img = "<i class=\"" + set + " fa-" + target + (node.hasAttr("size") ? " fa-" + node.attr("size", "") : "")
                        + (node.hasAttr("flip")
                                ? " fa-flip-" + node.attr("flip", "")
                                : node.hasAttr("rotate") ? " fa-rotate-" + node.attr("rotate", "") : "")
                        + "\"" + attribute(node, "title") + "></i>";
            } else if (icons != null) {
                src = node.iconUri(target);
                img = "<img src=\"" + src + "\" alt=\"" + encode(node.alt()) + "\"" + size + slash + ">";
            } else {
                img = "[" + node.alt() + "&#93;";
            }
        } else {
            src = source(node, target);
            img = picture(node, target, src, node.alt(), size);
        }
        img = linked(node, src, img, "icon".equals(node.type));
        return "<span" + id(node) + " class=\""
                + classes(node.type, node.hasAttr("float") ? node.attr("float", "") : null, node.role()) + "\">" + img
                + "</span>";
    }

    private static String kbd(Inline node) {
        List<String> keys = strings(node.attributes.get("keys"));
        return keys.size() == 1
                ? "<kbd>" + keys.getFirst() + "</kbd>"
                : "<span class=\"keyseq\"><kbd>" + String.join("</kbd>+<kbd>", keys) + "</kbd></span>";
    }

    private static String menu(Inline node) {
        String caret = node.document.isAttr("icons", "font")
                ? "&#160;<i class=\"fa fa-angle-right caret\"></i> "
                : "&#160;<b class=\"caret\">&#8250;</b> ";
        String menu = node.attr("menu", "");
        String item = node.attr("menuitem");
        List<String> submenus = strings(node.attributes.get("submenus"));
        if (submenus.isEmpty()) {
            return item == null
                    ? "<b class=\"menuref\">" + menu + "</b>"
                    : "<span class=\"menuseq\"><b class=\"menu\">" + menu + "</b>" + caret + "<b class=\"menuitem\">" + item
                            + "</b></span>";
        }
        return "<span class=\"menuseq\"><b class=\"menu\">" + menu + "</b>" + caret + "<b class=\"submenu\">"
                + String.join("</b>" + caret + "<b class=\"submenu\">", submenus) + "</b>" + caret
                + "<b class=\"menuitem\">" + orEmpty(item) + "</b></span>";
    }
}
