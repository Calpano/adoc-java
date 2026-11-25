package com.calpano.adoc.portabletext;

import com.calpano.adoc.portabletext.InlineWriting.Care;
import com.calpano.adoc.portabletext.Writing.Chain;
import com.calpano.adoc.portabletext.Writing.Piece;
import com.calpano.adoc.portabletext.Writing.Way;
import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes items of lists that follow each other. */
final class ListWriting {

    /** Items in one list. */
    private record Items(String kind, int level, Map<String, Object> head, List<Item> items) {}

    private record Item(Block block, List<Items> lists) {}

    private static final List<String> KINDS = List.of("bullet", "number", "task", "callout");

    private final Writing writing;
    private final List<Block> blocks;
    private Way way = Way.ATTACHED;
    /** Whether all text is as careful as it gets. */
    private boolean careful;

    ListWriting(Writing writing, List<Block> blocks) {
        this.writing = writing;
        this.blocks = blocks;
    }

    List<Piece> pieces() {
        List<Piece> pieces = new ArrayList<>();
        for (Items list : lists()) {
            List<Block> all = new ArrayList<>();
            collect(list, all);
            pieces.add(piece(list, all));
        }
        return pieces;
    }

    private static void collect(Items list, List<Block> all) {
        for (Item item : list.items()) {
            all.add(item.block());
            item.lists().forEach(it -> collect(it, all));
        }
    }

    private List<Items> lists() {
        List<Items> top = new ArrayList<>();
        List<Items> open = new ArrayList<>();
        for (Block block : blocks) {
            int level = Math.max(1, block.levelOrFirst());
            String kind = Reading.kindOf(block.listItem());
            while (!open.isEmpty() && open.getLast().level() > level) {
                open.removeLast();
            }
            boolean joins = !open.isEmpty() && open.getLast().level() == level && open.getLast().kind().equals(kind);
            if (joins && !block.more().containsKey("list")) {
                open.getLast().items().add(new Item(block, new ArrayList<>()));
                continue;
            }
            if (!open.isEmpty() && open.getLast().level() == level) {
                open.removeLast();
            }
            Map<String, Object> head = null;
            if (block.more().get("list") instanceof Map<?, ?> map && (joins || !map.isEmpty())) {
                @SuppressWarnings("unchecked")
                Map<String, Object> json = (Map<String, Object>) map;
                head = json;
            }
            Items list = new Items(kind, level, head, new ArrayList<>(List.of(new Item(block, new ArrayList<>()))));
            List<Items> siblings = top;
            if (!open.isEmpty()) {
                List<Item> above = open.getLast().items();
                siblings = above.getLast().lists();
            }
            siblings.add(list);
            open.add(list);
        }
        return top;
    }

    private Piece piece(Items list, List<Block> all) {
        String before = writing.footnotes();
        boolean checked = all.stream().allMatch(it -> writing.ours(it));
        String text = null;
        for (int i = 0; i < 2 * Way.values().length; i++) {
            way = Way.values()[i % Way.values().length];
            careful = i >= Way.values().length;
            writing.footnotes(before);
            List<String> lines = new ArrayList<>();
            list(list, 0, lines);
            text = String.join("\n", lines);
            if (!checked) {
                return new Piece(all.getFirst(), all.getLast(), text, true);
            }
            String after = writing.footnotes(before);
            // That it is not the list before it is not seen here.
            Block first = all.getFirst();
            List<Block> expected = new ArrayList<>(all);
            if (first.more().get("list") instanceof Map<?, ?> map && map.isEmpty()) {
                Map<String, Object> more = new LinkedHashMap<>(first.more());
                more.remove("list");
                expected.set(0, first.withMore(more));
            }
            boolean survives = writing.survives(expected, text, false);
            writing.footnotes(after);
            if (survives) {
                return new Piece(all.getFirst(), all.getLast(), text, true);
            }
        }
        writing.footnotes(before);
        if (writing.renderers().unknownType() != null) {
            writing.lost(Degradation.Type.TEXT_ALTERED, "A list is not read back as it is",
                    com.calpano.portabletext.PortableText.toPlainText(all.getFirst()), null);
            return new Piece(all.getFirst(), all.getLast(), text, true);
        }
        return new Piece(all.getFirst(), all.getLast(),
                String.join("\n\n", all.stream().map(writing::carrier).toList()), false);
    }

    /** @param outer the level of the list that this is in */
    private void list(Items list, int outer, List<String> lines) {
        String head = head(list, outer, Care.PLAIN);
        if (!head.isEmpty()) {
            lines.add(head.substring(0, head.length() - 1));
        }
        Chain chain = writing.chain();
        boolean numbers = list.kind().equals("number");
        boolean callouts = list.kind().equals("callout");
        Chain inner = new Chain(chain.bullets() + (numbers || callouts ? 0 : 1), chain.numbers() + (numbers ? 1 : 0),
                chain.definitions());
        int index = 0;
        for (Item item : list.items()) {
            index++;
            String marker = callouts ? "<" + index + ">" : numbers ? ".".repeat(inner.numbers()) : "*".repeat(inner.bullets());
            lines.add(text(item.block(), list, head, marker, index, index == 1));
            content(item, list, inner, lines);
        }
    }

    private String head(Items list, int outer, Care care) {
        Map<String, Object> head = list.head() == null ? Map.of() : list.head();
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (head.get("attributes") instanceof Map<?, ?> map) {
            map.forEach((name, value) -> attributes.put(String.valueOf(name), value));
        }
        if (list.level() != outer + 1) {
            attributes.put("level", String.valueOf(list.level()));
        }
        Object anchor = head.get("anchor");
        return writing.title(head, careful ? Care.EVERYTHING : care, null)
                + AttributeLine.of("", anchor instanceof String it ? it : null, attributes);
    }

    private void content(Item item, Items list, Chain inner, List<String> lines) {
        Object given = item.block().more().get("content");
        List<Node> content = given instanceof List<?> ? ObjectNodes.nodes(given) : List.of();
        if (!content.isEmpty() && !item.lists().isEmpty()) {
            // Which is not what reading gives; it is found out when this is read.
            return;
        }
        if (!content.isEmpty()) {
            if (way == Way.GROUPED) {
                lines.addAll(List.of("+", Writing.group(Reading.ATTACHED_ROLE, writing.nested(content))));
            } else {
                Writing.attach(lines, writing.attached(content, inner), way == Way.BLANK);
            }
            return;
        }
        if (item.lists().isEmpty()) {
            return;
        }
        boolean group = way == Way.GROUPED && item.lists().size() > 1;
        List<Piece> pieces = new ArrayList<>();
        for (Items nested : item.lists()) {
            List<String> below = new ArrayList<>();
            writing.in(group ? Chain.NONE : inner, () -> list(nested, list.level(), below));
            pieces.add(new Piece(nested.items().get(0).block(), null, String.join("\n", below), true));
        }
        if (group) {
            lines.addAll(List.of("+", Writing.group(Reading.NESTED_ROLE, String.join(
                    "\n\n" + Writing.LIST_END + "\n\n", pieces.stream().map(Piece::text).toList()))));
        } else {
            Writing.attach(lines, pieces, way == Way.BLANK);
        }
    }

    private String text(Block block, Items list, String head, String marker, int index, boolean first) {
        writing.refer(block);
        String path = writing.pathOf(block);
        Map<String, Object> more = new LinkedHashMap<>(block.more());
        Map<String, Object> note = new LinkedHashMap<>();
        Object content = more.remove("content");
        if (content != null && !(content instanceof List<?> all && !all.isEmpty() && ObjectNodes.nodes(all).size() == all.size())) {
            note.put("content", content);
        }
        Object said = more.remove("list");
        if (said != null && !(first && said instanceof Map<?, ?> map && (list.head() != null || map.isEmpty() && list.head() != null))) {
            note.put("list", said);
        }
        boolean task = block.listItem().equals("task") && more.get("checked") instanceof Boolean;
        boolean checked = task && (Boolean) more.remove("checked");
        note.putAll(more);
        if (!block.styleOrNormal().equals("normal")) {
            note.put("style", block.style());
        }
        boolean known = KINDS.contains(block.listItem()) && (task || !block.listItem().equals("task"));
        if (!known) {
            note.put("listItem", block.listItem());
            if (said == null) {
                note.put("list", null);
            }
        }
        Renderers.ItemRenderer renderer = writing.renderers().listItems().get(block.listItem());
        if (renderer != null) {
            return renderer.render(block, new InlineWriting(writing, Care.PLAIN, path).write(block, false),
                    list.level(), index);
        }
        String start = task ? checked ? "[x] " : "[ ] " : "";
        // The item alone, at the level it has without others.
        Map<String, Object> expectedMore = new LinkedHashMap<>(block.more());
        expectedMore.remove("content");
        if (!note.containsKey("list")) {
            expectedMore.remove("list");
        }
        boolean styled = list.head() != null && list.head().get("attributes") instanceof Map<?, ?> attributes
                && attributes.containsKey("style");
        String style = "";
        if (styled && !block.listItem().equals("number")) {
            Object name = ((Map<?, ?>) list.head().get("attributes")).get("style");
            style = AttributeLine.of("", null, Map.of("style", name));
            expectedMore.put("list", Map.of("attributes", Map.of("style", name)));
        }
        Block expected = block.withList(block.listItem(), 1).withMore(expectedMore);
        String alone = style + (marker.startsWith("<") ? "<1>" : marker.substring(marker.length() - 1)) + " ";
        boolean ours = writing.ours(block);
        for (Care care : Care.values()) {
            if (careful && care != Care.EVERYTHING) {
                continue;
            }
            String text = start + Writing.note(note) + new InlineWriting(writing, care, path).write(block, false);
            if (!ours || writing.survives(List.of(expected), alone + text, false)) {
                writing.accepted(block);
                return marker + " " + text;
            }
        }
        // All of it in a note, then, with the text for people.
        Map<String, Object> all = Writing.all(block);
        all.remove("level");
        all.remove("content");
        all.remove("list");
        all.putAll(note);
        writing.accepted(block);
        String shown = null;
        for (Block each : List.of(block, Writing.plain(block))) {
            String text = new InlineWriting(writing, Care.EVERYTHING, path).write(each, false);
            shown = start + Writing.note(writing.shown(all, alone + start + text, false)) + text;
            if (writing.survives(List.of(expected), alone + shown, false)) {
                break;
            }
        }
        return marker + " " + shown;
    }
}
