package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;

/** {@code list.rb}. */
final class ListBlock extends Block {

    final List<Item> items = new ArrayList<>();
    /** The entries of a description list, which has these instead of {@link #items}. */
    final List<Pair> pairs = new ArrayList<>();

    /** Whether the style was read off the first item's marker. */
    boolean styleFromMarker;

    ListBlock(Node parent, String context) {
        super(parent, context, "compound");
    }

    @Override
    String convert() {
        String result = super.convert();
        if (context.equals("colist")) {
            document.catalog.callouts.nextList();
        }
        return result;
    }

    static final class Pair {
        final List<Item> terms = new ArrayList<>();
        Item description;
    }

    static final class Item extends Block {

        private String text;
        String marker;

        Item(ListBlock list, String text) {
            super(list, "list_item", "compound");
            this.text = text;
            this.subs = new ArrayList<>(NORMAL_SUBS);
        }

        boolean hasText() {
            return !Str.empty(text);
        }

        String text() {
            return text == null ? "" : applySubs(text, subs);
        }

        void setText(String text) {
            this.text = text;
        }

        void foldFirst() {
            String first = blocks.removeFirst().source();
            text = Str.empty(text) ? first : text + "\n" + first;
        }
    }
}
