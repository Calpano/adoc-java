package com.calpano.adoc.model;

import java.util.List;

/**
 * One item of an ordered or unordered list.
 *
 * <p>{@code lines} holds the item's own lines verbatim, starting with the marker line and
 * including any wrapped continuation lines, so the item round-trips without reconstruction.
 * {@code indent}, {@code marker} and {@code spaceAfterMarker} are the decomposition of the first
 * line that semantic consumers need; {@link #principal()} derives the item's text, and
 * {@code principalInlines} is that text parsed, empty for an item built in code.
 */
public record ListItem(
        String gapBefore,
        String indent,
        String marker,
        String spaceAfterMarker,
        List<String> lines,
        List<Inline> principalInlines,
        List<Attachment> attachments,
        SourceSpan span) {

    public ListItem {
        lines = List.copyOf(lines);
        principalInlines = List.copyOf(principalInlines);
        attachments = List.copyOf(attachments);
    }

    public ListItem(
            String gapBefore,
            String indent,
            String marker,
            String spaceAfterMarker,
            List<String> lines,
            List<Attachment> attachments,
            SourceSpan span) {
        this(gapBefore, indent, marker, spaceAfterMarker, lines, List.of(), attachments, span);
    }

    /**
     * The item's text, with the marker stripped from the first line and without the comment lines
     * among the rest, which Asciidoctor leaves out of the text without ending it.
     */
    public String principal() {
        return principal(true);
    }

    /** The item's text as written, comment lines and all, as it lies from {@link #principalStart()} on. */
    public String rawPrincipal() {
        return principal(false);
    }

    private String principal(boolean withoutComments) {
        if (lines.isEmpty()) {
            return "";
        }
        int prefix = indent.length() + marker.length() + spaceAfterMarker.length();
        StringBuilder out = new StringBuilder(lines.get(0).substring(prefix));
        for (int i = 1; i < lines.size(); i++) {
            if (!withoutComments || !Block.LineComment.isComment(lines.get(i))) {
                out.append('\n').append(lines.get(i));
            }
        }
        return out.toString();
    }

    /**
     * The checkbox that makes this item a checklist item, {@code [ ]}, {@code [x]} or {@code [*]},
     * with the blanks after it, as written; or {@code null}. Only an unordered item has one. It is
     * syntax, and the item's text starts after it.
     */
    public String checkbox() {
        if (lines.isEmpty() || !(marker.startsWith("*") || marker.equals("-"))) {
            return null;
        }
        String principal = principal();
        if (principal.length() < 4
                || principal.charAt(0) != '['
                || " xX*".indexOf(principal.charAt(1)) < 0
                || principal.charAt(2) != ']'
                || principal.charAt(3) != ' ' && principal.charAt(3) != '\t') {
            return null;
        }
        int end = 3;
        while (end < principal.length() && (principal.charAt(end) == ' ' || principal.charAt(end) == '\t')) {
            end++;
        }
        return end < principal.length() && principal.charAt(end) != '\n' ? principal.substring(0, end) : null;
    }

    /** The absolute offset {@link #rawPrincipal()} starts at, or {@code -1} without source. */
    public int principalStart() {
        return span == null ? -1 : span.start() + indent.length() + marker.length() + spaceAfterMarker.length();
    }

    public ListItem withAttachments(List<Attachment> replacement) {
        return new ListItem(
                gapBefore, indent, marker, spaceAfterMarker, lines, principalInlines, replacement, span);
    }

    public ListItem withPrincipalInlines(List<Inline> parsed) {
        return new ListItem(gapBefore, indent, marker, spaceAfterMarker, lines, parsed, attachments, span);
    }

    /** The nesting depth implied by the marker, 1-based. */
    public int level() {
        // A numbered or a Roman marker says nothing about depth; dots and stars do.
        return marker.endsWith(".") && marker.length() > 1 && Character.isDigit(marker.charAt(0))
                        || marker.endsWith(")")
                        || marker.endsWith(">")
                ? 1
                : marker.length();
    }
}
