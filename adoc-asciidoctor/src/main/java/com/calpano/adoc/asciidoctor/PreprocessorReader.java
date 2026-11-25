package com.calpano.adoc.asciidoctor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;

/** {@code PreprocessorReader}: resolves conditionals and includes as lines go by. */
final class PreprocessorReader extends Reader {

    private record Depth(int abs, int curr, int rel) {}

    private record Frame(
            List<String> lines, String file, String dir, String path, int lineno, Depth depth, boolean processLines) {}

    private record Conditional(String target, boolean skip, boolean skipping) {}

    private record Tag(String name, boolean select) {}

    private final Document document;
    private final Deque<Frame> includeStack = new ArrayDeque<>();
    private final Deque<Conditional> conditionals = new ArrayDeque<>();
    private boolean skipping;
    private Depth maxDepth;

    PreprocessorReader(Document document, List<String> data, Cursor cursor) {
        super(List.of(), cursor);
        this.document = document;
        List<String> prepared = new ArrayList<>(data);
        if (document.attributes.get("skip-front-matter") != null) {
            frontMatter(prepared);
        }
        while (!prepared.isEmpty() && prepared.getLast().isEmpty()) {
            prepared.removeLast();
        }
        Collections.reverse(prepared);
        lines = prepared;
        int depth = Str.toInt(document.attributes.get("max-include-depth") == null
                ? 64 : document.attributes.get("max-include-depth"));
        maxDepth = depth > 0 ? new Depth(depth, depth, depth) : null;
    }

    private void frontMatter(List<String> prepared) {
        List<String> matter = skipFrontMatter(prepared);
        if (matter != null) {
            document.attributes.put("front-matter", String.join("\n", matter));
        }
    }

    @Override
    boolean hasMoreLines() {
        return peekLine() != null;
    }

    @Override
    String peekLine(boolean direct) {
        String line = super.peekLine(direct);
        if (line != null) {
            return line;
        }
        if (includeStack.isEmpty()) {
            conditionals.clear();
            return null;
        }
        popInclude();
        return peekLine(direct);
    }

    @Override
    String shift() {
        if (unescapeNextLine) {
            unescapeNextLine = false;
            return super.shift().substring(1);
        }
        return super.shift();
    }

    private void pushInclude(
            List<String> data, String includeFile, String includePath, int line, Attrs attrs) {
        includeStack.push(new Frame(lines, file, dir, path, lineno, maxDepth, processLines));
        file = includeFile;
        dir = Str.dirname(includeFile);
        path = includePath;
        processLines = Document.ASCIIDOC_EXTENSIONS.stream().anyMatch(includeFile::endsWith);
        if (processLines) {
            String key = path.substring(0, Math.max(0, path.lastIndexOf('.')));
            if (attrs.get("partial-option") == null) {
                document.catalog.includes.put(key, true);
            } else {
                document.catalog.includes.putIfAbsent(key, false);
            }
        }
        lineno = line;
        if (maxDepth != null && attrs.has("depth")) {
            int rel = Str.toInt(attrs.get("depth"));
            if (rel > 0) {
                int curr = includeStack.size() + rel;
                if (curr > maxDepth.abs()) {
                    curr = rel = maxDepth.abs();
                }
                maxDepth = new Depth(maxDepth.abs(), curr, rel);
            } else {
                maxDepth = new Depth(maxDepth.abs(), includeStack.size(), 0);
            }
        }
        List<String> prepared = new ArrayList<>(data.size());
        for (String l : data) {
            prepared.add(processLines ? Str.rstrip(l) : Str.chomp(Str.chomp(l, "\n"), "\r"));
        }
        if (document.v20) {
            if (document.attributes.get("skip-front-matter") != null) {
                frontMatter(prepared);
            }
        } else if (attrs.has("skip-front-matter-option")) {
            skipFrontMatter(prepared);
        }
        if (attrs.get("indent") != null) {
            Parser.adjustIndentation(
                    prepared, Str.toInt(attrs.get("indent")), Str.toInt(document.attr("tabsize")));
        }
        if (prepared.isEmpty()) {
            popInclude();
            return;
        }
        if (attrs.has("leveloffset")) {
            String current = document.attr("leveloffset");
            List<String> wrapped = new ArrayList<>();
            wrapped.add(":leveloffset: " + attrs.str("leveloffset"));
            wrapped.add("");
            wrapped.addAll(prepared);
            wrapped.add("");
            wrapped.add(current == null ? ":leveloffset!:" : ":leveloffset: " + current);
            prepared = wrapped;
            lineno -= 2;
        }
        Collections.reverse(prepared);
        lines = prepared;
        lookAhead = 0;
    }

    private void popInclude() {
        Frame frame = includeStack.pop();
        lines = frame.lines();
        file = frame.file();
        dir = frame.dir();
        path = frame.path();
        lineno = frame.lineno();
        maxDepth = frame.depth();
        processLines = frame.processLines();
        lookAhead = 0;
    }

    @Override
    String processLine(String line) {
        if (!processLines) {
            return line;
        }
        if (line.isEmpty()) {
            if (skipping) {
                shift();
                return null;
            }
            lookAhead++;
            return line;
        }
        if (line.endsWith("]") && !line.startsWith("[") && line.contains("::")) {
            Matcher m = line.contains("if") ? Rx.match(Rx.CONDITIONAL, line) : null;
            if (m != null) {
                if (m.group(1) != null) {
                    unescapeNextLine = true;
                    lookAhead++;
                    return line.substring(1);
                }
                conditional(m.group(2), m.group(3), m.group(4), m.group(5));
                shift();
                return null;
            }
            if (skipping) {
                shift();
                return null;
            }
            m = line.startsWith("inc") || line.startsWith("\\inc") ? Rx.match(Rx.INCLUDE, line) : null;
            if (m != null) {
                if (m.group(1) != null) {
                    unescapeNextLine = true;
                    lookAhead++;
                    return line.substring(1);
                }
                if (include(m.group(2), m.group(3))) {
                    return null;
                }
            }
            lookAhead++;
            return line;
        }
        if (skipping) {
            shift();
            return null;
        }
        lookAhead++;
        return line;
    }

    private void conditional(String name, String rawTarget, String delimiter, String text) {
        boolean noTarget = rawTarget.isEmpty();
        String target = rawTarget.toLowerCase(java.util.Locale.ROOT);
        Attrs attrs = document.attributes;
        if (name.equals("endif")) {
            if (text == null && !conditionals.isEmpty()
                    && (noTarget || target.equals(conditionals.peek().target()))) {
                conditionals.pop();
                skipping = !conditionals.isEmpty() && conditionals.peek().skipping();
            }
            return;
        }
        boolean skip = false;
        if (skipping) {
            if (name.equals("ifeval")) {
                if (!noTarget || text == null || !Rx.matches(Rx.EVAL_EXPRESSION, Str.strip(text))) {
                    return;
                }
            } else if (noTarget) {
                return;
            }
        } else {
            switch (name) {
                case "ifdef" -> {
                    if (noTarget) {
                        return;
                    }
                    skip = !(",".equals(delimiter)
                            ? Str.splitAll(target, ",").stream().anyMatch(attrs::has)
                            : "+".equals(delimiter)
                                    ? Str.splitAll(target, "+").stream().allMatch(attrs::has)
                                    : attrs.has(target));
                }
                case "ifndef" -> {
                    if (noTarget) {
                        return;
                    }
                    skip = ",".equals(delimiter)
                            ? Str.splitAll(target, ",").stream().anyMatch(attrs::has)
                            : "+".equals(delimiter)
                                    ? Str.splitAll(target, "+").stream().allMatch(attrs::has)
                                    : attrs.has(target);
                }
                default -> {
                    Matcher m = noTarget && text != null ? Rx.match(Rx.EVAL_EXPRESSION, Str.strip(text)) : null;
                    if (m == null) {
                        return;
                    }
                    skip = !compare(value(m.group(1)), m.group(2), value(m.group(3)));
                }
            }
        }
        if (name.equals("ifeval")) {
            skipping = skipping || skip;
            conditionals.push(new Conditional(null, skip, skipping));
        } else if (text != null) {
            if (!skipping && !skip) {
                replaceNextLine(Str.rstrip(text));
                unshift("");
                if (text.startsWith("include::")) {
                    lookAhead--;
                }
            }
        } else {
            skipping = skipping || skip;
            conditionals.push(new Conditional(target, skip, skipping));
        }
    }

    private Object value(String expression) {
        String val = expression;
        boolean quoted = val.length() > 1
                && (val.startsWith("\"") && val.endsWith("\"") || val.startsWith("'") && val.endsWith("'"));
        if (quoted) {
            val = val.substring(1, document.v20 ? val.length() : val.length() - 1);
        }
        if (val.contains("{")) {
            val = document.subAttributes(val, "drop");
        }
        if (quoted) {
            return val;
        }
        if (val.isEmpty()) {
            return null;
        }
        if (val.equals("true") || val.equals("false")) {
            return val.equals("true");
        }
        if (Str.rstrip(val).isEmpty()) {
            return " ";
        }
        return val.contains(".") ? (Object) Str.toDouble(val) : (Object) Str.toInt(val);
    }

    private static boolean compare(Object left, String operator, Object right) {
        boolean numbers = left instanceof Number && right instanceof Number;
        boolean equal = numbers
                ? ((Number) left).doubleValue() == ((Number) right).doubleValue()
                : java.util.Objects.equals(left, right);
        if (operator.equals("==")) {
            return equal;
        }
        if (operator.equals("!=")) {
            return !equal;
        }
        int order;
        if (numbers) {
            order = Double.compare(((Number) left).doubleValue(), ((Number) right).doubleValue());
        } else if (left instanceof String l && right instanceof String r) {
            order = l.compareTo(r);
        } else {
            return false;
        }
        return switch (operator) {
            case "<" -> order < 0;
            case "<=" -> order <= 0;
            case ">" -> order > 0;
            case ">=" -> order >= 0;
            default -> false;
        };
    }

    /** Whether the directive was dealt with; otherwise the line stays as it is. */
    private boolean include(String target, String attrlist) {
        String expanded = target;
        String list = attrlist == null ? "" : attrlist;
        if (target.contains("{")) {
            String missing = document.attributes.str("attribute-missing", "skip");
            expanded = document.subAttributes(target, missing.equals("warn") ? "drop-line" : missing);
            if (expanded.isEmpty()) {
                if (missing.equals("drop-line") && document.subAttributes(target + " ", "drop-line").isEmpty()
                        || document.parseAttributes(attrlist, List.of(), null, true).get("optional-option") != null) {
                    shift();
                } else {
                    replaceNextLine("Unresolved directive in " + path + " - include::" + target + "[" + list + "]");
                }
                return true;
            }
        }
        if (document.safe >= Document.SECURE) {
            linkInstead(expanded, attrlist);
            return true;
        }
        if (maxDepth == null || includeStack.size() >= maxDepth.curr()) {
            return false;
        }
        Attrs attrs = document.parseAttributes(attrlist, List.of(), null, true);
        if (Str.uriish(expanded)) {
            linkInstead(expanded, attrlist);
            return true;
        }
        String includePath = document.normalizeSystemPath(expanded, dir, null);
        String unresolved = "Unresolved directive in " + path + " - include::" + expanded + "[" + list + "]";
        Path on = Path.of(includePath);
        if (!Files.isRegularFile(on)) {
            if (attrs.get("optional-option") != null) {
                shift();
            } else {
                replaceNextLine(unresolved);
            }
            return true;
        }
        String content;
        try {
            content = Files.readString(on, charset(attrs.str("encoding")));
        } catch (IOException unreadable) {
            replaceNextLine(unresolved);
            return true;
        }
        String relative = document.paths.relativePath(includePath, document.baseDir);
        shift();
        List<String> all = rawLines(content);
        if (attrlist != null && attrs.has("lines") && lineNumbers(attrs.str("lines")) != null) {
            TreeSet<Integer> numbers = lineNumbers(attrs.str("lines"));
            boolean open = numbers.contains(Integer.MAX_VALUE);
            int last = open ? numbers.headSet(Integer.MAX_VALUE).isEmpty() ? 0 : numbers.headSet(Integer.MAX_VALUE).last() : 0;
            List<String> selected = new ArrayList<>();
            int offset = 0;
            for (int n = 1; n <= all.size(); n++) {
                if (numbers.contains(n) || open && n >= last) {
                    offset = offset == 0 ? n : offset;
                    selected.add(all.get(n - 1));
                }
            }
            if (offset > 0) {
                attrs.put("partial-option", "");
                pushInclude(selected, includePath, relative, offset, attrs);
            }
        } else if (attrlist != null && !attrs.has("lines") && tags(attrs) != null) {
            includeTags(all, tags(attrs), includePath, relative, attrs);
        } else {
            pushInclude(all, includePath, relative, 1, attrs);
        }
        return true;
    }

    private static java.nio.charset.Charset charset(String name) {
        try {
            return name == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(name);
        } catch (IllegalArgumentException unknown) {
            return StandardCharsets.UTF_8;
        }
    }

    private void linkInstead(String target, String attrlist) {
        String to = target.contains(" ") ? "pass:c[" + target + "]" : target;
        String attrs = document.compatMode
                ? attrlist == null || document.v20 ? "" : attrlist
                : "role=include" + (attrlist == null || document.v20 ? "" : "," + attrlist);
        replaceNextLine("link:" + to + "[" + attrs + "]");
    }

    private static List<String> rawLines(String content) {
        String text = content.startsWith("﻿") ? content.substring(1) : content;
        List<String> lines = Str.splitAll(text, "\n");
        if (text.endsWith("\n")) {
            lines.removeLast();
        }
        return lines;
    }

    private static List<String> delimited(String value) {
        return value.contains(",") ? Str.split(value, ",") : Str.split(value, ";");
    }

    /** The lines asked for; the largest number stands for all that follow the one before it. */
    private static TreeSet<Integer> lineNumbers(String spec) {
        TreeSet<Integer> numbers = new TreeSet<>();
        for (String def : delimited(spec)) {
            int dots = def.indexOf("..");
            if (dots < 0) {
                numbers.add(Str.toInt(def));
                continue;
            }
            int from = Str.toInt(def.substring(0, dots));
            String to = def.substring(dots + 2);
            if (to.isEmpty() || Str.toInt(to) < 0) {
                numbers.add(from);
                numbers.add(Integer.MAX_VALUE);
            } else {
                for (int n = from; n <= Str.toInt(to); n++) {
                    numbers.add(n);
                }
            }
        }
        return numbers.isEmpty() ? null : numbers;
    }

    private static Map<String, Boolean> tags(Attrs attrs) {
        Map<String, Boolean> tags = new LinkedHashMap<>();
        List<String> defs = attrs.has("tag")
                ? List.of(attrs.str("tag", ""))
                : attrs.has("tags") ? delimited(attrs.str("tags", "")) : List.of();
        for (String def : defs) {
            if (!def.isEmpty() && !def.equals("!")) {
                tags.put(def.startsWith("!") ? def.substring(1) : def, !def.startsWith("!"));
            }
        }
        return tags.isEmpty() ? null : tags;
    }

    private void includeTags(
            List<String> all, Map<String, Boolean> tags, String includePath, String relative, Attrs attrs) {
        boolean baseSelect;
        Boolean wildcard = null;
        if (tags.containsKey("**")) {
            baseSelect = tags.remove("**");
            if (tags.containsKey("*")) {
                wildcard = tags.remove("*");
            } else if (!baseSelect && !tags.isEmpty() && !tags.values().iterator().next()) {
                wildcard = true;
            }
        } else if (tags.containsKey("*")) {
            if (tags.keySet().iterator().next().equals("*")) {
                wildcard = tags.remove("*");
                baseSelect = !wildcard;
            } else {
                baseSelect = false;
                wildcard = tags.remove("*");
            }
        } else {
            baseSelect = !tags.containsValue(true);
        }
        boolean select = baseSelect;
        String active = null;
        List<Tag> stack = new ArrayList<>();
        List<String> selected = new ArrayList<>();
        int offset = 0;
        for (int n = 1; n <= all.size(); n++) {
            String line = all.get(n - 1);
            Matcher m = line.contains("::") && line.contains("[]") ? Rx.match(Rx.TAG_DIRECTIVE, line) : null;
            if (m != null) {
                String tag = m.group(2);
                if (m.group(1) != null) {
                    if (tag.equals(active)) {
                        stack.removeLast();
                        active = stack.isEmpty() ? null : stack.getLast().name();
                        select = stack.isEmpty() ? baseSelect : stack.getLast().select();
                    } else if (tags.containsKey(tag)) {
                        for (int i = stack.size() - 1; i >= 0; i--) {
                            if (stack.get(i).name().equals(tag)) {
                                stack.remove(i);
                                break;
                            }
                        }
                    }
                } else if (tags.containsKey(tag)) {
                    select = tags.get(tag);
                    active = tag;
                    stack.add(new Tag(tag, select));
                } else if (wildcard != null) {
                    select = (active == null || select) && wildcard;
                    active = tag;
                    stack.add(new Tag(tag, select));
                }
            } else if (select) {
                offset = offset == 0 ? n : offset;
                selected.add(line);
            }
        }
        tags.values().removeIf(wanted -> !wanted);
        if (offset > 0) {
            if (!(baseSelect && !Boolean.FALSE.equals(wildcard) && tags.isEmpty())) {
                attrs.put("partial-option", "");
            }
            pushInclude(selected, includePath, relative, offset, attrs);
        }
    }

    private List<String> skipFrontMatter(List<String> data) {
        String delimiter = data.isEmpty() ? null : data.getFirst();
        if (!"---".equals(delimiter) && (document.v20 || !"+++".equals(delimiter))) {
            return null;
        }
        int end = data.subList(1, data.size()).indexOf(delimiter);
        if (end < 0) {
            return null;
        }
        List<String> matter = new ArrayList<>(data.subList(1, end + 1));
        data.subList(0, end + 2).clear();
        lineno += end + 2;
        return matter;
    }
}
