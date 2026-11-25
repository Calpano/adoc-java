package com.calpano.adoc.html;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Author;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.ListKind;
import com.calpano.adoc.model.XrefTarget;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders the document model to HTML.
 *
 * <p>Deliberately downstream of everything else: this module depends only on {@code adoc-model},
 * and nothing depends on it, so churn here cannot destabilise the parser. The specification does
 * not mandate any output format, so none of this is normative — it is ours to design. What it is
 * measured by instead is golden files: {@code adoc-tck-tests/src/test/resources/html} holds a
 * corpus and its expected output, so a change to the rendering is a visible diff and not a
 * surprise.
 *
 * <p>Two shapes come out. {@link #convert} is a body fragment, for embedding in a page that
 * already exists; {@link #page} wraps it in a standalone HTML5 document titled after the
 * document. Neither resolves anything: run {@code Processor} first if the source has includes,
 * conditionals or attribute references, exactly as the ASG projection does.
 *
 * <p>Inline nodes are rendered when the parser produced them; a block built in code carries none,
 * and its text is then escaped and emitted verbatim.
 *
 * <p>Passthroughs are copied as they are by default. For a document that is not trusted, ask for
 * {@link PassthroughHtml#SANITIZED} in the {@link Options}.
 */
public final class HtmlConverter {

    /** Styles that make a block an admonition rather than what its delimiter says. */
    private static final List<String> ADMONITIONS =
            List.of("NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION");

    /** The label that makes a paragraph an admonition: {@code NOTE: text}. */
    private static final Pattern ADMONITION_LABEL =
            Pattern.compile("^(" + String.join("|", ADMONITIONS) + "):[ \\t]+(?=\\S)");

    /** Paragraph styles that say what the paragraph is, so that a label in it is only text. */
    private static final Set<String> PARAGRAPH_STYLES =
            Set.of(
                    "comment", "example", "literal", "listing", "open", "pass", "quote", "sidebar",
                    "source", "verse", "abstract", "partintro", "stem", "latexmath", "asciimath");

    /**
     * @param passthrough what to do with HTML the document brings along
     * @param attributes the attributes in force, as {@code Processor.Result} reports them. The
     *     document's own header is read anyway; this adds what was set from outside.
     */
    public record Options(PassthroughHtml passthrough, Map<String, String> attributes) {

        public Options {
            attributes = Map.copyOf(attributes);
        }

        public static Options defaults() {
            return new Options(PassthroughHtml.RAW, Map.of());
        }

        public Options withPassthrough(PassthroughHtml replacement) {
            return new Options(replacement, attributes);
        }

        public Options withAttributes(Map<String, String> replacement) {
            return new Options(passthrough, replacement);
        }
    }

    private final StringBuilder out = new StringBuilder();
    private final Set<String> usedIds = new LinkedHashSet<>();
    private final PassthroughHtml passthrough;
    private final Map<String, String> attributes;

    private HtmlConverter(PassthroughHtml passthrough, Map<String, String> attributes) {
        this.passthrough = passthrough;
        this.attributes = attributes;
    }

    /** The document as a body fragment. */
    public static String convert(Document document) {
        return convert(document, Options.defaults());
    }

    /** The document as a body fragment. */
    public static String convert(Document document, Options options) {
        HtmlConverter converter =
                new HtmlConverter(options.passthrough(), attributes(document, options));
        converter.document(document);
        return converter.out.toString();
    }

    private static Map<String, String> attributes(Document document, Options options) {
        Map<String, String> attributes = new LinkedHashMap<>();
        document.sourceText()
                .map(source -> source.origin())
                .filter(origin -> origin != null && !origin.startsWith("<"))
                .ifPresent(origin -> attributes.put("docname", docname(origin)));
        for (Block.AttributeEntry entry : document.headerAttributes()) {
            if (entry.unset()) {
                attributes.remove(entry.name());
            } else {
                attributes.put(entry.name(), entry.value());
            }
        }
        attributes.putAll(options.attributes());
        return attributes;
    }

    /** The file name in {@code origin}, without directory and extension. */
    private static String docname(String origin) {
        String name = origin.substring(Math.max(origin.lastIndexOf('/'), origin.lastIndexOf('\\')) + 1);
        return name.lastIndexOf('.') > 0 ? name.substring(0, name.lastIndexOf('.')) : name;
    }

    /** The document as a standalone HTML5 page. */
    public static String page(Document document) {
        return page(document, Options.defaults());
    }

    /** The document as a standalone HTML5 page. */
    public static String page(Document document, Options options) {
        String authors =
                String.join(", ", document.authors().stream().map(Author::fullname).toList());
        String title = document.title().map(Block.Heading::titleRaw).orElse("Untitled");
        return "<!DOCTYPE html>\n"
                + "<html lang=\"en\">\n"
                + "<head>\n"
                + "<meta charset=\"utf-8\"/>\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"/>\n"
                + "<title>"
                + escape(title)
                + "</title>\n"
                + (authors.isEmpty()
                        ? ""
                        : "<meta name=\"author\" content=\"" + escapeAttribute(authors) + "\"/>\n")
                + "</head>\n"
                + "<body>\n"
                + convert(document, options)
                + "</body>\n"
                + "</html>\n";
    }

    private void document(Document document) {
        List<Block> body = new ArrayList<>(document.blocks());
        document.title()
                .ifPresent(
                        title -> {
                            body.removeIf(block -> block == title);
                            out.append("<h1>")
                                    .append(inlines(title.title(), title.titleRaw()))
                                    .append("</h1>\n");
                            details(body.stream().filter(HtmlConverter::isHeaderLine).toList());
                            body.removeIf(HtmlConverter::isHeaderLine);
                        });
        sections(body, 1);
    }

    private static boolean isHeaderLine(Block block) {
        return block instanceof Block.AuthorLine || block instanceof Block.RevisionLine;
    }

    /** The byline: who wrote the document, and which revision of it this is. */
    private void details(List<Block> lines) {
        List<String> spans = new ArrayList<>();
        for (Block line : lines) {
            switch (line) {
                case Block.AuthorLine authors -> {
                    for (Author author : authors.authors()) {
                        detail(spans, "author", escape(author.fullname()));
                        detail(spans, "email", address(author.address()));
                    }
                }
                case Block.RevisionLine revision -> {
                    detail(spans, "revnumber", prefixed("version ", revision.number()));
                    detail(spans, "revdate", prefixed("", revision.date()));
                    detail(spans, "revremark", prefixed("", revision.remark()));
                }
                default -> {}
            }
        }
        if (!spans.isEmpty()) {
            out.append("<div class=\"details\">\n");
            out.append(String.join("<br/>\n", spans));
            out.append("\n</div>\n");
        }
    }

    private static void detail(List<String> spans, String styleClass, String html) {
        if (html != null) {
            spans.add("<span class=\"" + styleClass + "\">" + html + "</span>");
        }
    }

    private static String prefixed(String prefix, String text) {
        return text == null ? null : escape(prefix + text);
    }

    /** An author's address, linked when it is an email address or a web page. */
    private static String address(String address) {
        if (address == null) {
            return null;
        }
        boolean web = address.startsWith("https://") || address.startsWith("http://");
        boolean mail = address.matches("[^\\s@:/]+@[^\\s@:/]+");
        if (!web && !mail) {
            return escape(address);
        }
        return "<a href=\"" + escapeAttribute((mail ? "mailto:" : "") + address) + "\">"
                + escape(address) + "</a>";
    }

    /**
     * Rebuilds the section tree from the flat block list, the same way the ASG projection does,
     * and nests each section in a div that says its level.
     *
     * <p>A heading is a heading; a <em>section</em> is a heading plus everything under it. The
     * model keeps the list flat because that is what the source is, so both consumers that need
     * the tree have to rebuild it.
     */
    private void sections(List<Block> blocks, int depth) {
        int i = 0;
        while (i < blocks.size()) {
            Block block = blocks.get(i);
            if (block instanceof Block.Heading heading
                    && !heading.isDiscrete()
                    && heading.level() > 0) {
                int end = i + 1;
                while (end < blocks.size()) {
                    if (blocks.get(end) instanceof Block.Heading next
                            && !next.isDiscrete()
                            && next.level() > 0
                            && next.level() <= heading.level()) {
                        break;
                    }
                    end++;
                }
                section(heading, blocks.subList(i + 1, end), depth);
                i = end;
                continue;
            }
            if (!(block instanceof Block.AttributeEntry)) {
                block(block);
            }
            i++;
        }
    }

    private void section(Block.Heading heading, List<Block> body, int depth) {
        int level = Math.min(6, Math.max(1, heading.level()));
        out.append("<div class=\"sect")
                .append(level)
                .append("\" id=\"")
                .append(escapeAttribute(idFor(heading)))
                .append("\">\n");
        out.append("<h")
                .append(level + 1)
                .append('>')
                .append(inlines(heading.title(), heading.titleRaw()))
                .append("</h")
                .append(level + 1)
                .append(">\n");
        out.append("<div class=\"sectionbody\">\n");
        sections(body, depth + 1);
        out.append("</div>\n</div>\n");
    }

    /**
     * The section's own id, or one derived from its title.
     *
     * <p>Generating an id is an HTML concern and stays here: the ASG reports only what the
     * document declared, and a link inside a page has to go somewhere. The scheme is Asciidoctor's
     * — lower case, runs of anything else collapsed to {@code _}, a leading {@code _} — with a
     * counter appended when two titles collide.
     */
    private String idFor(Block.Heading heading) {
        String declared = heading.meta().id();
        if (declared != null) {
            // Remembered too, so a generated id cannot later collide with a declared one.
            usedIds.add(declared);
            return declared;
        }
        String slug = heading.titleRaw().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        String id = "_" + (slug.isEmpty() ? "section" : slug);
        String unique = id;
        for (int n = 2; !usedIds.add(unique); n++) {
            unique = id + "_" + n;
        }
        return unique;
    }

    private void block(Block block) {
        if (!admonition(block)) {
            blockBody(block);
        }
    }

    /** One block, taking its style at face value. The admonition check has already happened. */
    private void blockBody(Block block) {
        switch (block) {
            case Block.Literal literal ->
                    out.append("<pre>").append(escape(literal.text())).append("</pre>\n");
            case Block.Paragraph paragraph -> {
                if (!paragraph.lines().isEmpty()) {
                    out.append("<p")
                            .append(classes(paragraph, null))
                            .append('>')
                            .append(inlines(paragraph.inlines(), paragraph.text()))
                            .append("</p>\n");
                }
            }
            case Block.Heading heading -> {
                // A discrete heading, or one reached outside the section walk: no section wrapper,
                // because it deliberately opens nothing.
                int level = Math.min(6, Math.max(1, heading.level() + 1));
                String id = heading.meta().id();
                out.append("<h").append(level);
                if (id != null) {
                    out.append(" id=\"").append(escapeAttribute(id)).append('"');
                }
                out.append('>')
                        .append(inlines(heading.title(), heading.titleRaw()))
                        .append("</h")
                        .append(level)
                        .append(">\n");
            }
            case Block.Delimited delimited -> delimited(delimited);
            case Block.ListBlock list -> list(list);
            case Block.DList list -> dlist(list);
            case Block.Break aBreak -> out.append(switch (aBreak.kind()) {
                case THEMATIC -> "<hr/>\n";
                case PAGE -> "<div class=\"page-break\"></div>\n";
            });
            case Block.Macro macro -> macro(macro);
            case Block.AuthorLine line -> details(List.of(line));
            case Block.RevisionLine line -> details(List.of(line));
            case Block.AttributeEntry ignored -> {}
            case Block.LineComment ignored -> {}
        }
    }

    /**
     * Renders {@code [NOTE]} and its four siblings, and says whether it did.
     *
     * <p>Two spellings: a style, which turns a paragraph or an example block into an admonition,
     * and a label, {@code NOTE: text}, which only a paragraph has. The style wins when both are
     * there, and the label is then text. Handling them before the switch is what keeps that in one
     * place.
     */
    private boolean admonition(Block block) {
        String style = block.meta().style();
        boolean styled = style != null && ADMONITIONS.contains(style);
        String label = styled ? null : label(block);
        if (!styled && label == null) {
            return false;
        }
        String name = styled ? style : label.substring(0, label.indexOf(':'));
        String kind = name.toLowerCase(java.util.Locale.ROOT);
        out.append("<div").append(classes(block, "admonitionblock " + kind)).append(">\n");
        titled(block.meta().title());
        out.append("<div class=\"icon\">").append(escape(name.charAt(0) + kind.substring(1)))
                .append("</div>\n<div class=\"content\">\n");
        switch (block) {
            case Block.Paragraph paragraph -> tag("p", admonitionText(paragraph, label));
            case Block.Delimited delimited -> delimited.blocks().forEach(this::block);
            // Anything else styled as an admonition renders as itself inside the wrapper, through
            // the body path, which is what keeps this from recursing back into the check.
            default -> blockBody(block);
        }
        out.append("</div>\n</div>\n");
        return true;
    }

    /** The label a paragraph starts with, up to the text it labels, or {@code null}. */
    private static String label(Block block) {
        if (!(block instanceof Block.Paragraph paragraph) || paragraph.lines().isEmpty()) {
            return null;
        }
        String style = block.meta().style();
        if (style != null && PARAGRAPH_STYLES.contains(style)) {
            return null;
        }
        // Asked of the source line, so an attribute's value cannot make an admonition.
        Matcher matcher = ADMONITION_LABEL.matcher(paragraph.lines().get(0));
        if (!matcher.find()) {
            return null;
        }
        // The label has to be text as well: in `NOTE: +` the space belongs to a line break.
        List<Inline> inlines = paragraph.inlines();
        boolean text = inlines.isEmpty()
                || inlines.get(0) instanceof Inline.Text first
                        && first.value().startsWith(matcher.group());
        return text ? matcher.group() : null;
    }

    private String admonitionText(Block.Paragraph paragraph, String label) {
        int skip = label == null ? 0 : label.length();
        List<Inline> inlines = paragraph.inlines();
        if (skip > 0 && !inlines.isEmpty()) {
            Inline.Text first = (Inline.Text) inlines.get(0); // label() made sure

            inlines = new ArrayList<>(inlines);
            inlines.set(0, new Inline.Text(first.value().substring(skip), null));
        }
        return inlines(inlines, paragraph.text().substring(skip));
    }

    private void delimited(Block.Delimited block) {
        String title = block.meta().title();
        switch (block.kind()) {
            case LISTING -> {
                AttrList attrs = block.meta().attrs();
                String language = attrs == null ? null : attrs.positional().size() > 1 ? attrs.positional().get(1) : null;
                titled(title);
                out.append("<pre><code");
                if (language != null) {
                    out.append(" class=\"language-").append(escapeAttribute(language)).append('"');
                }
                out.append('>').append(escape(String.join("\n", block.rawLines()))).append("</code></pre>\n");
            }
            case LITERAL -> {
                titled(title);
                tag("pre", escape(String.join("\n", block.rawLines())));
            }
            case PASSTHROUGH ->
                    out.append(passthrough.apply(String.join("\n", block.rawLines()))).append('\n');
            case COMMENT -> {}
            case TABLE -> table(block);
            case QUOTE -> wrap("blockquote", title, block.blocks());
            case EXAMPLE, SIDEBAR, OPEN ->
                    wrapDiv(block.kind().asgName(), title, block.blocks());
        }
    }

    private void wrap(String tag, String title, List<Block> children) {
        titled(title);
        out.append('<').append(tag).append(">\n");
        children.forEach(this::block);
        out.append("</").append(tag).append(">\n");
    }

    private void wrapDiv(String styleClass, String title, List<Block> children) {
        titled(title);
        out.append("<div class=\"").append(styleClass).append("\">\n");
        children.forEach(this::block);
        out.append("</div>\n");
    }

    /**
     * Renders the pipe-delimited table.
     *
     * <p>A table's cells are one stream, not one row per line: the source may put a whole row on
     * one line or each cell on its own, and it is the column count that decides where a row ends.
     * That count comes from {@code cols} when it is given, and otherwise from the first line —
     * which is the same rule the AsciiDoc syntax uses.
     *
     * <p>Cell content is escaped text, not markup. The model keeps a table verbatim, because the
     * ASG has no table shape to hold a parsed one; when the schema grows one, the parser will
     * model cells and this will render them.
     */
    /**
     * A table, from the reading the parser made of it.
     *
     * <p>This used to guess: split every line on {@code |}, ignore spans, styles, escapes and
     * formats, and hope. It now renders {@link TableStructure}, the same reading the ASG
     * projection emits, so HTML and JSON cannot disagree about what a table says.
     */
    private void table(Block.Delimited block) {
        TableStructure structure = block.table();
        if (structure == null) {
            return; // not a table after all; nothing to render
        }
        titled(block.meta().title());
        out.append("<table>\n");

        if (!structure.columns().isEmpty()) {
            out.append("<colgroup>\n");
            for (TableStructure.TableColumn column : structure.columns()) {
                out.append("<col style=\"width: ").append(trim(column.percent())).append("%;\">\n");
            }
            out.append("</colgroup>\n");
        }

        section("thead", structure, TableStructure.RowVariant.HEAD);
        section("tbody", structure, TableStructure.RowVariant.BODY);
        section("tfoot", structure, TableStructure.RowVariant.FOOT);
        out.append("</table>\n");
    }

    private void section(String tag, TableStructure structure, TableStructure.RowVariant variant) {
        List<TableStructure.TableRow> rows = structure.rows().stream()
                .filter(row -> row.variant() == variant)
                .toList();
        if (rows.isEmpty()) {
            return;
        }
        out.append('<').append(tag).append(">\n");
        for (TableStructure.TableRow row : rows) {
            out.append("<tr>");
            for (TableStructure.TableCell cell : row.cells()) {
                cell(cell, variant);
            }
            out.append("</tr>\n");
        }
        out.append("</").append(tag).append(">\n");
    }

    private void cell(TableStructure.TableCell cell, TableStructure.RowVariant variant) {
        // A header row makes every cell a header cell; so does the h style, wherever it stands.
        boolean header = variant == TableStructure.RowVariant.HEAD
                || cell.style() == TableStructure.CellStyle.HEADER;
        String tag = header ? "th" : "td";
        out.append('<').append(tag);
        if (cell.colspan() > 1) {
            out.append(" colspan=\"").append(cell.colspan()).append('"');
        }
        if (cell.rowspan() > 1) {
            out.append(" rowspan=\"").append(cell.rowspan()).append('"');
        }
        out.append(" class=\"halign-").append(cell.halign().asgName())
                .append(" valign-").append(cell.valign().asgName()).append('"');
        out.append('>');
        out.append(body(cell));
        out.append("</").append(tag).append('>');
    }

    private String body(TableStructure.TableCell cell) {
        if (cell.isAsciiDoc()) {
            // A whole document in a cell: render it with a converter of its own, so that nothing
            // it does can disturb the table being written here.
            HtmlConverter nested = new HtmlConverter(passthrough, attributes);
            cell.blocks().forEach(nested::block);
            return nested.out.toString().strip();
        }
        String text = inlines(cell.inlines(), cell.text());
        return switch (cell.style() == null ? TableStructure.CellStyle.NONE : cell.style()) {
            case EMPHASIS -> "<em>" + text + "</em>";
            case STRONG -> "<strong>" + text + "</strong>";
            case MONOSPACED -> "<code>" + text + "</code>";
            case LITERAL -> "<pre>" + escape(cell.text()) + "</pre>";
            default -> text;
        };
    }

    /** {@code 50} rather than {@code 50.0}, and {@code 33.3333} unchanged. */
    private static String trim(double value) {
        return value == Math.rint(value)
                ? String.valueOf((long) value)
                : String.valueOf(value);
    }

    private static boolean hasOption(Block block, String option) {
        AttrList attrs = block.meta().attrs();
        return attrs != null && attrs.options().contains(option);
    }

    /** The declared column count, or {@code 0} when the table does not say. */
    private static int columnCount(Block.Delimited block) {
        AttrList attrs = block.meta().attrs();
        String cols = attrs == null ? null : attrs.named().get("cols");
        if (cols == null || cols.isBlank()) {
            return firstRowWidth(block);
        }
        int count = 0;
        for (String spec : cols.split(",")) {
            // "3*" and "3*~" mean three columns of that shape, not one.
            java.util.regex.Matcher repeat =
                    java.util.regex.Pattern.compile("^\\s*(\\d+)\\*").matcher(spec);
            count += repeat.find() ? Integer.parseInt(repeat.group(1)) : 1;
        }
        return count;
    }

    private static int firstRowWidth(Block.Delimited block) {
        for (String line : block.rawLines()) {
            String trimmed = line.strip();
            if (trimmed.startsWith("|")) {
                return trimmed.substring(1).split("\\|", -1).length;
            }
        }
        return 0;
    }

    private void list(Block.ListBlock list) {
        String tag = list.kind() == ListKind.ORDERED ? "ol" : "ul";
        titled(list.meta().title());
        out.append('<').append(tag).append(">\n");
        for (ListItem item : list.items()) {
            out.append("<li>").append(inlines(item.principalInlines(), item.principal()).strip());
            attachments(item.attachments());
            out.append("</li>\n");
        }
        out.append("</").append(tag).append(">\n");
    }

    private void dlist(Block.DList list) {
        titled(list.meta().title());
        out.append("<dl>\n");
        for (DListItem item : list.items()) {
            List<String> terms = item.terms();
            for (int i = 0; i < terms.size(); i++) {
                List<Inline> parsed =
                        i < item.termInlines().size() ? item.termInlines().get(i) : List.of();
                tagInline("dt", inlines(parsed, terms.get(i)));
                out.append('\n');
            }
            out.append("<dd>").append(inlines(item.principalInlines(), item.principal()).strip());
            attachments(item.attachments());
            out.append("</dd>\n");
        }
        out.append("</dl>\n");
    }

    private void attachments(List<Attachment> attachments) {
        if (attachments.isEmpty()) {
            return;
        }
        out.append('\n');
        attachments.forEach(attachment -> block(attachment.block()));
    }

    private void macro(Block.Macro macro) {
        if (!"image".equals(macro.name())) {
            return;
        }
        AttrList attrs = macro.attrs();
        String alt = attrs.positional().isEmpty() ? "" : attrs.positional().get(0);
        image(out, macro.target(), alt);
        out.append('\n');
    }

    private void image(StringBuilder out, String source, String alt) {
        out.append("<img");
        if (passthrough.allowsImage(source)) {
            out.append(" src=\"").append(escapeAttribute(source)).append('"');
        }
        out.append(" alt=\"").append(escapeAttribute(alt)).append("\"/>");
    }

    /** Opens a link, without a destination when it is one the options do not allow. */
    private void openLink(StringBuilder out, String url) {
        out.append("<a");
        if (passthrough.allowsLink(url)) {
            out.append(" href=\"").append(escapeAttribute(url)).append('"');
        }
        out.append('>');
    }

    /** The role attributes of a block as an HTML class list, or the empty string. */
    private static String classes(Block block, String base) {
        AttrList attrs = block.meta().attrs();
        List<String> roles = attrs == null ? List.of() : attrs.roles();
        if (roles.isEmpty() && base == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(" class=\"");
        if (base != null) {
            out.append(escapeAttribute(base));
        }
        for (String role : roles) {
            if (out.charAt(out.length() - 1) != '"') {
                out.append(' ');
            }
            out.append(escapeAttribute(role));
        }
        return out.append('"').toString();
    }

    private void titled(String title) {
        if (title != null) {
            tag("div class=\"title\"", escape(title));
        }
    }

    /** Renders inline nodes, falling back to the escaped raw text when there are none. */
    private String inlines(List<Inline> inlines, String raw) {
        if (inlines.isEmpty()) {
            return escape(raw);
        }
        StringBuilder out = new StringBuilder();
        for (Inline inline : inlines) {
            inline(out, inline);
        }
        return out.toString();
    }

    private void inline(StringBuilder out, Inline inline) {
        switch (inline) {
            case Inline.Text text -> out.append(escape(text.value()));
            case Inline.Escaped escaped -> out.append(escape(escaped.value()));
            // A passthrough is exactly the markup that must not be escaped.
            case Inline.Passthrough pass -> out.append(passthrough.apply(pass.value()));
            case Inline.AttributeRef ref -> out.append(escape(ref.raw()));
            case Inline.LineBreak ignored -> out.append("<br/>");
            case Inline.Span span -> {
                String tag = tagOf(span.variant());
                out.append('<').append(tag).append('>');
                span.inlines().forEach(child -> inline(out, child));
                out.append("</").append(tag).append('>');
            }
            case Inline.Ref ref -> ref(out, ref);
            case Inline.Macro macro -> inlineMacro(out, macro);
        }
    }

    /**
     * A cross reference, into this page or to the rendering of another document.
     *
     * <p>A document's rendering has the path of its source with {@code relfilesuffix}, else
     * {@code outfilesuffix}, else {@code .html} as its extension, and {@code relfileprefix} in
     * front.
     */
    private void ref(StringBuilder out, Inline.Ref ref) {
        XrefTarget target = XrefTarget.of(ref);
        boolean here =
                target.path() == null
                        || target.toSource() && target.path().equals(attributes.get("docname"));
        String fragment = target.fragment() == null ? "" : target.fragment();
        String file = null;
        if (!here) {
            String suffix =
                    attributes.getOrDefault(
                            "relfilesuffix", attributes.getOrDefault("outfilesuffix", ".html"));
            file = attributes.getOrDefault("relfileprefix", "")
                    + target.path()
                    + (target.toSource() ? suffix : "");
        }
        openLink(out, (here ? "#" : file) + (here || fragment.isEmpty() ? "" : "#") + fragment);
        if (!ref.inlines().isEmpty()) {
            ref.inlines().forEach(child -> inline(out, child));
        } else if (!here) {
            out.append(escape(file));
        } else {
            out.append(escape(fragment.isEmpty() ? "[^top]" : fragment));
        }
        out.append("</a>");
    }

    private void inlineMacro(StringBuilder out, Inline.Macro macro) {
        String label = macro.label();
        switch (macro.name()) {
            case "link" -> {
                openLink(out, macro.target());
                out.append(escape(label == null || label.isEmpty() ? macro.target() : label))
                        .append("</a>");
            }
            case "image" -> image(out, macro.target(), label == null ? "" : label);
            case "kbd" -> tagged(out, "kbd", label == null ? macro.target() : label);
            case "btn" -> tagged(out, "b", label == null ? macro.target() : label);
            case "footnote" -> tagged(out, "sup", label == null ? "" : label);
            // Anything else is a macro we have no rendering for; its source is the honest answer.
            default -> out.append(escape(macro.raw()));
        }
    }

    private static void tagged(StringBuilder out, String tag, String body) {
        out.append('<').append(tag).append('>').append(escape(body)).append("</").append(tag).append('>');
    }

    private static String tagOf(com.calpano.adoc.model.SpanVariant variant) {
        return switch (variant) {
            case STRONG -> "strong";
            case EMPHASIS -> "em";
            case MONOSPACE -> "code";
            case MARK -> "mark";
            case SUBSCRIPT -> "sub";
            case SUPERSCRIPT -> "sup";
        };
    }

    private void tag(String tag, String body) {
        String name = tag.split(" ", 2)[0];
        out.append('<').append(tag).append('>').append(body).append("</").append(name).append(">\n");
    }

    private void tagInline(String tag, String body) {
        out.append('<').append(tag).append('>').append(body).append("</").append(tag).append('>');
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String escapeAttribute(String text) {
        return escape(text).replace("\"", "&quot;");
    }
}
