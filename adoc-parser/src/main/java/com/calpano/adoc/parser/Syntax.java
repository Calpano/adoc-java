package com.calpano.adoc.parser;

import com.calpano.adoc.model.DelimiterKind;
import com.calpano.adoc.model.ListKind;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Line-level recognisers.
 *
 * <p>These are deliberately plain: the parser is scannerless and context-sensitive, so a line's
 * meaning depends on where it is asked about. Each recogniser answers one question about one line
 * and nothing more; the ordering that resolves the ambiguities lives in {@link BlockParser}.
 */
final class Syntax {

    private Syntax() {}

    static final Pattern HEADING = Pattern.compile("^(={1,6})([ \\t]+)(.*)$");
    static final Pattern ATTRIBUTE_ENTRY =
            Pattern.compile("^:(!?)([A-Za-z0-9_][A-Za-z0-9_-]*)(!?):(.*)$");
    static final Pattern THEMATIC_BREAK = Pattern.compile("^'{3,}[ \\t]*$");
    static final Pattern PAGE_BREAK = Pattern.compile("^<{3}[ \\t]*$");
    static final Pattern BLOCK_MACRO =
            Pattern.compile("^([a-zA-Z0-9_]+)::([^\\[\\]]*)\\[(.*)\\][ \\t]*$");
    static final Pattern ANCHOR_LINE = Pattern.compile("^\\[\\[([^\\]]+)\\]\\][ \\t]*$");
    static final Pattern ATTR_LINE = Pattern.compile("^\\[(.*)\\][ \\t]*$");
    /**
     * An attribute line as it ends a paragraph, Asciidoctor's {@code BlockAttributeLineRx}:
     * {@code [style]}, {@code [#id]}, {@code []} or an anchor {@code [[id]]}, but not {@code [ ]}.
     */
    static final Pattern BLOCK_ATTRIBUTE_LINE = Pattern.compile(
            "^\\[(?:|[\\p{L}\\p{N}_.#%{,\"'].*|\\[(?:|[\\p{L}_:][\\p{L}\\p{N}_\\-:.]*(?:, *.+)?)\\])\\]$",
            Pattern.UNICODE_CHARACTER_CLASS);
    static final Pattern TITLE_LINE = Pattern.compile("^\\.([^.\\s].*)$");
    static final Pattern DELIMITER = Pattern.compile("^([-.=*_+/])\\1+[ \\t]*$");
    static final Pattern TABLE_DELIMITER = Pattern.compile("^[|!,:]={3,}[ \\t]*$");
    static final Pattern UNORDERED_ITEM = Pattern.compile("^([ \\t]*)(\\*+|-)([ \\t]+)(.*)$");
    static final Pattern ORDERED_ITEM =
            Pattern.compile("^([ \\t]*)(\\.+|[0-9]+\\.|[a-zA-Z]\\.|[IVXivx]+\\))([ \\t]+)(.*)$");
    /** Asciidoctor's {@code CalloutListRx}: {@code <1> text} or {@code <.> text}, not indented. */
    static final Pattern CALLOUT_ITEM = Pattern.compile("^()(<(?:\\d+|\\.)>)([ \\t]+)(.*)$");
    static final Pattern DLIST_ITEM =
            Pattern.compile("^([ \\t]*)(\\S.*?)(:{2,4}|;;)([ \\t].*|[ \\t]*)$");

    /** The delimiter kind this line opens or closes, or {@code null}. */
    static DelimiterKind delimiterKind(Line line) {
        if (TABLE_DELIMITER.matcher(line.text()).matches()) {
            return DelimiterKind.TABLE;
        }
        Matcher matcher = DELIMITER.matcher(line.text());
        if (!matcher.matches()) {
            return null;
        }
        String run = line.text().strip();
        return DelimiterKind.of(run.charAt(0), run.length());
    }

    static boolean isLineComment(Line line) {
        return com.calpano.adoc.model.Block.LineComment.isComment(line.text());
    }

    static boolean isContinuation(Line line) {
        return line.text().strip().equals("+");
    }

    /** A list item marker, or {@code null} if the line does not start one. */
    static ListMarker listMarker(Line line) {
        Matcher unordered = UNORDERED_ITEM.matcher(line.text());
        if (unordered.matches()) {
            return new ListMarker(
                    ListKind.UNORDERED, unordered.group(1), unordered.group(2), unordered.group(3));
        }
        Matcher ordered = ORDERED_ITEM.matcher(line.text());
        if (ordered.matches()) {
            return new ListMarker(
                    ListKind.ORDERED, ordered.group(1), ordered.group(2), ordered.group(3));
        }
        Matcher callout = CALLOUT_ITEM.matcher(line.text());
        if (callout.matches()) {
            return new ListMarker(
                    ListKind.CALLOUT, callout.group(1), callout.group(2), callout.group(3));
        }
        return null;
    }

    /** The description-list marker on this line, or {@code null}. */
    static String dlistMarker(Line line) {
        Matcher matcher = DLIST_ITEM.matcher(line.text());
        return matcher.matches() ? matcher.group(3) : null;
    }

    /**
     * Groups markers that continue the same list. Numeric markers are folded together so that
     * {@code 1.} and {@code 2.} are one list rather than two.
     */
    /**
     * The style of a list marker: items of one list share it. Numbered markers have the style of
     * their numbering -- arabic, lower or upper alpha, lower or upper roman -- as in Asciidoctor,
     * where {@code a.} after {@code 1.} starts a nested list.
     */
    static String markerKey(String marker) {
        return marker.matches("[0-9]+\\.")
                ? "#."
                : marker.matches("[a-z]\\.")
                        ? "a."
                        : marker.matches("[A-Z]\\.")
                                ? "A."
                                : marker.matches("[ivx]+\\)")
                                        ? "i)"
                                        : marker.matches("[IVX]+\\)") ? "I)" : marker.startsWith("<") ? "<#>" : marker;
    }

    record ListMarker(ListKind kind, String indent, String marker, String spaceAfter) {}
}
