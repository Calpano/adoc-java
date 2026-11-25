package com.calpano.adoc.generator;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.Source;

/**
 * Generates {@code .adoc} source from a {@link Document}.
 *
 * <p>Two modes, and the difference between them is the whole point:
 *
 * <ul>
 *   <li>{@link Mode#RENDER} ignores source spans and rebuilds every byte from the model's
 *       structured fields. {@code render(parse(s)).equals(s)} is therefore a real proof that the
 *       model captured every syntactic choice, not merely that it kept a copy of the input.
 *   <li>{@link Mode#SPLICE} copies the original bytes for any subtree that still carries its span,
 *       and renders only what was edited or built in code. This is what gives edits their
 *       locality: touching one node cannot perturb the rest of the file.
 * </ul>
 *
 * <p>Both modes emit LF internally and apply the document's recorded line ending at the end.
 */
public final class AdocWriter {

    public enum Mode {
        /** Rebuild everything from structured fields. Used to prove losslessness. */
        RENDER,
        /** Copy source for unmodified subtrees. Used for editing. */
        SPLICE
    }

    private final Mode mode;
    private final String source;
    private final StringBuilder out = new StringBuilder();

    private AdocWriter(Mode mode, String source) {
        this.mode = mode;
        this.source = source;
    }

    /** Rebuilds the document from its structured fields, ignoring spans. */
    public static String render(Document document) {
        return write(document, Mode.RENDER);
    }

    /** Emits the document, splicing verbatim source for every unmodified subtree. */
    public static String splice(Document document) {
        return write(document, Mode.SPLICE);
    }

    public static String write(Document document, Mode mode) {
        String source = document.sourceText().map(Source::text).orElse(null);
        AdocWriter writer = new AdocWriter(source == null ? Mode.RENDER : mode, source);
        writer.document(document);
        return writer.finish(document);
    }

    private String finish(Document document) {
        String text = out.toString();
        if (!document.finalNewline() && text.endsWith("\n")) {
            text = text.substring(0, text.length() - 1);
        }
        Source src = document.source();
        return src == null ? text : src.lineEnding().apply(text);
    }

    private void document(Document document) {
        for (Block block : document.blocks()) {
            block(block);
        }
        out.append(document.trailingGap());
    }

    private void block(Block block) {
        out.append(block.meta().gapBefore());
        for (MetaLine line : block.meta().lines()) {
            out.append(line.raw()).append('\n');
        }
        if (canSplice(block)) {
            out.append(source, block.span().start(), block.span().end());
            return;
        }
        body(block);
    }

    private void body(Block block) {
        switch (block) {
            case Block.Paragraph paragraph -> lines(paragraph.lines());
            case Block.Literal literal -> lines(literal.lines());
            case Block.Heading heading ->
                    out.append(heading.marker())
                            .append(heading.spaceAfterMarker())
                            .append(heading.titleRaw())
                            .append('\n');
            case Block.AttributeEntry entry -> out.append(entry.raw()).append('\n');
            case Block.AuthorLine line -> out.append(line.raw()).append('\n');
            case Block.RevisionLine line -> out.append(line.raw()).append('\n');
            case Block.LineComment comment -> out.append(comment.raw()).append('\n');
            case Block.Break aBreak -> out.append(aBreak.raw()).append('\n');
            case Block.Macro macro -> out.append(macro.raw()).append('\n');
            case Block.Delimited delimited -> delimited(delimited);
            case Block.ListBlock list -> {
                for (ListItem item : list.items()) {
                    listItem(item);
                }
            }
            case Block.DList list -> {
                for (DListItem item : list.items()) {
                    dlistItem(item);
                }
            }
        }
    }

    private void delimited(Block.Delimited block) {
        out.append(block.openDelimiter()).append('\n');
        if (block.kind().isVerbatim()) {
            lines(block.rawLines());
        } else {
            for (Block child : block.blocks()) {
                block(child);
            }
            out.append(block.innerTrailingGap());
        }
        if (block.closeDelimiter() != null) {
            out.append(block.closeDelimiter()).append('\n');
        }
    }

    private void listItem(ListItem item) {
        out.append(item.gapBefore());
        lines(item.lines());
        attachments(item.attachments());
    }

    private void dlistItem(DListItem item) {
        out.append(item.gapBefore());
        lines(item.lines());
        attachments(item.attachments());
    }

    private void attachments(Iterable<Attachment> attachments) {
        for (Attachment attachment : attachments) {
            out.append(attachment.gapBefore());
            if (attachment.continuationLine() != null) {
                out.append(attachment.continuationLine()).append('\n');
            }
            block(attachment.block());
        }
    }

    private void lines(Iterable<String> lines) {
        for (String line : lines) {
            out.append(line).append('\n');
        }
    }

    private boolean canSplice(Block block) {
        return mode == Mode.SPLICE && source != null && Cleanliness.isClean(block);
    }
}
