package com.calpano.adoc.model;

/**
 * A block attached to a list item: either after a {@code +} continuation line, or a nested list.
 *
 * <p>The gap and the continuation line live here rather than on the attached block, so the block
 * itself stays a plain {@link Block} that could be lifted out or reused.
 */
public record Attachment(String gapBefore, String continuationLine, Block block) {

    public static Attachment nested(String gapBefore, Block block) {
        return new Attachment(gapBefore, null, block);
    }

    public Attachment withBlock(Block replacement) {
        return new Attachment(gapBefore, continuationLine, replacement);
    }

    public boolean isContinuation() {
        return continuationLine != null;
    }
}
