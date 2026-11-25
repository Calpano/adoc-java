package com.calpano.adoc.generator;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.ListItem;

/**
 * Decides whether a subtree may be spliced verbatim from source.
 *
 * <p>A node is clean when it still carries the span it was parsed with <em>and</em> every
 * descendant does too. Because the model is immutable and every {@code with…} operation drops the
 * span of the node it rebuilds, "clean" is exactly "untouched since parsing" — there are no dirty
 * flags to keep in sync.
 */
final class Cleanliness {

    private Cleanliness() {}

    static boolean isClean(Block block) {
        if (block.span() == null) {
            return false;
        }
        return switch (block) {
            case Block.Paragraph ignored -> true;
            case Block.Literal ignored -> true;
            case Block.Heading ignored -> true;
            case Block.AttributeEntry ignored -> true;
            case Block.AuthorLine ignored -> true;
            case Block.RevisionLine ignored -> true;
            case Block.LineComment ignored -> true;
            case Block.Break ignored -> true;
            case Block.Macro ignored -> true;
            case Block.Delimited delimited -> delimited.blocks().stream().allMatch(Cleanliness::isClean);
            case Block.ListBlock list -> list.items().stream().allMatch(Cleanliness::isClean);
            case Block.DList list -> list.items().stream().allMatch(Cleanliness::isClean);
        };
    }

    private static boolean isClean(ListItem item) {
        return item.span() != null && item.attachments().stream().allMatch(Cleanliness::isClean);
    }

    private static boolean isClean(DListItem item) {
        return item.span() != null && item.attachments().stream().allMatch(Cleanliness::isClean);
    }

    private static boolean isClean(Attachment attachment) {
        return isClean(attachment.block());
    }
}
