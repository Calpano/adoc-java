package com.calpano.adoc.model;

import java.util.List;
import java.util.Optional;

/**
 * A whole AsciiDoc document.
 *
 * <p>The block list is flat and complete: the document header is simply the leading run of a
 * level-0 {@link Block.Heading} and the {@link Block.AttributeEntry} blocks that follow it. Keeping
 * it flat is what makes the model a faithful concrete syntax tree; the ASG projection reconstructs
 * the header when it needs one.
 *
 * @param trailingGap whitespace after the last block, kept so the document round-trips
 * @param finalNewline whether the source ended with a newline
 * @param source the buffer spans index into, or {@code null} for a document built in code
 */
public record Document(
        List<Block> blocks, String trailingGap, boolean finalNewline, Source source) {

    public Document {
        blocks = List.copyOf(blocks);
    }

    public static Document of(List<Block> blocks) {
        return new Document(blocks, "", true, null);
    }

    public Optional<Source> sourceText() {
        return Optional.ofNullable(source);
    }

    /** The document title, if the first block is a level-0 heading. */
    public Optional<Block.Heading> title() {
        for (Block block : blocks) {
            if (block instanceof Block.Heading heading) {
                return heading.level() == 0 ? Optional.of(heading) : Optional.empty();
            }
            if (!(block instanceof Block.AttributeEntry) && !(block instanceof Block.LineComment)) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** The authors the header's author line names; empty when it has none. */
    public List<Author> authors() {
        return blocks.stream()
                .filter(Block.AuthorLine.class::isInstance)
                .map(block -> ((Block.AuthorLine) block).authors())
                .findFirst()
                .orElse(List.of());
    }

    /** Attribute entries that appear before the first content block. */
    public List<Block.AttributeEntry> headerAttributes() {
        List<Block.AttributeEntry> found = new java.util.ArrayList<>();
        boolean seenTitle = false;
        for (Block block : blocks) {
            switch (block) {
                case Block.AttributeEntry entry -> found.add(entry);
                case Block.LineComment ignored -> {}
                case Block.AuthorLine ignored -> {}
                case Block.RevisionLine ignored -> {}
                case Block.Heading heading -> {
                    if (heading.level() != 0 || seenTitle) {
                        return List.copyOf(found);
                    }
                    seenTitle = true;
                }
                default -> {
                    return List.copyOf(found);
                }
            }
        }
        return List.copyOf(found);
    }

    public Document withBlocks(List<Block> replacement) {
        return new Document(replacement, trailingGap, finalNewline, source);
    }
}
