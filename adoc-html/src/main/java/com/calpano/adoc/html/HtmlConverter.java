package com.calpano.adoc.html;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.ListKind;
import java.util.List;

/**
 * Renders the document model to HTML.
 *
 * <p>Deliberately downstream of everything else: this module depends only on {@code adoc-model},
 * and nothing depends on it, so churn here cannot destabilise the parser. The specification does
 * not mandate any output format, so none of this is normative — it is ours to design.
 *
 * <p>Inline nodes are rendered when the parser produced them; a block built in code carries none,
 * and its text is then escaped and emitted verbatim.
 */
public final class HtmlConverter {

    private final StringBuilder out = new StringBuilder();

    private HtmlConverter() {}

    public static String convert(Document document) {
        HtmlConverter converter = new HtmlConverter();
        converter.document(document);
        return converter.out.toString();
    }

    private void document(Document document) {
        List<Block> blocks = document.blocks();
        for (Block block : blocks) {
            if (block instanceof Block.AttributeEntry) {
                continue;
            }
            block(block);
        }
    }

    private void block(Block block) {
        switch (block) {
            case Block.Paragraph paragraph -> {
                if (!paragraph.lines().isEmpty()) {
                    tag("p", inlines(paragraph.inlines(), paragraph.text()));
                }
            }
            case Block.Heading heading -> {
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

    /** Provisional: renders the common pipe-delimited row form only. */
    private void table(Block.Delimited block) {
        out.append("<table>\n");
        for (String line : block.rawLines()) {
            String trimmed = line.strip();
            if (!trimmed.startsWith("|")) {
                continue;
            }
            out.append("<tr>");
            for (String cell : trimmed.substring(1).split("\\|")) {
                tagInline("td", escape(cell.strip()));
            }
            out.append("</tr>\n");
        }
        out.append("</table>\n");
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
