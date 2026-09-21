package com.calpano.adoc.model;

import java.util.List;

/**
 * One item of a description list.
 *
 * <p>{@code lines} holds the item verbatim: every term line, the line carrying the {@code ::}
 * marker, and any wrapped text. Terms are derived rather than stored split, because a term line
 * may carry the description on the same line and re-splitting it is cheap.
 */
public record DListItem(
        String gapBefore,
        String indent,
        String marker,
        List<String> lines,
        List<Attachment> attachments,
        SourceSpan span) {

    public DListItem {
        lines = List.copyOf(lines);
        attachments = List.copyOf(attachments);
    }

    /** The terms, in order, as written. */
    public List<String> terms() {
        return lines.stream()
                .map(DListItem::termOf)
                .filter(term -> term != null)
                .toList();
    }

    private static String termOf(String line) {
        int marker = line.indexOf("::");
        return marker < 0 ? null : line.substring(0, marker).trim();
    }

    /** The description text: whatever follows the marker on the last term line, plus wrapped lines. */
    public String principal() {
        StringBuilder out = new StringBuilder();
        boolean started = false;
        for (String line : lines) {
            if (!started) {
                int at = line.indexOf(marker);
                if (at >= 0) {
                    String rest = line.substring(at + marker.length());
                    started = true;
                    if (!rest.isBlank()) {
                        out.append(rest.stripLeading());
                    }
                }
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString();
    }
}
