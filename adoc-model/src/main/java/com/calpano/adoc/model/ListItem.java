package com.calpano.adoc.model;

import java.util.List;

/**
 * One item of an ordered or unordered list.
 *
 * <p>{@code lines} holds the item's own lines verbatim, starting with the marker line and
 * including any wrapped continuation lines, so the item round-trips without reconstruction.
 * {@code indent}, {@code marker} and {@code spaceAfterMarker} are the decomposition of the first
 * line that semantic consumers need; {@link #principal()} derives the item's text.
 */
public record ListItem(
        String gapBefore,
        String indent,
        String marker,
        String spaceAfterMarker,
        List<String> lines,
        List<Attachment> attachments,
        SourceSpan span) {

    public ListItem {
        lines = List.copyOf(lines);
        attachments = List.copyOf(attachments);
    }

    /** The item's text, with the marker stripped from the first line. */
    public String principal() {
        if (lines.isEmpty()) {
            return "";
        }
        int prefix = indent.length() + marker.length() + spaceAfterMarker.length();
        StringBuilder out = new StringBuilder(lines.get(0).substring(prefix));
        for (int i = 1; i < lines.size(); i++) {
            out.append('\n').append(lines.get(i));
        }
        return out.toString();
    }

    /** The nesting depth implied by the marker, 1-based. */
    public int level() {
        return marker.endsWith(".") && marker.length() > 1 && Character.isDigit(marker.charAt(0))
                ? 1
                : marker.length();
    }
}
