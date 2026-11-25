package com.calpano.adoc.portabletext;

import com.calpano.adoc.portabletext.AdocEdit.Basis;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One use of {@link AdocEdit}. */
final class Reconciling {

    /** How alike two nodes are that are taken for one, from 0 to 1. */
    private static final double ALIKE = 0.5;

    /** The most parts that something is taken to have been split into, or merged from. */
    private static final int MOST_PARTS = 3;

    private final AdocEdit.Options options;
    private final List<Node> stored;
    private final Keys keys;
    private final List<AdocEdit.Preserved> preserved = new ArrayList<>();
    private final List<String> renamed = new ArrayList<>();
    private final Set<String> asStored = new HashSet<>();

    Reconciling(AdocEdit.Options options, List<Node> stored) {
        this.options = options;
        this.stored = stored;
        keys = AdocEdit.keys(options, stored);
    }

    /** A node, and how it is found again. */
    private record Form(Node node, String form) {}

    /** @param from the index of what it was, or -1 when it is new */
    private record Match(int from, Basis basis) {}

    List<Node> apply(String editedAdoc) {
        List<Degradation> hidden = new ArrayList<>();
        List<Degradation> lost = new ArrayList<>();
        AdocToPortableText.Options reading = options.reading().withKeys(keys);
        String shown = PortableTextToAdoc.convert(stored, options.writing().withDegradations(
                report -> hidden.addAll(report.degradations())));
        List<Node> base = AdocToPortableText.convert(shown, reading.withDegradations(null));
        List<Node> edited = AdocToPortableText.convert(editedAdoc, reading.withDegradations(report -> {
            lost.addAll(report.degradations());
            if (options.reading().onDegradation() != null) {
                options.reading().onDegradation().accept(report);
            }
        }));
        // Node by node, the AsciiDoc has to show what is stored, or else it is not known what was edited.
        boolean matched = base.size() == stored.size();
        for (int i = 0; matched && i < base.size(); i++) {
            matched = base.get(i).type().equals(stored.get(i).type())
                    && words(base.get(i)).equals(words(Canonical.of(stored.get(i))));
        }
        List<Node> result = matched ? siblings(stored, base, edited, "") : edited;
        result = distinct(result, "");
        if (options.onReconciliation() != null) {
            List<Degradation> missing = hidden.stream().filter(it -> !isAsStored(it.path())).toList();
            options.onReconciliation().accept(new AdocEdit.Report(
                    matched, List.copyOf(preserved), List.copyOf(renamed), missing, List.copyOf(lost)));
        }
        return result;
    }

    private boolean isAsStored(String path) {
        return path != null && Rx.matches(path, "\\[\\d+]")
                && asStored.contains(stored.get(Integer.parseInt(path.substring(1, path.length() - 1))).key());
    }

    static Set<String> keysIn(Iterable<? extends Node> nodes) {
        Set<String> keys = new HashSet<>();
        nodes.forEach(node -> keysIn(node.toJson(), keys));
        return keys;
    }

    private static void keysIn(Object json, Set<String> keys) {
        if (json instanceof Map<?, ?> map) {
            if (map.get("_key") instanceof String key) {
                keys.add(key);
            }
            map.values().forEach(it -> keysIn(it, keys));
        } else if (json instanceof Iterable<?> list) {
            list.forEach(it -> keysIn(it, keys));
        }
    }

    // ------------------------------------------------------------------ siblings

    private static List<Form> forms(List<Node> nodes) {
        return nodes.stream().map(it -> new Form(it, form(it))).toList();
    }

    private static String form(Node node) {
        return Json.write(PortableText.withoutKeys(Canonical.of(node)));
    }

    /**
     * @param base what was stored, as reading shows it; as many as were stored
     * @param edited what there is now
     */
    private List<Node> siblings(List<? extends Node> stored, List<Node> base, List<Node> edited, String path) {
        List<Form> was = forms(base);
        List<Form> is = forms(edited);
        Match[] matches = match(was, is);
        List<Node> result = new ArrayList<>();
        for (int i = 0; i < edited.size(); i++) {
            Match match = matches[i];
            String at = path + "[" + i + "]";
            if (match == null) {
                result.add(edited.get(i));
                continue;
            }
            Node old = stored.get(match.from());
            boolean same = was.get(match.from()).form().equals(is.get(i).form());
            if (old.key() != null) {
                preserved.add(new AdocEdit.Preserved(old.key(), match.basis(), at));
                if (same) {
                    asStored.add(old.key());
                }
            }
            result.add(same ? old : merged(old, base.get(match.from()), edited.get(i), at));
        }
        return result;
    }

    private static Match[] match(List<Form> was, List<Form> is) {
        Match[] matches = new Match[is.size()];
        boolean[] used = new boolean[was.size()];
        int[] common = longestCommon(was, is);
        for (int i = 0; i < common.length; i++) {
            if (common[i] >= 0) {
                matches[i] = new Match(common[i], Basis.UNCHANGED);
                used[common[i]] = true;
            }
        }
        // What is the same, but out of order, has moved.
        for (int i = 0; i < matches.length; i++) {
            for (int j = 0; matches[i] == null && j < used.length; j++) {
                if (!used[j] && was.get(j).form().equals(is.get(i).form())) {
                    matches[i] = new Match(j, Basis.MOVED);
                    used[j] = true;
                }
            }
        }
        // Between what has not changed, others are there instead.
        int from = 0;
        for (int i = 0; i <= is.size(); i++) {
            boolean anchor = i < is.size() && matches[i] != null && matches[i].basis() == Basis.UNCHANGED;
            if (anchor || i == is.size()) {
                int to = anchor ? matches[i].from() : was.size();
                int first = i;
                while (first > 0 && !(matches[first - 1] != null && matches[first - 1].basis() == Basis.UNCHANGED)) {
                    first--;
                }
                gap(was, is, matches, used, from, to, first, i);
                from = to + 1;
            }
        }
        return matches;
    }

    private static void gap(
            List<Form> was, List<Form> is, Match[] matches, boolean[] used, int wasFrom, int wasTo, int isFrom, int isTo) {
        List<Integer> old = new ArrayList<>();
        List<Integer> now = new ArrayList<>();
        for (int i = wasFrom; i < wasTo; i++) {
            if (!used[i]) {
                old.add(i);
            }
        }
        for (int i = isFrom; i < isTo; i++) {
            if (matches[i] == null) {
                now.add(i);
            }
        }
        boolean paired = old.size() == now.size();
        for (int i = 0; paired && i < old.size(); i++) {
            paired = was.get(old.get(i)).node().type().equals(is.get(now.get(i)).node().type());
        }
        if (paired) {
            for (int i = 0; i < old.size(); i++) {
                matches[now.get(i)] = new Match(old.get(i), Basis.SAME_POSITION);
                used[old.get(i)] = true;
            }
            return;
        }
        alike(was, is, matches, used, old, now);
    }

    /** How one, or some, of what was there became one, or some, of what there is. */
    private record Step(double score, int olds, int news) {}

    /**
     * Pairs in order what is most alike, all in all. What was split or merged is compared as a whole, and then
     * the first part has the key.
     */
    private static void alike(
            List<Form> was, List<Form> is, Match[] matches, boolean[] used, List<Integer> old, List<Integer> now) {
        if ((long) old.size() * now.size() > 40_000) {
            return;
        }
        List<Node> olds = old.stream().map(it -> was.get(it).node()).toList();
        List<Node> news = now.stream().map(it -> is.get(it).node()).toList();
        Step[][] best = new Step[old.size() + 1][now.size() + 1];
        for (int i = old.size(); i >= 0; i--) {
            for (int j = now.size(); j >= 0; j--) {
                best[i][j] = best(olds, news, i, j, best);
            }
        }
        int i = 0;
        int j = 0;
        while (i < old.size() && j < now.size()) {
            Step step = best[i][j];
            if (step.olds() > 0 && step.news() > 0) {
                matches[now.get(j)] = new Match(old.get(i), Basis.SIMILAR);
                used[old.get(i)] = true;
            }
            i += step.olds();
            j += step.news();
        }
    }

    private static Step best(List<Node> olds, List<Node> news, int i, int j, Step[][] best) {
        if (i == olds.size() || j == news.size()) {
            return new Step(0, i == olds.size() ? 0 : 1, j == news.size() ? 0 : 1);
        }
        Step result = best[i + 1][j].score() >= best[i][j + 1].score()
                ? new Step(best[i + 1][j].score(), 1, 0) : new Step(best[i][j + 1].score(), 0, 1);
        for (int parts = 1; parts <= MOST_PARTS; parts++) {
            for (boolean split : new boolean[] {true, false}) {
                int a = split ? 1 : parts;
                int b = split ? parts : 1;
                if (i + a > olds.size() || j + b > news.size() || !split && parts == 1) {
                    continue;
                }
                double alike = alike(olds.subList(i, i + a), news.subList(j, j + b));
                if (alike >= ALIKE && alike + best[i + a][j + b].score() > result.score() + 1e-9) {
                    result = new Step(alike + best[i + a][j + b].score(), a, b);
                }
            }
        }
        return result;
    }

    /** From 0 to 1. */
    private static double alike(List<Node> a, List<Node> b) {
        for (Node node : a) {
            if (!node.type().equals(b.getFirst().type())) {
                return 0;
            }
        }
        for (Node node : b) {
            if (!node.type().equals(a.getFirst().type()) || a.size() + b.size() > 2 && !(node instanceof Block || node instanceof Span)) {
                return 0;
            }
        }
        String x = joined(a);
        String y = joined(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        if (a.size() + b.size() == 2) {
            // With the rest gone, or more added, it is still the same.
            String shorter = x.length() < y.length() ? x : y;
            String longer = x.length() < y.length() ? y : x;
            if (shorter.length() >= 3 && longer.startsWith(shorter) || shorter.length() >= 8 && longer.contains(shorter)) {
                return 0.75;
            }
        }
        Map<String, Integer> pairs = new HashMap<>();
        for (int i = 0; i + 1 < x.length(); i++) {
            pairs.merge(x.substring(i, i + 2), 1, Integer::sum);
        }
        int common = 0;
        for (int i = 0; i + 1 < y.length(); i++) {
            Integer left = pairs.get(y.substring(i, i + 2));
            if (left != null && left > 0) {
                common++;
                pairs.put(y.substring(i, i + 2), left - 1);
            }
        }
        return x.length() + y.length() <= 2 ? 0 : 2.0 * common / (x.length() + y.length() - 2);
    }

    private static String joined(List<Node> nodes) {
        StringBuilder out = new StringBuilder();
        for (Node node : nodes) {
            String words = words(node);
            out.append(out.length() == 0 || words.isEmpty() ? "" : " ").append(words);
        }
        return out.toString();
    }

    private static String words(Node node) {
        return Rx.replace(plain(node), "\\s+", " ").strip();
    }

    /** All the text in a node, whatever it is in. */
    private static String plain(Node node) {
        if (node instanceof Span span) {
            return span.text();
        }
        if (node instanceof Block block) {
            return PortableText.toPlainText(block);
        }
        StringBuilder out = new StringBuilder();
        plain(((ObjectNode) node).fields(), out);
        return out.toString();
    }

    private static void plain(Object json, StringBuilder out) {
        switch (json) {
            case String text -> out.append(text).append(' ');
            case Map<?, ?> map -> map.forEach((name, value) -> {
                if (!name.equals("_key") && !name.equals("_type") && !name.equals("marks") && !name.equals("style")) {
                    plain(value, out);
                }
            });
            case Iterable<?> list -> list.forEach(it -> plain(it, out));
            case null, default -> {
                // It is no text.
            }
        }
    }

    /** For each of the second, the index of the same in the first, in order; -1 where there is none. */
    private static int[] longestCommon(List<Form> a, List<Form> b) {
        int[] result = new int[b.size()];
        Arrays.fill(result, -1);
        int start = 0;
        while (start < a.size() && start < b.size() && a.get(start).form().equals(b.get(start).form())) {
            result[start] = start;
            start++;
        }
        int endA = a.size();
        int endB = b.size();
        while (endA > start && endB > start && a.get(endA - 1).form().equals(b.get(endB - 1).form())) {
            result[--endB] = --endA;
        }
        int rows = endA - start;
        int columns = endB - start;
        if ((long) rows * columns > 4_000_000) {
            return result;
        }
        int[][] length = new int[rows + 1][columns + 1];
        for (int i = rows - 1; i >= 0; i--) {
            for (int j = columns - 1; j >= 0; j--) {
                length[i][j] = a.get(start + i).form().equals(b.get(start + j).form())
                        ? length[i + 1][j + 1] + 1 : Math.max(length[i + 1][j], length[i][j + 1]);
            }
        }
        for (int i = 0, j = 0; i < rows && j < columns;) {
            if (a.get(start + i).form().equals(b.get(start + j).form())) {
                result[start + j++] = start + i++;
            } else if (length[i + 1][j] >= length[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ nodes

    /** What was stored, with what the edit has changed. */
    private Node merged(Node old, Node base, Node edited, String path) {
        if (old instanceof Block a && base instanceof Block b && edited instanceof Block c) {
            return block(a, b, c, path);
        }
        if (old instanceof Span a && base instanceof Span b && edited instanceof Span c) {
            return new Span(a.key(), c.text(), c.marks(), fields(a.more(), b.more(), c.more(), path));
        }
        if (old instanceof ObjectNode a && base instanceof ObjectNode b && edited instanceof ObjectNode c) {
            return new ObjectNode(c.type(), a.key(), fields(a.fields(), b.fields(), c.fields(), path));
        }
        return old.key() == null ? edited : edited.withKey(old.key());
    }

    private Block block(Block old, Block base, Block edited, String path) {
        List<ObjectNode> definitions = new ArrayList<>();
        Map<String, String> keysNow = definitions(old, edited, definitions);
        List<Node> children = new ArrayList<>();
        for (Node child : edited.children()) {
            children.add(child instanceof Span span
                    ? span.withMarks(span.marksOrNone().stream().map(it -> keysNow.getOrDefault(it, it)).toList()) : child);
        }
        Block now = edited.withChildren(children).withMarkDefs(definitions);
        List<Node> kept;
        if (childrenForm(base).equals(childrenForm(edited))) {
            kept = old.children();
            definitions = new ArrayList<>(old.markDefsOrNone());
        } else {
            kept = children(old, now, path + ".children", definitions);
        }
        return new Block(
                old.type(),
                old.key(),
                base.styleOrNormal().equals(edited.styleOrNormal()) ? old.style() : edited.style(),
                kept,
                old.markDefs() == null && definitions.isEmpty() ? null : definitions,
                java.util.Objects.equals(base.listItem(), edited.listItem()) ? old.listItem() : edited.listItem(),
                java.util.Objects.equals(base.level(), edited.level()) ? old.level() : edited.level(),
                fields(old.more(), base.more(), edited.more(), path));
    }

    private static Object childrenForm(Block block) {
        return PortableText.withoutKeys(Canonical.of(new Block(Block.TYPE, null, "normal", block.children(),
                block.markDefs(), null, null, Map.of())));
    }

    /**
     * Gives definitions the keys of those that they were.
     *
     * @return the keys that are there instead of those that reading made
     */
    private Map<String, String> definitions(Block old, Block edited, List<ObjectNode> result) {
        Map<String, String> replaced = new HashMap<>();
        List<ObjectNode> left = new ArrayList<>(old.markDefsOrNone());
        ObjectNode[] found = new ObjectNode[edited.markDefsOrNone().size()];
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < found.length; i++) {
                ObjectNode now = edited.markDefsOrNone().get(i);
                if (found[i] != null) {
                    continue;
                }
                for (ObjectNode it : left) {
                    boolean same = it.type().equals(now.type()) && (pass == 1
                            || now.fields().entrySet().stream().allMatch(field ->
                                    field.getValue().equals(it.get(field.getKey()))));
                    if (same) {
                        found[i] = it;
                        left.remove(it);
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < found.length; i++) {
            ObjectNode now = edited.markDefsOrNone().get(i);
            if (found[i] == null) {
                result.add(now);
                continue;
            }
            replaced.put(now.key(), found[i].key());
            // Fields of a link that there is no AsciiDoc for are still there.
            Map<String, Object> fields = new LinkedHashMap<>(found[i].fields());
            fields.keySet().removeAll(List.of("href", "title"));
            fields.putAll(now.fields());
            result.add(new ObjectNode(now.type(), found[i].key(), fields));
        }
        return replaced;
    }

    private static String childForm(Block block, Node child) {
        return form(new Block(Block.TYPE, null, "normal", List.of(child), block.markDefs(), null, null, Map.of()));
    }

    /** Children with the keys of those that they were, and marks that AsciiDoc does not show on what has not changed. */
    private List<Node> children(Block old, Block now, String path, List<ObjectNode> definitions) {
        List<Form> was = old.children().stream().map(it -> new Form(it, childForm(old, shownOf(old, it)))).toList();
        List<Form> is = now.children().stream().map(it -> new Form(it, childForm(now, it))).toList();
        Match[] matches = match(was, is);
        List<Node> result = new ArrayList<>();
        for (int i = 0; i < is.size(); i++) {
            Node child = is.get(i).node();
            if (matches[i] == null) {
                result.add(child);
                continue;
            }
            Node before = old.children().get(matches[i].from());
            if (before.key() != null) {
                preserved.add(new AdocEdit.Preserved(before.key(), matches[i].basis(), path + "[" + i + "]"));
            }
            if (was.get(matches[i].from()).form().equals(is.get(i).form())) {
                result.add(before);
                if (before instanceof Span span) {
                    for (String mark : span.marksOrNone()) {
                        ObjectNode definition = old.markDef(mark);
                        if (definition != null && definitions.stream().noneMatch(it -> it.key().equals(mark))) {
                            definitions.add(definition);
                        }
                    }
                }
            } else if (before instanceof Span span && child instanceof Span text) {
                result.add(new Span(span.key(), text.text(), text.marks(), span.more()));
            } else if (before instanceof ObjectNode object && child instanceof ObjectNode changed
                    && object.type().equals(changed.type())) {
                result.add(new ObjectNode(changed.type(), object.key(),
                        fields(object.fields(), object.fields(), changed.fields(), path + "[" + i + "]")));
            } else {
                result.add(before.key() == null ? child : child.withKey(before.key()));
            }
        }
        return result;
    }

    /** The child as AsciiDoc shows it: only links are shown of what marks can stand for. */
    private static Node shownOf(Block block, Node child) {
        return child instanceof Span span
                ? span.withMarks(span.marksOrNone().stream()
                        .filter(mark -> block.markDef(mark) == null || block.markDef(mark).type().equals("link"))
                        .toList())
                : child;
    }

    /** Fields that AsciiDoc does not show stay, and others are as they are now. */
    private Map<String, Object> fields(Map<String, Object> old, Map<String, Object> base, Map<String, Object> edited, String path) {
        Map<String, Object> result = new LinkedHashMap<>();
        old.forEach((name, value) -> {
            if (edited.containsKey(name)) {
                result.put(name, field(value, base.get(name), edited.get(name), path + "." + name));
            } else if (!base.containsKey(name)) {
                result.put(name, value);
            }
        });
        edited.forEach(result::putIfAbsent);
        return result;
    }

    private Object field(Object old, Object base, Object edited, String path) {
        if (old instanceof List<?> was && base instanceof List<?> shown && edited instanceof List<?> now) {
            List<Node> a = PortableText.nodes(was);
            List<Node> b = PortableText.nodes(shown);
            List<Node> c = PortableText.nodes(now);
            // Lists of nodes, whose parts have keys of their own.
            if (a.size() == was.size() && b.size() == shown.size() && c.size() == now.size() && a.size() == b.size()) {
                return siblings(a, b, c, path).stream().map(Node::toJson).toList();
            }
        }
        return java.util.Objects.equals(base, edited) ? old : edited;
    }

    // ------------------------------------------------------------------ keys

    /** The nodes with keys that no two siblings share. */
    private List<Node> distinct(List<? extends Node> nodes, String path) {
        Set<String> seen = new HashSet<>();
        List<Node> result = new ArrayList<>();
        for (Node node : nodes) {
            Node it = node;
            if (it.key() != null && !seen.add(it.key())) {
                renamed.add(path + it.key());
                it = it.withKey(keys.get());
                seen.add(it.key());
            }
            if (it instanceof Block block) {
                it = block.withChildren(distinct(block.children(), path + it.key() + "."));
            }
            result.add(it);
        }
        return result;
    }
}
