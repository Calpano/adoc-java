package com.calpano.adoc.html;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.ListKind;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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
 */
public final class HtmlConverter {

    /** Styles that make a block an admonition rather than what its delimiter says. */
    private static final List<String> ADMONITIONS =
            List.of("NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION");

    private final StringBuilder out = new StringBuilder();
    private final Set<String> usedIds = new LinkedHashSet<>();

    private HtmlConverter() {}

    /** The document as a body fragment. */
    public static String convert(Document document) {
        HtmlConverter converter = new HtmlConverter();
        converter.document(document);
        return converter.out.toString();
    }

    /** The document as a standalone HTML5 page. */
    public static String page(Document document) {
        String title = document.title().map(Block.Heading::titleRaw).orElse("Untitled");
        return "<!DOCTYPE html>\n"
                + "<html lang=\"en\">\n"
                + "<head>\n"
                + "<meta charset=\"utf-8\"/>\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"/>\n"
                + "<title>"
                + escape(title)
                + "</title>\n"
                + "</head>\n"
                + "<body>\n"
                + convert(document)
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
                        });
        sections(body, 1);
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
            case Block.AttributeEntry ignored -> {}
            case Block.LineComment ignored -> {}
        }
    }

    /**
     * Renders {@code [NOTE]} and its four siblings, and says whether it did.
     *
     * <p>An admonition is a style, not a syntax: the same word turns a paragraph and an example
     * block into one, and the ASG agrees — it has a single {@code admonition} node with a
     * {@code variant}. Handling it before the switch is what keeps that in one place.
     */
    private boolean admonition(Block block) {
        String style = block.meta().style();
        if (style == null || !ADMONITIONS.contains(style)) {
            return false;
        }
        String kind = style.toLowerCase(java.util.Locale.ROOT);
        out.append("<div class=\"admonitionblock ").append(kind).append("\">\n");
        titled(block.meta().title());
        out.append("<div class=\"icon\">").append(escape(style.charAt(0) + kind.substring(1)))
                .append("</div>\n<div class=\"content\">\n");
        switch (block) {
            case Block.Paragraph paragraph ->
                    tag("p", inlines(paragraph.inlines(), paragraph.text()));
            case Block.Delimited delimited -> delimited.blocks().forEach(this::block);
            // Anything else styled as an admonition renders as itself inside the wrapper, through
            // the body path, which is what keeps this from recursing back into the check.
            default -> blockBody(block);
        }
        out.append("</div>\n</div>\n");
        return true;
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
            case PASSTHROUGH -> out.append(String.join("\n", block.rawLines())).append('\n');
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
    private void table(Block.Delimited block) {
        List<String> cells = new ArrayList<>();
        int columns = columnCount(block);
        // Where the first blank line fell. A table whose opening row is followed by one is
        // declaring that row a header, which is the convention the syntax uses.
        int cellsBeforeBlank = -1;
        for (String line : block.rawLines()) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                if (cellsBeforeBlank < 0 && !cells.isEmpty()) {
                    cellsBeforeBlank = cells.size();
                }
                continue;
            }
            if (!trimmed.startsWith("|")) {
                continue;
            }
            for (String cell : trimmed.substring(1).split("\\|", -1)) {
                cells.add(cell.strip());
            }
        }
        if (columns <= 0) {
            columns = Math.max(1, cells.size());
        }
        boolean headerRow =
                cellsBeforeBlank == columns
                        || hasOption(block, "header") && cells.size() >= columns;

        titled(block.meta().title());
        out.append("<table>\n");
        int index = 0;
        if (headerRow && cells.size() >= columns) {
            out.append("<thead>\n");
            row(cells.subList(0, columns), "th");
            out.append("</thead>\n");
            index = columns;
        }
        if (index < cells.size()) {
            out.append("<tbody>\n");
            while (index < cells.size()) {
                int end = Math.min(index + columns, cells.size());
                row(cells.subList(index, end), "td");
                index = end;
            }
            out.append("</tbody>\n");
        }
        out.append("</table>\n");
    }

    private void row(List<String> cells, String cellTag) {
        out.append("<tr>");
        for (String cell : cells) {
            tagInline(cellTag, escape(cell));
        }
        out.append("</tr>\n");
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
        out.append("<img src=\"").append(escapeAttribute(macro.target()))
                .append("\" alt=\"").append(escapeAttribute(alt)).append("\"/>\n");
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
    private static String inlines(List<Inline> inlines, String raw) {
        if (inlines.isEmpty()) {
            return escape(raw);
        }
        StringBuilder out = new StringBuilder();
        for (Inline inline : inlines) {
            inline(out, inline);
        }
        return out.toString();
    }

    private static void inline(StringBuilder out, Inline inline) {
        switch (inline) {
            case Inline.Text text -> out.append(escape(text.value()));
            case Inline.Escaped escaped -> out.append(escape(escaped.value()));
            // A passthrough is exactly the markup that must not be escaped.
            case Inline.Passthrough passthrough -> out.append(passthrough.value());
            case Inline.AttributeRef ref -> out.append(escape(ref.raw()));
            case Inline.LineBreak ignored -> out.append("<br/>");
            case Inline.Span span -> {
                String tag = tagOf(span.variant());
                out.append('<').append(tag).append('>');
                span.inlines().forEach(child -> inline(out, child));
                out.append("</").append(tag).append('>');
            }
            case Inline.Ref ref -> {
                out.append("<a href=\"#").append(escapeAttribute(ref.target())).append("\">");
                if (ref.inlines().isEmpty()) {
                    out.append(escape(ref.target()));
                } else {
                    ref.inlines().forEach(child -> inline(out, child));
                }
                out.append("</a>");
            }
            case Inline.Macro macro -> inlineMacro(out, macro);
        }
    }

    private static void inlineMacro(StringBuilder out, Inline.Macro macro) {
        String label = macro.label();
        switch (macro.name()) {
            case "link" ->
                    out.append("<a href=\"")
                            .append(escapeAttribute(macro.target()))
                            .append("\">")
                            .append(escape(label == null || label.isEmpty() ? macro.target() : label))
                            .append("</a>");
            case "image" ->
                    out.append("<img src=\"")
                            .append(escapeAttribute(macro.target()))
                            .append("\" alt=\"")
                            .append(escapeAttribute(label == null ? "" : label))
                            .append("\"/>");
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
