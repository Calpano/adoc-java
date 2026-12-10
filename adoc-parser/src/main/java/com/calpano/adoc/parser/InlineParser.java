package com.calpano.adoc.parser;

import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.MacroForm;
import com.calpano.adoc.model.PassthroughForm;
import com.calpano.adoc.model.RefForm;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.SpanForm;
import com.calpano.adoc.model.SpanVariant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The inline parser: the third of the four grammars, run on a block's principal text.
 *
 * <p>Scannerless recursive descent with PEG ordered choice, exactly like the block parser. At each
 * position the constructs are tried in a fixed order and the first that matches wins; a construct
 * that does not close is not a construct, and its opening delimiter stays plain text. That single
 * rule is what makes the parser total: any input produces a node list, and no input is discarded.
 *
 * <p>Constrained spans are context-sensitive on the characters <em>around</em> the delimiter, so
 * the parser works on absolute positions in the whole principal text rather than on a copied
 * substring: when it recurses into {@code *_a_*} the inner {@code _} can still see the {@code *}
 * before it, which is what the lab's {@code constrained_left_mark_in_*} rules express.
 *
 * <p>Offsets are absolute in the source buffer, so every node's span indexes the same normalised
 * text the block spans do. A {@code base} of {@link #NO_SOURCE} means the text was not parsed from
 * a buffer, and the nodes then carry no span.
 */
public final class InlineParser {

    /** Passed as {@code base} when the text did not come from a source buffer. */
    public static final int NO_SOURCE = -1;

    /** Characters a backslash can escape. */
    private static final String ESCAPABLE = "*_`#~^+<{\\";

    /** {@code name:target[} — the head of an inline macro. The {@code (?!:)} rejects {@code ::}. */
    private static final Pattern XREF_HEAD = Pattern.compile("(xref):(:[^\\s\\[\\]]*)\\[");

    private static final Pattern MACRO_HEAD =
            Pattern.compile("([a-zA-Z][a-zA-Z0-9_+-]*):(?!:)([^\\s\\[\\]]*)\\[");

    private static final Pattern URL = Pattern.compile("(?:https?|file|ftp|irc)://[^\\s\\[\\]<>]+");

    private static final Pattern ATTRIBUTE_REF =
            Pattern.compile(
                    "\\{((?:counter2?|set):[A-Za-z0-9_][A-Za-z0-9_-]*(?::[^}\\n]*)?|[A-Za-z0-9_][A-Za-z0-9_-]*)\\}");

    /** Schemes that may be written bare, without a {@code link:} prefix. */
    private static final List<String> URL_SCHEMES = List.of("http", "https", "file", "ftp", "irc", "mailto");

    /** Trailing characters an autolink gives back to the surrounding sentence. */
    private static final String URL_TAIL = ",.;:!?\")]'";

    private final String text;
    private final int base;

    private InlineParser(String text, int base) {
        this.text = text;
        this.base = base;
    }

    /**
     * Parses principal text into inline nodes.
     *
     * @param text the block's principal text, with embedded newlines for wrapped lines
     * @param base the absolute offset of {@code text.charAt(0)} in the source buffer, or
     *     {@link #NO_SOURCE}
     */
    public static List<Inline> parse(String text, int base) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        return new InlineParser(text, base).parse(0, text.length());
    }

    /**
     * Parses the text of a paragraph or a list item, leaving out its comment lines as Asciidoctor
     * does: {@code //} lines inside the text are neither text nor an end to it. What is between
     * them is parsed from where it lies, so every span still points into the source.
     */
    public static List<Inline> parseText(String text, int base) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String[] lines = text.split("\n", -1);
        boolean comments = false;
        for (int i = 1; i < lines.length; i++) {
            comments |= isComment(lines[i]);
        }
        if (!comments) {
            return parse(text, base);
        }
        List<Inline> out = new ArrayList<>();
        int offset = 0;
        int runStart = 0;
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0 && isComment(lines[i])) {
                if (!run.isEmpty()) {
                    out.addAll(parse(run.toString(), base == NO_SOURCE ? NO_SOURCE : base + runStart));
                    run.setLength(0);
                }
                offset += lines[i].length() + 1;
                runStart = offset;
                continue;
            }
            run.append(lines[i]);
            // A line's break is text if a line of text follows it, however many comments come first.
            boolean more = false;
            for (int j = i + 1; j < lines.length && !more; j++) {
                more = !isComment(lines[j]);
            }
            if (more) {
                run.append('\n');
            }
            offset += lines[i].length() + 1;
        }
        if (!run.isEmpty()) {
            out.addAll(parse(run.toString(), base == NO_SOURCE ? NO_SOURCE : base + runStart));
        }
        return out;
    }

    private static boolean isComment(String line) {
        return com.calpano.adoc.model.Block.LineComment.isComment(line);
    }

    /** Parses text that did not come from a buffer; the nodes carry no spans. */
    public static List<Inline> parse(String text) {
        return parse(text, NO_SOURCE);
    }

    /** A construct and the position just past it. */
    private record Match(Inline node, int end) {}

    private List<Inline> parse(int from, int to) {
        List<Inline> out = new ArrayList<>();
        int pending = from;
        int i = from;
        while (i < to) {
            Match match = construct(i, to);
            if (match == null) {
                i++;
                continue;
            }
            if (i > pending) {
                out.add(textNode(pending, i));
            }
            out.add(match.node());
            i = match.end();
            pending = i;
        }
        if (to > pending) {
            out.add(textNode(pending, to));
        }
        return out;
    }

    /** Ordered choice. The order is load-bearing: escapes first, passthroughs before spans. */
    private Match construct(int i, int to) {
        char c = text.charAt(i);
        switch (c) {
            case '\\':
                return escaped(i, to);
            case '+':
                return passthrough(i, to);
            case '<':
                return refShorthand(i, to);
            case '{':
                return attributeRef(i, to);
            case '[':
                return attributedSpan(i, to);
            case ' ':
                return lineBreak(i, to);
            default:
                break;
        }
        SpanVariant variant = SpanVariant.ofMark(c);
        if (variant != null) {
            Match span = span(variant, i, to);
            if (span != null) {
                return span;
            }
        }
        if (Character.isLetter(c) && boundaryBefore(i)) {
            return macro(i, to);
        }
        return null;
    }

    // ---------------------------------------------------------------- constructs

    private Match escaped(int i, int to) {
        if (i + 1 >= to || ESCAPABLE.indexOf(text.charAt(i + 1)) < 0) {
            return null;
        }
        String raw = text.substring(i, i + 2);
        return new Match(new Inline.Escaped(raw.substring(1), raw, span(i, i + 2)), i + 2);
    }

    /** {@code +++raw+++}, {@code ++raw++}, {@code +raw+}. The {@code pass:[]} form is a macro. */
    private Match passthrough(int i, int to) {
        for (PassthroughForm form : List.of(PassthroughForm.TRIPLE, PassthroughForm.DOUBLE)) {
            int width = form == PassthroughForm.TRIPLE ? 3 : 2;
            String delimiter = "+".repeat(width);
            if (!startsWith(i, delimiter, to)) {
                continue;
            }
            int close = text.indexOf(delimiter, i + width);
            if (close < 0 || close + width > to || close <= i + width) {
                // Ordered choice backtracks: +++ that never closes may still be ++ that does.
                continue;
            }
            return new Match(
                    new Inline.Passthrough(text.substring(i + width, close), form, span(i, close + width)),
                    close + width);
        }
        if (!constrainedLeft(i, '+') || i + 1 >= to || isSpace(text.charAt(i + 1))) {
            return null;
        }
        for (int j = i + 1; j < to; j++) {
            if (text.charAt(j) == '+' && !isSpace(text.charAt(j - 1)) && constrainedRight(j, '+', to)) {
                return new Match(
                        new Inline.Passthrough(
                                text.substring(i + 1, j), PassthroughForm.SINGLE, span(i, j + 1)),
                        j + 1);
            }
        }
        return null;
    }

    /** A line ending in {@code " +"}: a hard break, not a passthrough that never opened. */
    private Match lineBreak(int i, int to) {
        if (i + 1 >= to || text.charAt(i + 1) != '+') {
            return null;
        }
        if (i + 2 != to && text.charAt(i + 2) != '\n') {
            return null;
        }
        return new Match(new Inline.LineBreak(" +", span(i, i + 2)), i + 2);
    }

    private Match span(SpanVariant variant, int i, int to) {
        char mark = variant.mark();
        if (!variant.hasConstrainedForm()) {
            // ~subscript~ and ^superscript^ are unconstrained and may not contain whitespace.
            int close = closeWithoutSpace(mark, i + 1, to);
            return close < 0
                    ? null
                    : new Match(
                            new Inline.Span(
                                    variant, SpanForm.UNCONSTRAINED, parse(i + 1, close), span(i, close + 1)),
                            close + 1);
        }
        if (i + 1 < to && text.charAt(i + 1) == mark) {
            int close = closeDoubled(mark, i + 2, to);
            return close < 0
                    ? null
                    : new Match(
                            new Inline.Span(
                                    variant, SpanForm.UNCONSTRAINED, parse(i + 2, close), span(i, close + 2)),
                            close + 2);
        }
        if (!constrainedLeft(i, mark) || i + 1 >= to || isSpace(text.charAt(i + 1))) {
            return null;
        }
        for (int j = i + 1; j < to; j++) {
            char c = text.charAt(j);
            if (c == '\\') {
                j++;
                continue;
            }
            int passed = passthroughEnd(j, to);
            if (passed > j) {
                j = passed - 1;
                continue;
            }
            if (c != mark || isSpace(text.charAt(j - 1)) || !constrainedRight(j, mark, to)) {
                continue;
            }
            return new Match(
                    new Inline.Span(variant, SpanForm.CONSTRAINED, parse(i + 1, j), span(i, j + 1)),
                    j + 1);
        }
        return null;
    }

    /**
     * A span with an attribute list in front, {@code [.role]#text#}: the list may not hold a
     * bracket or a line break, and the span must follow it at once. A constrained span asks its
     * left boundary in front of the list. {@code [[} opens an anchor, not this.
     */
    private Match attributedSpan(int i, int to) {
        if (i + 1 >= to || text.charAt(i + 1) == '[') {
            return null;
        }
        int close = i + 1;
        while (close < to && "[]\n".indexOf(text.charAt(close)) < 0) {
            close++;
        }
        if (close >= to || text.charAt(close) != ']' || close == i + 1 || close + 1 >= to) {
            return null;
        }
        SpanVariant variant = SpanVariant.ofMark(text.charAt(close + 1));
        if (variant == null) {
            return null;
        }
        boolean doubled = close + 2 < to && text.charAt(close + 2) == variant.mark();
        if (variant.hasConstrainedForm() && !doubled && !constrainedLeft(i, variant.mark())) {
            return null;
        }
        Match span = span(variant, close + 1, to);
        if (span == null || !(span.node() instanceof Inline.Span inner)) {
            return null;
        }
        return new Match(
                new Inline.Span(
                        inner.variant(),
                        inner.form(),
                        inner.inlines(),
                        span(i, span.end()),
                        AttrList.parse(text.substring(i + 1, close))),
                span.end());
    }

    /** {@code <<id>>} and {@code <<id,text>>}. */
    private Match refShorthand(int i, int to) {
        if (!startsWith(i, "<<", to)) {
            return null;
        }
        int close = text.indexOf(">>", i + 2);
        if (close < 0 || close + 2 > to || close == i + 2) {
            return null;
        }
        String body = text.substring(i + 2, close);
        if (body.indexOf('\n') >= 0 || body.indexOf('<') >= 0) {
            return null;
        }
        // The target starts at once, with a word character or one of #/.:{ -- `<< x >>` is text.
        char first = body.charAt(0);
        if (!(Character.isLetterOrDigit(first) || first == '_' || "#/.:{".indexOf(first) >= 0)) {
            return null;
        }
        int comma = body.indexOf(',');
        String target = (comma < 0 ? body : body.substring(0, comma)).trim();
        if (target.isEmpty()) {
            return null;
        }
        List<Inline> label = comma < 0 ? List.of() : parse(i + 3 + comma, close);
        return new Match(new Inline.Ref(target, RefForm.SHORTHAND, label, span(i, close + 2)), close + 2);
    }

    private Match attributeRef(int i, int to) {
        Matcher matcher = ATTRIBUTE_REF.matcher(text);
        matcher.region(i, to);
        if (!matcher.lookingAt()) {
            return null;
        }
        int end = matcher.end();
        return new Match(
                new Inline.AttributeRef(matcher.group(1), text.substring(i, end), span(i, end)), end);
    }

    /**
     * {@code name:target[attrs]}, a bare URL with or without an attribute list.
     *
     * <p>{@code xref:} and {@code pass:} are not macro nodes: the ASG has a shape for a cross
     * reference and none for a macro, and a passthrough is the same construct however it is
     * spelled.
     */
    private Match macro(int i, int to) {
        Matcher head = MACRO_HEAD.matcher(text);
        head.region(i, to);
        if (!head.lookingAt()) {
            // Only a cross reference's target may start with a colon: xref::page.adoc[].
            head = XREF_HEAD.matcher(text);
            head.region(i, to);
            if (!head.lookingAt()) {
                return autolink(i, to);
            }
        }
        String name = head.group(1);
        String target = head.group(2);
        int open = head.end() - 1;
        int close = attrListEnd(open + 1, to);
        if (close < 0) {
            return autolink(i, to);
        }
        int end = close + 1;
        String raw = text.substring(i, end);
        String attrsRaw = text.substring(open + 1, close);
        AttrList attrs = AttrList.parse(attrsRaw);
        if (URL_SCHEMES.contains(name)) {
            return new Match(
                    new Inline.Macro("link", name + ":" + target, attrs, MacroForm.URL, raw, span(i, end)),
                    end);
        }
        return switch (name) {
            case "xref" ->
                    new Match(
                            new Inline.Ref(target, RefForm.MACRO, parse(open + 1, close), span(i, end)), end);
            case "pass" ->
                    new Match(
                            new Inline.Passthrough(attrsRaw, PassthroughForm.MACRO, span(i, end)), end);
            default ->
                    new Match(
                            new Inline.Macro(name, target, attrs, MacroForm.MACRO, raw, span(i, end)), end);
        };
    }

    private Match autolink(int i, int to) {
        Matcher matcher = URL.matcher(text);
        matcher.region(i, to);
        if (!matcher.lookingAt()) {
            return null;
        }
        int end = matcher.end();
        // A URL at the end of a sentence does not own the full stop.
        while (end > i && URL_TAIL.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        String raw = text.substring(i, end);
        return new Match(
                new Inline.Macro("link", raw, AttrList.parse(""), MacroForm.AUTOLINK, raw, span(i, end)),
                end);
    }

    // ---------------------------------------------------------------- boundaries

    /**
     * Whether a constrained delimiter may open here: at the start, or after a character that is
     * neither part of a word nor the same delimiter.
     */
    private boolean constrainedLeft(int i, char mark) {
        if (i == 0) {
            return true;
        }
        char previous = text.charAt(i - 1);
        return !isWord(previous) && previous != mark;
    }

    /** Whether a constrained delimiter may close here: not followed by a word character. */
    private boolean constrainedRight(int j, char mark, int to) {
        if (j + 1 >= to) {
            return true;
        }
        char next = text.charAt(j + 1);
        return !isWord(next) && next != mark;
    }

    /** Macros may not start inside a word, so {@code ahttp://x} is not a link. */
    private boolean boundaryBefore(int i) {
        return i == 0 || !isWord(text.charAt(i - 1));
    }

    /**
     * The end of the passthrough that starts at {@code j}, or -1. AsciiDoc takes passthroughs out
     * before it looks for formatting, so a span cannot close inside one: in {@code `pass:[`']`}
     * the second backtick is passed through.
     */
    private int passthroughEnd(int j, int to) {
        char c = text.charAt(j);
        Match match = c == '+' ? passthrough(j, to)
                : c == 'p' && startsWith(j, "pass:", to) && boundaryBefore(j) ? macro(j, to)
                : null;
        return match != null && match.node() instanceof Inline.Passthrough ? match.end() : -1;
    }

    private int closeDoubled(char mark, int from, int to) {
        for (int j = from; j + 1 < to; j++) {
            int passed = passthroughEnd(j, to);
            if (passed > j) {
                j = passed - 1;
                continue;
            }
            if (text.charAt(j) == mark && text.charAt(j + 1) == mark) {
                return j > from ? j : -1;
            }
        }
        return -1;
    }

    private int closeWithoutSpace(char mark, int from, int to) {
        for (int j = from; j < to; j++) {
            char c = text.charAt(j);
            if (c == mark) {
                return j > from ? j : -1;
            }
            if (isSpace(c)) {
                return -1;
            }
        }
        return -1;
    }

    /** Where the brackets of a macro close. The text in them may span lines, as in Asciidoctor. */
    private int attrListEnd(int from, int to) {
        for (int j = from; j < to; j++) {
            char c = text.charAt(j);
            if (c == '\\') {
                j++;
            } else if (c == ']') {
                return j;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- helpers

    private boolean startsWith(int i, String s, int to) {
        return i + s.length() <= to && text.startsWith(s, i);
    }

    private Inline.Text textNode(int from, int to) {
        return new Inline.Text(text.substring(from, to), span(from, to));
    }

    private SourceSpan span(int from, int to) {
        return base == NO_SOURCE ? null : new SourceSpan(base + from, base + to);
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n';
    }
}
