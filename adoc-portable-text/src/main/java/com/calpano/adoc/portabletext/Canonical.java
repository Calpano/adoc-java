package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Portable Text with the one spelling that reading AsciiDoc gives it, for what can be spelled in several ways. */
final class Canonical {

    private Canonical() {}

    /** Whether the two say the same. */
    static boolean same(List<? extends Node> a, List<? extends Node> b) {
        return PortableText.withoutKeys(of(a)).equals(PortableText.withoutKeys(of(b)));
    }

    static List<Node> of(List<? extends Node> nodes) {
        List<Node> result = new ArrayList<>();
        nodes.forEach(node -> result.add(of(node)));
        return result;
    }

    static Node of(Node node) {
        return switch (node) {
            case Block block -> of(block);
            case Span span -> new Span(span.key(), span.text(), span.marksOrNone(), span.more());
            case ObjectNode object -> new ObjectNode(object.type(), object.key(), values(object.fields()));
        };
    }

    private static Map<String, Object> values(Map<String, Object> fields) {
        Map<String, Object> result = new LinkedHashMap<>();
        fields.forEach((name, value) -> {
            if (value != null) {
                result.put(name, value(value));
            }
        });
        return result;
    }

    private static Object value(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(Canonical::value).toList();
        }
        if (value instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> json = (Map<String, Object>) map;
            Node node = Node.of(json);
            return node == null ? json : of(node).toJson();
        }
        return value;
    }

    private static List<String> marks(Node child) {
        return child instanceof Span span ? span.marksOrNone() : child instanceof ObjectNode object ? object.marks() : List.of();
    }

    static Block of(Block block) {
        // A mark that is there twice, or stands for the same as another, is there once.
        Map<String, ObjectNode> definitions = new LinkedHashMap<>();
        block.markDefsOrNone().forEach(it -> definitions.putIfAbsent(it.key(), it));
        List<Node> children = new ArrayList<>();
        for (Node child : block.children()) {
            if (!(child instanceof Span span)) {
                boolean none = child instanceof ObjectNode object && object.get("marks") != null && object.marks().isEmpty();
                children.add(of(none ? ((ObjectNode) child).with("marks", null) : child));
                continue;
            }
            if (span.text().isEmpty()) {
                continue;
            }
            List<String> marks = new ArrayList<>(new java.util.LinkedHashSet<>(span.marksOrNone()));
            if (!children.isEmpty() && children.getLast() instanceof Span last
                    && new HashSet<>(last.marksOrNone()).equals(new HashSet<>(marks))) {
                children.set(children.size() - 1, last.withText(last.text() + span.text()));
            } else {
                children.add(new Span(span.key(), span.text(), marks));
            }
        }
        if (children.isEmpty()) {
            children.add(new Span(null, "", List.of()));
        }
        Set<String> used = new HashSet<>();
        for (Node child : children) {
            used.addAll(marks(child));
        }
        List<ObjectNode> kept = new ArrayList<>();
        for (Node child : children) {
            for (String mark : marks(child)) {
                ObjectNode definition = definitions.get(mark);
                if (definition != null && used.remove(mark)) {
                    kept.add((ObjectNode) of(definition));
                }
            }
        }
        return new Block(block.type(), block.key(), block.styleOrNormal(), children, kept, block.listItem(),
                block.isListItem() ? Math.max(1, block.levelOrFirst()) : null, values(block.more()));
    }
}
