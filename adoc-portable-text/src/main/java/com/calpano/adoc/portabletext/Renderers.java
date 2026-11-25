package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AsciiDoc for parts of Portable Text, instead of what {@link PortableTextToAdoc} writes for them. What
 * they write is taken as it is.
 *
 * @param types for objects, by type
 * @param styles for blocks of text, by style
 * @param marks for decorators by name, and for annotations by type
 * @param listItems for the items of lists, by kind
 * @param unknownType for an object that there is nothing for; {@code null} for JSON, which is read back as the object
 * @param hardBreak what ends a line within a block; {@code null} for a space, a plus sign and a line end
 * @param blockSpacing what is between two nodes; {@code null} for an empty line
 */
public record Renderers(
        Map<String, TypeRenderer> types,
        Map<String, StyleRenderer> styles,
        Map<String, MarkRenderer> marks,
        Map<String, ItemRenderer> listItems,
        TypeRenderer unknownType,
        String hardBreak,
        SpacingRenderer blockSpacing) {

    /** Writes AsciiDoc for nodes that are within an object. */
    @FunctionalInterface
    public interface Nested {
        String render(List<? extends Node> nodes);
    }

    @FunctionalInterface
    public interface TypeRenderer {
        String render(ObjectNode object, boolean inline, Nested nested);
    }

    @FunctionalInterface
    public interface StyleRenderer {

        /** @param children the content, as AsciiDoc */
        String render(Block block, String children);
    }

    @FunctionalInterface
    public interface MarkRenderer {

        /**
         * @param definition what the mark stands for, or {@code null} for a decorator
         * @param children what is marked, as AsciiDoc
         * @param text what is marked, as it is
         */
        String render(ObjectNode definition, String children, String text);
    }

    @FunctionalInterface
    public interface ItemRenderer {

        /** @param index the number of the item in its list, from 1 */
        String render(Block block, String children, int depth, int index);
    }

    @FunctionalInterface
    public interface SpacingRenderer {

        /** @return {@code null} for an empty line */
        String render(Node current, Node next);
    }

    public Renderers {
        types = Map.copyOf(types);
        styles = Map.copyOf(styles);
        marks = Map.copyOf(marks);
        listItems = Map.copyOf(listItems);
    }

    public static Renderers defaults() {
        return new Renderers(Map.of(), Map.of(), Map.of(), Map.of(), null, null, null);
    }

    public Renderers withType(String type, TypeRenderer renderer) {
        return new Renderers(with(types, type, renderer), styles, marks, listItems, unknownType, hardBreak, blockSpacing);
    }

    public Renderers withStyle(String style, StyleRenderer renderer) {
        return new Renderers(types, with(styles, style, renderer), marks, listItems, unknownType, hardBreak, blockSpacing);
    }

    public Renderers withMark(String mark, MarkRenderer renderer) {
        return new Renderers(types, styles, with(marks, mark, renderer), listItems, unknownType, hardBreak, blockSpacing);
    }

    public Renderers withListItem(String kind, ItemRenderer renderer) {
        return new Renderers(types, styles, marks, with(listItems, kind, renderer), unknownType, hardBreak, blockSpacing);
    }

    public Renderers withUnknownType(TypeRenderer renderer) {
        return new Renderers(types, styles, marks, listItems, renderer, hardBreak, blockSpacing);
    }

    public Renderers withHardBreak(String text) {
        return new Renderers(types, styles, marks, listItems, unknownType, text, blockSpacing);
    }

    public Renderers withBlockSpacing(SpacingRenderer renderer) {
        return new Renderers(types, styles, marks, listItems, unknownType, hardBreak, renderer);
    }

    private static <T> Map<String, T> with(Map<String, T> map, String name, T value) {
        Map<String, T> changed = new LinkedHashMap<>(map);
        changed.put(name, value);
        return changed;
    }
}
