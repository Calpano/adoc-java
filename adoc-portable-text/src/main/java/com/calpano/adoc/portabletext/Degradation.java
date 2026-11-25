package com.calpano.adoc.portabletext;

/**
 * Something that a conversion could not keep as it was.
 *
 * @param message for people; it may change
 * @param snippet what it is about, shortened, or {@code null}
 * @param path where it is in the Portable Text, when that is what is converted, or {@code null}
 */
public record Degradation(Type type, String message, String snippet, String path) {

    public enum Type {
        // both ways
        DECORATOR_DROPPED,
        ANNOTATION_DROPPED,
        STYLE_FALLBACK,

        // from AsciiDoc
        LIST_FLATTENED,
        LIST_CONTENT_DETACHED,
        CALLOUT_LIST_FLATTENED,
        TASK_CHECKBOX_STRIPPED,
        TABLE_FLATTENED,
        CELL_STYLE_DROPPED,
        DEFINITION_LIST_FLATTENED,
        CONTAINER_FLATTENED,
        CALLOUT_FALLBACK,
        ATTRIBUTION_TO_TEXT,
        CODE_BLOCK_TO_TEXT,
        MATH_TO_TEXT,
        HTML_BLOCK_TO_TEXT,
        INLINE_HTML_DROPPED,
        HORIZONTAL_RULE_TO_TEXT,
        IMAGE_BLOCK_TO_INLINE,
        IMAGE_INLINE_TO_BLOCK,
        IMAGE_TO_TEXT,
        MEDIA_TO_LINK,
        FOOTNOTE_TO_TEXT,
        MACRO_TO_TEXT,
        INDEX_TERM_DROPPED,
        TITLE_TO_TEXT,
        TITLE_FORMAT_DROPPED,
        ANCHOR_DROPPED,
        ROLE_DROPPED,
        LIST_ATTRIBUTES_DROPPED,
        HEADER_DROPPED,
        PLACEHOLDER_DROPPED,
        FIELDS_DROPPED,
        OBJECT_CARRIER_INVALID,
        OBJECT_TYPE_UNDECLARED,

        // to AsciiDoc
        LIST_ITEM_FALLBACK,
        LIST_LEVEL_CHANGED,
        BLOCK_FIELDS_DROPPED,
        WHITESPACE_TRIMMED,
        TEXT_ALTERED
    }

    static String shorten(String text) {
        String line = Rx.replace(text.strip(), "\\s+", " ");
        if (line.length() <= 40) {
            return line.isEmpty() ? null : line;
        }
        return line.substring(0, Character.isHighSurrogate(line.charAt(38)) ? 38 : 39) + "…";
    }
}
