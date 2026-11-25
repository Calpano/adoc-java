package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.MarksTree;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes the children of a block. It escapes nothing that need not be, and it does not know what need: who
 * asks tries one way after the other until what it gets says the same when it is read.
 */
final class InlineWriting {

    /** How hard to escape, from the way a person would write it. */
    enum Care {
        /** Not at all. */
        PLAIN,
        /** So that no line starts with something that means a block. */
        LINES,
        /** Words with characters that often mean something. */
        WORDS,
        /** Both. */
        LINES_AND_WORDS,
        /** Words with any punctuation. */
        ALL_WORDS,
        /** Everything. */
        EVERYTHING;

        boolean guardsLines() {
            return this == LINES || ordinal() >= LINES_AND_WORDS.ordinal();
        }

        boolean guardsWords() {
            return ordinal() >= WORDS.ordinal();
        }
    }

    private static final Pattern RISKY = Pattern.compile("[*_`#^~+\\\\{}<>&\\[\\]@$|]|://|\\(\\(|::|;;|--|\\.\\.\\.|->|=>|'|\"");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{Punct}\\p{Cntrl}]");
    private static final String OWN = "\0";
    private static final Pattern TERM = Pattern.compile("(?<=[:;])(?=[:;](?:[ \t]|$))");
    private static final Pattern PASSED = Pattern.compile("pass:c\\[(?:[^\\]\\\\]|\\\\.)*\\]|\\+\\+.*?\\+\\+");
    private static final Pattern WORD = Pattern.compile("[^ ]+");
    private static final Pattern ATTRIBUTE = Pattern.compile("\\{(?=[\\w])");
    private static final Map<String, String> SIGNS = Map.of(
            "strong", "*", "em", "_", "code", "`", "highlight", "#", "superscript", "^", "subscript", "~");
    private static final Map<String, String> ROLES = Map.of("underline", "underline", "strike-through", "line-through");
    private static final Pattern ROLE = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");
    private static final Pattern PLAIN_URL = Pattern.compile("(?:https?|ftp|irc)://[^\\s\\[\\]<>\"'`*_+#^~{}\\\\]*[\\w/]");
    private static final Pattern PLAIN_PATH = Pattern.compile("#?[\\w./-]+(?:#[\\w.-]*)?");

    private final Writing writing;
    private final Care care;
    private final String path;
    private final String hardBreak;
    /** How many macros' brackets this is in, in which a bracket of the text would end the macro. */
    private int brackets;
    /** How many signs this is in between which no space can be. */
    private int narrow;

    InlineWriting(Writing writing, Care care, String path) {
        this.writing = writing;
        this.care = care;
        this.path = path;
        String given = writing.renderers().hardBreak();
        hardBreak = given == null ? " +\n" : given;
    }

    /** @param oneLine whether the text must not have a line end */
    String write(Block block, boolean oneLine) {
        String out = write(MarksTree.of(withRoles(Canonical.of(block))), new StringBuilder(), oneLine);
        if (out.isEmpty()) {
            return "{empty}";
        }
        String text = out;
        if (text.endsWith("\n")) {
            text += "{empty}";
        }
        // Space at the start means a literal paragraph, and at the end of a line it is cut off.
        if (text.startsWith(" ")) {
            text = "{sp}" + text.substring(1);
        }
        if (text.endsWith(" ")) {
            text = text.substring(0, text.length() - 1) + "{sp}";
        }
        return text;
    }

    /**
     * The block with the marks that are roles made one, since they all have the same sign, which cannot be
     * within itself. Superscript and subscript, which hold no space, get a name of their own in each span, so
     * that they are inside of all else.
     */
    private Block withRoles(Block block) {
        List<Node> children = new ArrayList<>();
        for (Node child : block.children()) {
            if (child instanceof Span span) {
                List<String> roles = new ArrayList<>();
                List<String> marks = new ArrayList<>();
                for (String mark : span.marksOrNone()) {
                    boolean role = block.markDef(mark) == null && !writing.renderers().marks().containsKey(mark)
                            && (mark.equals("highlight") || !SIGNS.containsKey(mark) && ROLE.matcher(mark).matches());
                    boolean inside = block.markDef(mark) == null && !writing.renderers().marks().containsKey(mark)
                            && (mark.equals("superscript") || mark.equals("subscript"));
                    (role ? roles : marks).add(inside ? mark + OWN + children.size() : mark);
                }
                if (!roles.isEmpty()) {
                    roles.sort(null);
                    marks.add(roles.equals(List.of("highlight")) ? "highlight" : "." + String.join(".", roles.stream()
                            .map(role -> ROLES.getOrDefault(role, role)).toList()));
                }
                children.add(span.withMarks(marks));
            } else {
                children.add(child);
            }
        }
        return block.withChildren(children);
    }

    private String write(List<MarksTree> nodes, StringBuilder before, boolean oneLine) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nodes.size(); i++) {
            StringBuilder context = new StringBuilder(before).append(out);
            String next = i + 1 < nodes.size() ? firstText(nodes.get(i + 1)) : "";
            switch (nodes.get(i)) {
                case MarksTree.Text text -> out.append(text(text.text(), context, oneLine));
                case MarksTree.Inline inline -> out.append(object(inline.object()));
                case MarksTree.Marked marked -> out.append(marked(marked, context, next, oneLine));
            }
        }
        return out.toString();
    }

    private static String firstText(MarksTree node) {
        return switch (node) {
            case MarksTree.Text text -> text.text();
            case MarksTree.Inline inline -> "x";
            case MarksTree.Marked marked -> marked.type().equals("link") ? "x" : "*";
        };
    }

    private static String plain(List<MarksTree> nodes) {
        StringBuilder out = new StringBuilder();
        for (MarksTree node : nodes) {
            switch (node) {
                case MarksTree.Text text -> out.append(text.text());
                case MarksTree.Marked marked -> out.append(plain(marked.children()));
                case MarksTree.Inline inline -> {
                    // It has no text.
                }
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ text

    private String text(String text, CharSequence before, boolean oneLine) {
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            boolean lineStart = i > 0 || before.isEmpty() || before.charAt(before.length() - 1) == '\n';
            if (i > 0) {
                // Superscript and subscript hold no space, and so no line end, and macros are on one line.
                boolean markup = oneLine || narrow > 0 || brackets > 0;
                String end = markup ? "pass:[<br>]" : hardBreak;
                boolean empty = out.isEmpty()
                        ? before.isEmpty() || before.charAt(before.length() - 1) == '\n'
                        : out.charAt(out.length() - 1) == '\n';
                out.append(empty && !markup ? "{empty}" : "").append(end);
            }
            out.append(line(lines[i], lineStart, i + 1 < lines.length || i > 0));
        }
        return out.toString();
    }

    private String line(String line, boolean atStart, boolean one) {
        if (line.isEmpty()) {
            return "";
        }
        String start = "";
        String rest = line;
        if (atStart && rest.startsWith(" ")) {
            start = "{sp}";
            rest = rest.substring(1);
        }
        if (care == Care.EVERYTHING) {
            return start + (rest.isEmpty() ? "" : pass(rest));
        }
        if (care.guardsWords()) {
            rest = words(rest, care == Care.ALL_WORDS ? PUNCTUATION : RISKY);
        } else {
            rest = ATTRIBUTE.matcher(rest).replaceAll("\\\\{");
            rest = brackets > 0 ? rest.replace("]", "\\]") : rest;
        }
        return (atStart && care.guardsLines() && start.isEmpty() ? "{empty}" : start) + rest;
    }

    /** The line with each run of risky words escaped as one. */
    private String words(String line, Pattern risky) {
        StringBuilder out = new StringBuilder();
        StringBuilder run = new StringBuilder();
        int at = 0;
        Matcher word = WORD.matcher(line);
        while (word.find()) {
            String space = line.substring(at, word.start());
            at = word.end();
            if (risky.matcher(word.group()).find()) {
                (run.isEmpty() ? out : run).append(space);
                run.append(word.group());
            } else {
                out.append(run.isEmpty() ? "" : escaped(run.toString())).append(space).append(word.group());
                run.setLength(0);
            }
        }
        return out.append(run.isEmpty() ? "" : escaped(run.toString())).append(line, at, line.length()).toString();
    }

    private String escaped(String word) {
        return word.contains("+") || word.startsWith("\\") || word.endsWith("\\") || care == Care.ALL_WORDS
                ? pass(word) : "++" + word + "++";
    }

    private static String pass(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\\') {
            end--;
        }
        // Two colons before a space are the end of a term, whatever they are in. A backslash would escape the bracket that ends the macro.
        return (end == 0 ? "" : "pass:c[" + TERM.matcher(text.substring(0, end).replace("]", "\\]")).replaceAll("]pass:c[") + "]")
                + (end == text.length() ? "" : "++" + text.substring(end) + "++");
    }

    // ------------------------------------------------------------------ marks

    private String marked(MarksTree.Marked given, StringBuilder before, String next, boolean oneLine) {
        int own = given.mark().indexOf(OWN);
        MarksTree.Marked marked = own < 0
                ? given : new MarksTree.Marked(given.mark().substring(0, own), given.definition(), given.children());
        Renderers.MarkRenderer renderer = writing.renderers().marks().get(marked.type());
        if (renderer != null) {
            return renderer.render(marked.definition(), write(marked.children(), new StringBuilder("*"), oneLine),
                    plain(marked.children()));
        }
        if (marked.definition() != null) {
            return annotated(marked, before, oneLine);
        }
        String sign = SIGNS.get(marked.type());
        String prefix = "";
        if (marked.type().startsWith(".")) {
            prefix = "[" + marked.type() + "]";
            sign = "#";
        } else if (sign == null) {
            writing.lost(Degradation.Type.DECORATOR_DROPPED, "Removed the `" + marked.type()
                    + "` decorator, kept the text: it is no name that AsciiDoc has roles of", plain(marked.children()), path);
            return write(marked.children(), before, oneLine);
        }
        boolean once = sign.equals("^") || sign.equals("~");
        narrow += once ? 1 : 0;
        boolean code = marked.type().equals("code") && marked.children().stream().allMatch(MarksTree.Text.class::isInstance);
        String inner = code
                ? code(plain(marked.children()), oneLine)
                : write(marked.children(), new StringBuilder("*"), oneLine);
        narrow -= once ? 1 : 0;
        if (inner.isEmpty()) {
            return "";
        }
        // Brackets before a sign would be its attributes.
        if (prefix.isEmpty() && !before.isEmpty() && before.charAt(before.length() - 1) == ']') {
            prefix = "{empty}";
        }
        boolean tight = !inner.startsWith(" ") && !inner.endsWith(" ") && !inner.startsWith("{sp}") && !inner.startsWith("\n");
        boolean constrained = tight && !care.guardsWords() && isBoundary(before) && isBoundaryAfter(next)
                && !prefix.equals("{empty}");
        // Superscript and subscript have no other way.
        String signs = once || constrained ? sign : sign + sign;
        return prefix + signs + inner + signs;
    }

    private static boolean isBoundary(CharSequence before) {
        if (before.isEmpty()) {
            return true;
        }
        char c = before.charAt(before.length() - 1);
        return !Character.isLetterOrDigit(c) && "_:;}\"'`".indexOf(c) < 0;
    }

    private static boolean isBoundaryAfter(String next) {
        return next.isEmpty() || !Character.isLetterOrDigit(next.charAt(0)) && "_\"'`".indexOf(next.charAt(0)) < 0;
    }

    private String code(String text, boolean oneLine) {
        if (care == Care.PLAIN || text.isEmpty() || text.contains("\n")) {
            return text(text, "*", oneLine);
        }
        return care.ordinal() < Care.ALL_WORDS.ordinal() && !text.contains("+")
                ? care.guardsWords() ? "++" + text + "++" : "+" + text + "+"
                : pass(text);
    }

    private String annotated(MarksTree.Marked marked, StringBuilder before, boolean oneLine) {
        ObjectNode definition = marked.definition();
        String href = definition.string("href");
        if (!definition.type().equals("link") || href == null) {
            writing.lost(Degradation.Type.ANNOTATION_DROPPED, "Removed the `" + definition.type()
                    + "` annotation, kept its text: there is nothing in AsciiDoc for it", plain(marked.children()), path);
            return write(marked.children(), before, oneLine);
        }
        String title = definition.string("title");
        brackets++;
        String text = write(marked.children(), new StringBuilder("*"), oneLine);
        brackets--;
        boolean url = PLAIN_URL.matcher(href).matches();
        if (url && care == Care.PLAIN && title == null && plain(marked.children()).equals(href)
                && (before.isEmpty() || Character.isWhitespace(before.charAt(before.length() - 1)))) {
            return href;
        }
        // Without an equals sign there are no attributes, and quotes are text.
        boolean quoted = title != null || PASSED.matcher(text).replaceAll("").contains("=");
        // A quote next to a backtick would be a curly one.
        String shown = !quoted ? text : "\"" + (text.startsWith("`") ? "{empty}" : "") + quotesEscaped(text)
                + (text.endsWith("`") ? "{empty}" : "") + "\"";
        String attributes = "[" + shown + (title == null ? "" : ",title=\"" + title.replace("\"", "\\\"").replace("]", "\\]") + "\"") + "]";
        boolean path = !care.guardsWords() && !(href.startsWith("#") && writing.isTitle(href.substring(1)));
        if (path && title == null && href.startsWith("#") && href.length() > 1 && PLAIN_PATH.matcher(href).matches()) {
            return "xref:" + href.substring(1) + attributes;
        }
        if (path && title == null && href.matches("[\\w./-]+\\.adoc(#[\\w.-]*)?")) {
            return "xref:" + href + attributes;
        }
        if (url && isLinkBoundary(before)) {
            return href + attributes;
        }
        return path && PLAIN_PATH.matcher(href).matches() || url && care.ordinal() < Care.ALL_WORDS.ordinal()
                ? "link:" + href + attributes
                : "link:++" + href + "++" + attributes;
    }

    private static String quotesEscaped(String text) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        Matcher passed = PASSED.matcher(text);
        while (passed.find()) {
            out.append(text.substring(at, passed.start()).replace("\"", "\\\"")).append(passed.group());
            at = passed.end();
        }
        return out.append(text.substring(at).replace("\"", "\\\"")).toString();
    }

    private static boolean isLinkBoundary(CharSequence before) {
        return before.isEmpty() || " \n".indexOf(before.charAt(before.length() - 1)) >= 0;
    }

    // ------------------------------------------------------------------ objects

    private String object(ObjectNode object) {
        Renderers.TypeRenderer renderer = writing.renderers().types().get(object.type());
        if (renderer != null) {
            return renderer.render(object, true, writing::nested);
        }
        if (!writing.declares(object.type(), true)) {
            return carrier(object);
        }
        return switch (object.type()) {
            case "image" -> writing.survives(object, image(object)) ? image(object) : carrier(object);
            case "math" -> {
                String formula = object.string("formula");
                String notation = object.string("notation");
                String macro = formula == null || !List.of("asciimath", "latexmath").contains(String.valueOf(notation))
                        ? null : notation + ":[" + formula.replace("]", "\\]") + "]";
                yield macro != null && writing.survives(object, macro) ? macro : carrier(object);
            }
            case "footnote" -> {
                List<Node> content = object.nodes("content");
                if (content.size() == 1 && content.getFirst() instanceof Block block) {
                    for (Care each : Care.values()) {
                        InlineWriting inner = new InlineWriting(writing, each, path);
                        inner.brackets++;
                        String macro = "footnote:[" + inner.write(block, true) + "]";
                        if (writing.survives(object, macro)) {
                            yield macro;
                        }
                    }
                }
                yield carrier(object);
            }
            default -> carrier(object);
        };
    }

    static String image(ObjectNode object) {
        return "image:" + object.string("src") + "[" + imageAttributes(object, true) + "]";
    }

    static String imageAttributes(ObjectNode object, boolean title) {
        List<String> attributes = new ArrayList<>();
        String alt = object.string("alt");
        if (alt != null) {
            attributes.add(alt.matches("[\\w .!?-]+") && !alt.startsWith(" ") && !alt.endsWith(" ")
                    ? alt : "alt=" + quote(alt));
        }
        for (String name : title ? List.of("title", "width", "height", "link") : List.of("width", "height", "link")) {
            String value = object.string(name);
            if (value != null) {
                attributes.add(name + "=" + (value.matches("[\\w.%-]+") ? value : quote(value)));
            }
        }
        return String.join(",", attributes);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\\\"").replace("]", "\\]") + "\"";
    }

    private String carrier(ObjectNode object) {
        Renderers.TypeRenderer unknown = writing.renderers().unknownType();
        return unknown != null
                ? unknown.render(object, true, writing::nested)
                : "[." + Reading.CARRIER_ROLE + "]``" + pass(Json.write(object)) + "``";
    }

    /** A span's text, as AsciiDoc for what holds plain text, such as a title. */
    static Block blockOf(String text) {
        return Block.of("normal", Span.of(text));
    }
}
