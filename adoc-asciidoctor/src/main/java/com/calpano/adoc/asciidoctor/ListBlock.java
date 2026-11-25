package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;

/** {@code list.rb}. */
public final class ListBlock extends Block {

    final List<Item> items = new ArrayList<>();
    /** The entries of a description list, which has these instead of {@link #items}. */
    final List<Pair> pairs = new ArrayList<>();

    /** Whether the style was read off the first item's marker. */
    boolean styleFromMarker;

    ListBlock(Node parent, String context) {
        super(parent, context, "compound");
    }

    /** The items, of a list that is not a description list. */
    public List<Item> items() {
        return items;
    }

    /** The entries of a description list. */
    public List<Pair> pairs() {
        return pairs;
    }

    @Override
    List<Block> children() {
        List<Block> children = new ArrayList<>(items);
        for (Pair pair : pairs) {
            children.addAll(pair.terms);
            if (pair.description != null) {
                children.add(pair.description);
            }
        }
        return children;
    }

    @Override
    public String convert() {
        String result = super.convert();
        if (context.equals("colist")) {
            document.catalog.callouts.nextList();
        }
        return result;
    }

    public static final class Pair {
        final List<Item> terms = new ArrayList<>();
        Item description;

        public List<Item> terms() {
            return terms;
        }

        /** The description, or {@code null}. */
        public Item description() {
            return description;
        }
    }

    public static final class Item extends Block {

        private String text;
        String marker;

        Item(ListBlock list, String text) {
            super(list, "list_item", "compound");
            this.text = text;
            this.subs = new ArrayList<>(NORMAL_SUBS);
        }

        public boolean hasText() {
            return !Str.empty(text);
        }

        /** The converted text. */
        public String text() {
            return text == null ? "" : applySubs(text, subs);
        }

        public void setText(String text) {
            this.text = text;
        }

        void foldFirst() {
            String first = blocks.removeFirst().source();
            text = Str.empty(text) ? first : text + "\n" + first;
        }
    }
}
