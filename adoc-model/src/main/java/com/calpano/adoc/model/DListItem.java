package com.calpano.adoc.model;

import java.util.List;

/**
 * One item of a description list.
 *
 * <p>{@code lines} holds the item verbatim: every term line, the line carrying the {@code ::}
 * marker, and any wrapped text. Terms are derived rather than stored split, because a term line
 * may carry the description on the same line and re-splitting it is cheap. The ASG wants one
 * inline sequence per term, so {@code termInlines} is a list of lists, parallel to
 * {@link #terms()}.
 */
public record DListItem(
        String gapBefore,
        String indent,
        String marker,
        List<String> lines,
        List<List<Inline>> termInlines,
        List<Inline> principalInlines,
        List<Attachment> attachments,
        SourceSpan span) {

    public DListItem {
        lines = List.copyOf(lines);
        termInlines = termInlines.stream().map(List::copyOf).toList();
        principalInlines = List.copyOf(principalInlines);
        attachments = List.copyOf(attachments);
    }

    public DListItem(
            String gapBefore,
            String indent,
            String marker,
            List<String> lines,
            List<Attachment> attachments,
            SourceSpan span) {
        this(gapBefore, indent, marker, lines, List.of(), List.of(), attachments, span);
    }

    /** The terms, in order, as written. */
    public List<String> terms() {
        return lines.stream()
                .map(this::termOf)
                .filter(term -> term != null)
                .toList();
    }

    /**
     * The term on one line, or {@code null} for a line that carries no marker and so continues the
     * previous one.
     *
     * <p>Split on this item's own marker rather than on {@code ::}: a description list may be
     * marked {@code ;;}, and looking for a colon in a {@code ;;} item found nothing, left the item
     * with no terms at all, and produced a graph the schema rejects -- {@code dlistItem} requires
     * at least one term.
     */
    private String termOf(String line) {
        int at = markerAt(line);
        return at < 0 ? null : line.substring(0, at).trim();
    }

    /**
     * Where this item's marker stands on a line, or -1: as Asciidoctor's {@code DescriptionListRx}
     * reads it, after a term and before a blank or the end of the line. In
     * {@code `div p::first` is a path} the colons are text, and the line is not a term.
     */
    private int markerAt(String line) {
        int from = 0;
        while (true) {
            int at = line.indexOf(marker, from);
            if (at < 0) {
                return -1;
            }
            int after = at + marker.length();
            boolean ends = after == line.length() || line.charAt(after) == ' ' || line.charAt(after) == '\t';
            if (ends && !line.substring(0, at).isBlank()) {
                return at;
            }
            from = at + 1;
        }
    }

    /** The absolute offset of each term in {@link #terms()}, or an empty list without source. */
    public List<Integer> termStarts() {
        if (span == null) {
            return List.of();
        }
        List<Integer> starts = new java.util.ArrayList<>();
        int offset = span.start();
        for (String line : lines) {
            if (termOf(line) != null) {
                starts.add(offset + (line.length() - line.stripLeading().length()));
            }
            offset += line.length() + 1;
        }
        return List.copyOf(starts);
    }

    /**
     * The absolute offset {@link #rawPrincipal()} starts at, or {@code -1} when there is no source or
     * no description. Mirrors {@link #rawPrincipal()} line for line, so the two cannot drift apart.
     */
    public int principalStart() {
        if (span == null) {
            return -1;
        }
        int offset = span.start();
        boolean started = false;
        for (String line : lines) {
            if (!started) {
                int at = markerAt(line);
                if (at >= 0) {
                    started = true;
                    String rest = line.substring(at + marker.length());
                    if (!rest.isBlank()) {
                        int lead = rest.length() - rest.stripLeading().length();
                        return offset + at + marker.length() + lead;
                    }
                }
                offset += line.length() + 1;
                continue;
            }
            return offset;
        }
        return -1;
    }

    public DListItem withAttachments(List<Attachment> replacement) {
        return new DListItem(
                gapBefore, indent, marker, lines, termInlines, principalInlines, replacement, span);
    }

    public DListItem withInlines(List<List<Inline>> terms, List<Inline> principal) {
        return new DListItem(gapBefore, indent, marker, lines, terms, principal, attachments, span);
    }

    /**
     * The description text: whatever follows the marker on the last term line, plus wrapped lines,
     * without the comment lines among them, which Asciidoctor leaves out of the text.
     */
    public String principal() {
        return principal(true);
    }

    /** The description text as written, comment lines and all, as it lies from {@link #principalStart()} on. */
    public String rawPrincipal() {
        return principal(false);
    }

    private String principal(boolean withoutComments) {
        StringBuilder out = new StringBuilder();
        boolean started = false;
        for (String line : lines) {
            if (!started) {
                int at = markerAt(line);
                if (at >= 0) {
                    String rest = line.substring(at + marker.length());
                    started = true;
                    if (!rest.isBlank()) {
                        out.append(rest.stripLeading());
                    }
                }
                continue;
            }
            if (withoutComments && Block.LineComment.isComment(line)) {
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
