package com.calpano.adoc.html;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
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
 * <p>Inline markup is not yet parsed (milestone M4), so text is emitted escaped and verbatim.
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
                    tag("p", escape(paragraph.text()));
                }
            }
            case Block.Heading heading -> {
                int level = Math.min(6, Math.max(1, heading.level() + 1));
                String id = heading.meta().id();
                out.append("<h").append(level);
                if (id != null) {
                    out.append(" id=\"").append(escapeAttribute(id)).append('"');
                }
                out.append('>').append(escape(heading.titleRaw())).append("</h").append(level).append(">\n");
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
            out.append("<li>").append(escape(item.principal().strip()));
            attachments(item.attachments());
            out.append("</li>\n");
        }
        out.append("</").append(tag).append(">\n");
    }

    private void dlist(Block.DList list) {
        titled(list.meta().title());
        out.append("<dl>\n");
        for (DListItem item : list.items()) {
            for (String term : item.terms()) {
                tagInline("dt", escape(term));
                out.append('\n');
            }
            out.append("<dd>").append(escape(item.principal().strip()));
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
