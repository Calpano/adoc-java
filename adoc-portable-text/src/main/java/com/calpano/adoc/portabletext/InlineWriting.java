package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.MarksTree;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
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

    private static final Pattern RISKY = Pattern.compile("[*_`#^~+\\\\{}<>&\\[\\]@$|]|://|\\(\\(|::|;;|\"");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\x00-\\x1f!-/:-@\\[-`{-~\\x7f]");
    private static final Pattern APOSTROPHE = Pattern.compile("(?<=[\\p{L}\\p{N}])’(?=\\p{L})");
    private static final Map<String, String> REPLACED = Map.of("'", "&#8217;", "...", "&#8230;&#8203;", "(C)", "&#169;",
            "(R)", "&#174;", "(TM)", "&#8482;", "->", "&#8594;", "=>", "&#8658;", "<-", "&#8592;", "<=", "&#8656;");
    private static final Pattern DOUBLE = Pattern.compile("([_*`#])(?=\\1)");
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
    private static final Pattern PLAIN_PATH = Pattern.compile("#?[\\w./$-]+(?:#[\\w.-]*)?");

    private final Writing writing;
    private final Care care;
    private final String path;
    private final String hardBreak;
    /** The footnotes in this that can be referred to. */
    private final List<String> defined = new ArrayList<>();
    /** How many macros' brackets this is in, in which a bracket of the text would end the macro. */
    private int brackets;
    /** How many signs of code this is in. */
    private int coded;
    /** How many texts this is in of which nothing is to be replaced. */
    private int literal;
    /** How many signs this is in between which no space can be. */
    private int narrow;

    InlineWriting(Writing writing, Care care, String path) {
        this(writing, care, path, writing.renderers().hardBreak() == null ? " +\n" : writing.renderers().hardBreak());
    }

    InlineWriting(Writing writing, Care care, String path, String hardBreak) {
        this.writing = writing;
        this.care = care;
        this.path = path;
        this.hardBreak = hardBreak;
    }

    /** What is in a cell that is monospaced, and so in code. */
    String writeCode(Block block) {
        coded++;
        String text = write(block, false);
        coded--;
        return text;
    }

    /** @param oneLine whether the text must not have a line end */
    String write(Block block, boolean oneLine) {
        String out = write(MarksTree.of(withRoles(Canonical.of(block)), true), new StringBuilder(), oneLine);
        if (out.length() == 0) {
            return "{empty}";
        }
        String text = out;
        if (text.endsWith("\n")) {
            text += "{empty}";
        }
        // Brackets around a line would be attributes of a block.
        if (care.guardsLines()) {
            text = (text.startsWith("[") ? "{empty}" : "") + text.replace("\n[", "\n{empty}[");
        }
        // Space at the start means a literal paragraph, and at the end of a line it is cut off.
        if (text.startsWith(" ") && !hardBreak.equals("\n")) {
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
            List<String> given = child instanceof Span span ? span.marksOrNone() : ((ObjectNode) child).marks();
            if (child instanceof Span || !given.isEmpty()) {
                List<String> roles = new ArrayList<>();
                List<String> marks = new ArrayList<>();
                String of = null;
                int at = -1;
                for (String mark : given) {
                    ObjectNode definition = block.markDef(mark);
                    of = isPhrase(definition) && definition.string("of") != null ? definition.string("of") : of;
                }
                for (String mark : given) {
                    if (mark.equals(of)) {
                        // The annotation has the sign of it.
                        continue;
                    }
                    boolean role = block.markDef(mark) == null && !writing.renderers().marks().containsKey(mark)
                            && (mark.equals("highlight") || !SIGNS.containsKey(mark) && ROLE.matcher(mark).matches());
                    boolean inside = block.markDef(mark) == null && !writing.renderers().marks().containsKey(mark)
                            && (mark.equals("superscript") || mark.equals("subscript"));
                    at = role && at < 0 ? marks.size() : at;
                    (role ? roles : marks).add(inside ? mark + OWN + children.size() : mark);
                }
                if (!roles.isEmpty()) {
                    roles.sort(null);
                    // Where the first of them is, so that they nest as given.
                    marks.add(at, roles.equals(List.of("highlight")) ? "highlight" : "." + String.join(".", roles.stream()
                            .map(role -> ROLES.getOrDefault(role, role)).toList()));
                }
                children.add(child instanceof Span span ? span.withMarks(marks) : ((ObjectNode) child).with("marks", marks));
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

    private static boolean isPhrase(ObjectNode definition) {
        return definition != null && definition.type().equals("phrase")
                && (definition.string("of") == null || SIGNS.containsKey(definition.string("of")))
                && definition.fields().keySet().stream().allMatch(it -> List.of("of", "role", "anchor").contains(it));
    }

    private static String firstText(MarksTree node) {
        return switch (node) {
            case MarksTree.Text text -> text.text();
            case MarksTree.Inline inline -> "x";
            case MarksTree.Marked marked -> marked.type().equals("link") ? "x" : "*";
        };
    }

    /** The sign of a decorator, or nothing. */
    static String sign(String decorator) {
        return SIGNS.getOrDefault(decorator, "");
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
            boolean lineStart = i > 0 || before.length() == 0 || before.charAt(before.length() - 1) == '\n';
            if (i > 0) {
                // Superscript and subscript hold no space, and so no line end, and macros are on one line.
                boolean markup = oneLine || narrow > 0 || brackets > 0;
                String end = markup ? "pass:[<br>]" : hardBreak;
                boolean empty = out.length() == 0
                        ? before.length() == 0 || before.charAt(before.length() - 1) == '\n'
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
        if (atStart && rest.startsWith(" ") && !hardBreak.equals("\n")) {
            start = "{sp}";
            rest = rest.substring(1);
        }
        if (literal > 0) {
            return start + (rest.isEmpty() ? "" : escaped(rest));
        }
        if (care == Care.EVERYTHING) {
            return start + (rest.isEmpty() ? "" : replaced(rest, InlineWriting::pass));
        }
        if (care.guardsWords()) {
            rest = words(rest, care == Care.ALL_WORDS ? PUNCTUATION : RISKY);
        } else {
            rest = ATTRIBUTE.matcher(rest).replaceAll("\\\\{");
            rest = coded > 0 ? typed(rest) : rest;
            rest = brackets > 0 ? rest.replace("]", "\\]") : rest;
        }
        return (atStart && care.guardsLines() && start.isEmpty() ? "{empty}" : start) + rest;
    }

    /** The line as it would be typed, with signs that AsciiDoc makes the characters of. */
    private static String typed(String line) {
        return APOSTROPHE.matcher(line).replaceAll("'").replace("\u2009—\u2009", " -- ").replace("—\u200b", "--")
                .replace("…\u200b", "...");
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
                (run.length() == 0 ? out : run).append(space);
                run.append(word.group());
            } else {
                out.append(run.length() == 0 ? "" : escaped(run.toString())).append(space).append(word.group());
                run.setLength(0);
            }
        }
        return out.append(run.length() == 0 ? "" : escaped(run.toString())).append(line, at, line.length()).toString();
    }

    /** The text with none of its signs meaning anything, but for those that are replaced, which are meant to be. */
    private String escaped(String text) {
        return replaced(text, this::unreplaced);
    }

    private String replaced(String text, UnaryOperator<String> escape) {
        if (literal > 0 || coded > 0) {
            return escape.apply(text);
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        Matcher m = InlineReading.REPLACEABLE.matcher(text);
        while (m.find()) {
            String by = REPLACED.get(m.group());
            int from = m.start();
            int to = m.end();
            if (m.group().equals("--")) {
                boolean spaced = from > at && text.charAt(from - 1) == ' ' && to < text.length() && text.charAt(to) == ' ';
                by = spaced ? "&#8201;&#8212;&#8201;" : "&#8212;&#8203;";
                from -= spaced ? 1 : 0;
                to += spaced ? 1 : 0;
            }
            out.append(from > at ? escape.apply(text.substring(at, from)) : "").append(by);
            at = to;
        }
        return out.append(at < text.length() ? escape.apply(text.substring(at)) : "").toString();
    }

    private String unreplaced(String word) {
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
        if (isPhrase(marked.definition())) {
            String of = marked.definition().string("of");
            return signed(marked, of == null ? "#" : SIGNS.get(of), phrase(marked.definition()), before, next, oneLine);
        }
        if (marked.definition() != null) {
            return annotated(marked, before, oneLine);
        }
        if (marked.type().startsWith(".")) {
            return signed(marked, "#", "[" + marked.type() + "]", before, next, oneLine);
        }
        String sign = SIGNS.get(marked.type());
        return sign == null
                ? noted(marked, Map.of("decorator", marked.type()), before, oneLine)
                : signed(marked, sign, "", before, next, oneLine);
    }

    /** What is marked between comments, where there is no AsciiDoc for the mark. */
    private String noted(MarksTree.Marked marked, Map<String, Object> json, StringBuilder before, boolean oneLine) {
        String start = Writing.comment(InlineReading.NOTE_MARK, json);
        return start + write(marked.children(), new StringBuilder(before).append(start), oneLine)
                + "pass:[" + InlineReading.NOTE_MARK_END + "]";
    }

    private String signed(MarksTree.Marked marked, String sign, String given, StringBuilder before, String next, boolean oneLine) {
        String prefix = given;
        boolean once = sign.equals("^") || sign.equals("~");
        narrow += once ? 1 : 0;
        boolean code = sign.equals("`") && marked.children().stream().allMatch(MarksTree.Text.class::isInstance);
        coded += sign.equals("`") ? 1 : 0;
        String inner = code
                ? code(plain(marked.children()), oneLine)
                : write(marked.children(), new StringBuilder("*"), oneLine);
        coded -= sign.equals("`") ? 1 : 0;
        narrow -= once ? 1 : 0;
        if (inner.isEmpty()) {
            return "";
        }
        // Brackets before a sign would be its attributes.
        if (prefix.isEmpty() && before.length() > 0 && before.charAt(before.length() - 1) == ']') {
            prefix = "{empty}";
        }
        boolean tight = !inner.startsWith(" ") && !inner.endsWith(" ") && !inner.startsWith("{sp}") && !inner.startsWith("\n");
        boolean constrained = tight && !care.guardsWords() && isBoundary(before) && isBoundaryAfter(next)
                && !prefix.equals("{empty}");
        // Superscript and subscript have no other way.
        String signs = once || constrained ? sign : sign + sign;
        return prefix + signs + inner + signs;
    }

    private static String phrase(ObjectNode definition) {
        String role = definition.string("role");
        String anchor = definition.string("anchor");
        return "[" + (anchor == null ? "" : "#" + anchor)
                + (role == null ? "" : "." + String.join(".", role.split(" "))) + "]";
    }

    private static boolean isBoundary(CharSequence before) {
        if (before.length() == 0) {
            return true;
        }
        char c = before.charAt(before.length() - 1);
        return !Rx.isLetterOrDigit(c) && "_:;}\"'`".indexOf(c) < 0;
    }

    private static boolean isBoundaryAfter(String next) {
        return next.isEmpty() || !Rx.isLetterOrDigit(next.charAt(0)) && "_\"'`".indexOf(next.charAt(0)) < 0;
    }

    private String code(String text, boolean oneLine) {
        boolean replaceable = InlineReading.REPLACEABLE.matcher(text).find() && !text.contains("+");
        if (care == Care.PLAIN && !replaceable || text.isEmpty() || text.contains("\n")) {
            return text(text, "*", oneLine);
        }
        return care.ordinal() < Care.ALL_WORDS.ordinal() && !text.contains("+")
                ? care.guardsWords() ? "++" + text + "++" : "+" + text + "+"
                : pass(text);
    }

    private String annotated(MarksTree.Marked marked, StringBuilder before, boolean oneLine) {
        ObjectNode definition = marked.definition();
        String href = definition.string("href");
        if (definition.type().equals("literal") && definition.fields().isEmpty()) {
            literal++;
            String text = write(marked.children(), before, oneLine);
            literal--;
            return text;
        }
        if (definition.type().equals("index-entry") && isAttributes(definition, "attributes")) {
            return indexEntry(marked, before, oneLine);
        }
        boolean link = definition.type().equals("link") && href != null
                && isAttributes(definition, "href", "title", "bare", "macro", "attributes")
                && (definition.get("title") == null || definition.string("title") != null);
        if (!link) {
            Map<String, Object> json = new LinkedHashMap<>(definition.toJson());
            json.remove("_key");
            return noted(marked, json, before, oneLine);
        }
        String title = definition.string("title");
        Map<?, ?> attributes = definition.get("attributes") instanceof Map<?, ?> map ? map : Map.of();
        String shownPlain = plain(marked.children());
        boolean bare = definition.get("bare") instanceof Boolean said ? said : InlineReading.isBare(shownPlain, href);
        boolean macro = "link".equals(definition.string("macro"));
        boolean reference = "xref".equals(definition.string("macro"));
        brackets++;
        String text = write(marked.children(), new StringBuilder("*"), oneLine);
        brackets--;
        boolean url = PLAIN_URL.matcher(href).matches();
        if (url && care == Care.PLAIN && title == null && bare && attributes.isEmpty() && !macro
                && (before.length() == 0 || Character.isWhitespace(before.charAt(before.length() - 1)))) {
            return href;
        }
        text = bare ? "" : text;
        // Without an equals sign there are no attributes, and quotes are text.
        boolean quoted = !text.isEmpty() && (title != null || !attributes.isEmpty()) || PASSED.matcher(text).replaceAll("").contains("=");
        // A quote next to a backtick would be a curly one.
        String shown = !quoted ? text : "\"" + (text.startsWith("`") ? "{empty}" : "") + quotesEscaped(text)
                + (text.endsWith("`") ? "{empty}" : "") + "\"";
        List<String> inBrackets = new ArrayList<>();
        if (!shown.isEmpty()) {
            inBrackets.add(shown);
        }
        if (title != null) {
            inBrackets.add("title=\"" + title.replace("\"", "\\\"").replace("]", "\\]") + "\"");
        }
        attributes.forEach((name, value) -> inBrackets.add(
                ("options".equals(name) ? "opts" : name) + "=" + AttributeLine.macroQuote(String.valueOf(value))));
        String list = "[" + String.join(",", inBrackets) + "]";
        if (bare && attributes.isEmpty() && !macro && Rx.matches(href, "#[^\\[\\]<>,{}\"]+")) {
            return "<<" + href.substring(1) + ">>";
        }
        if (bare && href.equals("#") && !macro) {
            return "xref:#" + list;
        }
        if (bare && href.startsWith("#") && !macro && !href.contains("[") && !href.contains("]")) {
            return "xref:" + ATTRIBUTE.matcher(href.substring(1)).replaceAll("\\\\{") + list;
        }
        boolean path = !care.guardsWords() && !(href.startsWith("#") && writing.isTitle(href.substring(1)));
        if (path && title == null && !macro && href.startsWith("#") && href.length() > 1 && PLAIN_PATH.matcher(href).matches()) {
            return "xref:" + href.substring(1) + list;
        }
        if (care.guardsWords() && title == null && !macro && Rx.matches(href, "#[^\\[\\]<>\\s{#]+") && care != Care.EVERYTHING) {
            return "xref:" + guarded(href.substring(1)) + list;
        }
        if (title == null && reference || title == null && !macro && InlineReading.isSource(href)
                && Rx.matches(href, "[^?\\[\\]#{]+\\.adoc(#[^\\[\\]{]*)?")) {
            return "xref:" + (care.guardsWords() ? guarded(href) : href) + list;
        }
        if (url && isLinkBoundary(before)) {
            return href + list;
        }
        return path && PLAIN_PATH.matcher(href).matches() || url && care.ordinal() < Care.ALL_WORDS.ordinal()
                ? "link:" + href + list
                : "link:++" + href + "++" + list;
    }

    /** An address in which nothing is formatted. */
    private static String guarded(String href) {
        return DOUBLE.matcher(href).replaceAll("$1{empty}").replace("+", "{plus}").replace("^", "{caret}").replace("~", "{tilde}");
    }

    /** Whether the object has no other fields than these, and attributes that are text. */
    private static boolean isAttributes(ObjectNode object, String... fields) {
        return List.of(fields).containsAll(object.fields().keySet()) && (object.get("attributes") == null
                || object.get("attributes") instanceof Map<?, ?> map && map.values().stream().allMatch(String.class::isInstance));
    }

    private String indexEntry(MarksTree.Marked marked, StringBuilder before, boolean oneLine) {
        brackets++;
        String text = write(marked.children(), new StringBuilder("*"), oneLine);
        brackets--;
        if (!(marked.definition().get("attributes") instanceof Map<?, ?> map)) {
            return care == Care.PLAIN ? "((" + text + "))" : "indexterm2:[" + text + "]";
        }
        List<String> all = new ArrayList<>(List.of("\"" + quotesEscaped(text) + "\""));
        map.forEach((name, value) -> all.add(name + "=" + AttributeLine.macroQuote(String.valueOf(value))));
        return "indexterm2:[" + String.join(",", all) + "]";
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
        return before.length() == 0 || " \n".indexOf(before.charAt(before.length() - 1)) >= 0;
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
            case "image" -> {
                for (String src : object.string("src") == null ? List.<String>of() : writing.sources(object.string("src"))) {
                    String macro = "image:" + src + "[" + imageAttributes(object, true) + "]";
                    if (writing.survives(object, macro)) {
                        yield macro;
                    }
                }
                String macro = "image:" + object.string("src") + "[" + imageAttributes(object, true) + ",imagesdir=]";
                yield writing.survives(object, macro) ? macro : carrier(object);
            }
            case "icon" -> checked(object, "icon:" + object.string("name") + "["
                    + String.join(",", named(object.get("attributes"))) + "]");
            case "anchor" -> {
                String text = object.string("text");
                String brackets = "[[" + object.string("anchor") + (text == null ? "" : "," + text) + "]]";
                String macro = "anchor:" + object.string("anchor") + "[" + (text == null ? "" : text.replace("]", "\\]")) + "]";
                // A line with nothing but the brackets is the anchor of a block.
                yield care.guardsLines() ? checked(object, macro, brackets) : checked(object, brackets, macro);
            }
            // It is one only where an item of a bibliography starts.
            case "bibliography-anchor" -> "[[[" + object.string("anchor")
                    + (object.string("text") == null ? "" : "," + object.string("text")) + "]]]";
            case "key" -> checked(object, "kbd:[" + String.join("+", strings(object.get("keys"))).replace("]", "\\]") + "]");
            case "button" -> checked(object, "btn:[" + String.valueOf(object.string("text")).replace("]", "\\]") + "]");
            case "menu" -> {
                List<String> path = strings(object.get("path"));
                yield path.isEmpty() ? carrier(object) : checked(object, "menu:" + path.getFirst() + "["
                        + String.join(" > ", path.subList(1, path.size())).replace("]", "\\]") + "]");
            }
            case "html" -> {
                String html = String.valueOf(object.string("html"));
                String plus = "+++" + html + "+++";
                yield !html.contains("+") && writing.survives(object, plus) ? plus
                        : checked(object, "pass:[" + html.replace("]", "\\]") + "]");
            }
            case "index-term" -> {
                List<String> terms = strings(object.get("terms"));
                boolean plain = terms.stream().allMatch(it -> Rx.matches(it, "[^,\"=()\\[\\]]+"));
                List<String> all = new ArrayList<>(plain ? terms : terms.stream()
                        .map(it -> "\"" + it.replace("\"", "\\\"").replace("]", "\\]") + "\"").toList());
                String macro = "(((" + String.join(", ", all) + ")))";
                all.addAll(named(object.get("attributes")));
                yield object.get("attributes") == null && writing.survives(object, macro) ? macro
                        : checked(object, "indexterm:[" + String.join(",", all) + "]");
            }
            case "math" -> {
                String formula = object.string("formula");
                String notation = object.string("notation");
                String macro = formula == null || !List.of("asciimath", "latexmath").contains(String.valueOf(notation))
                        ? null : notation + ":[" + formula.replace("]", "\\]") + "]";
                String escaped = macro == null ? "" : notation + ":[\\" + formula.replace("]", "\\]") + "]";
                if (macro != null && care == Care.WORDS && writing.survives(object, escaped)) {
                    yield escaped;
                }
                if (macro != null && writing.survives(object, macro)) {
                    yield macro;
                }
                yield macro == null ? carrier(object) : checked(object,
                        notation + ":[+++" + formula.replace("]", "\\]") + "+++]", notation + ":[\\" + formula.replace("]", "\\]") + "]");
            }
            case "footnote" -> {
                if (Boolean.TRUE.equals(object.get("reference"))) {
                    String id = String.valueOf(object.string("anchor"));
                    List<Node> content = object.nodes("content");
                    boolean unresolved = content.size() == 1 && content.getFirst() instanceof Block block
                            && com.calpano.portabletext.PortableText.toPlainText(block).equals(id);
                    yield defined.contains(id) || writing.isFootnote(id) || unresolved ? "footnote:" + id + "[]" : carrier(object);
                }
                if (object.string("anchor") != null) {
                    defined.add(object.string("anchor"));
                }
                String macro = footnote(object, Care.PLAIN);
                yield macro == null ? carrier(object) : macro;
            }
            default -> carrier(object);
        };
    }

    /** The macro for a footnote, or {@code null} when there is none that is read as it. */
    String footnote(ObjectNode object, Care least) {
        List<Node> content = object.nodes("content");
        if (content.size() == 1 && content.getFirst() instanceof Block block) {
            String id = object.string("anchor") == null ? "" : object.string("anchor");
            for (Care each : Care.values()) {
                InlineWriting inner = new InlineWriting(writing, each, path);
                inner.brackets++;
                String macro = "footnote:" + id + "[" + inner.write(block, true) + "]";
                if (writing.survives(object, macro)) {
                    return macro;
                }
            }
        }
        return null;
    }

    private String checked(ObjectNode object, String... macros) {
        for (String macro : macros) {
            if (writing.survives(object, macro)) {
                return macro;
            }
        }
        return carrier(object);
    }

    static List<String> strings(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    private static List<String> named(Object attributes) {
        Map<String, Object> all = new LinkedHashMap<>();
        if (attributes instanceof Map<?, ?> map) {
            map.forEach((name, value) -> all.put(String.valueOf(name), value));
        }
        return AttributeLine.named(all);
    }

    static String imageAttributes(ObjectNode object, boolean title) {
        List<String> attributes = new ArrayList<>();
        String alt = object.string("alt");
        if (alt != null) {
            attributes.add(Rx.matches(alt, "[\\w .!?-]+") && !alt.startsWith(" ") && !alt.endsWith(" ")
                    ? alt : "alt=" + quote(alt, title));
        }
        for (String name : title ? List.of("title", "width", "height", "link") : List.of("width", "height", "link")) {
            String value = object.string(name);
            if (value != null) {
                attributes.add(name + "=" + (Rx.matches(value, "[\\w.%-]+") ? value : quote(value, title)));
            }
        }
        if (title) {
            attributes.addAll(named(object.get("attributes")));
            if (object.string("anchor") != null) {
                attributes.add("id=" + AttributeLine.macroQuote(object.string("anchor")));
            }
        }
        return String.join(",", attributes);
    }

    private static String quote(String value, boolean inline) {
        String text = value.replace("\"", "\\\"");
        return "\"" + (inline ? text.replace("]", "\\]") : text) + "\"";
    }

    private String carrier(ObjectNode given) {
        ObjectNode object = given.get("marks") == null ? given : given.with("marks", null);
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
