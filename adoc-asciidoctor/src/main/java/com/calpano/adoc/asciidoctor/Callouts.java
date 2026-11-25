package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;

/** {@code callouts.rb}. */
final class Callouts {

    private record Callout(int ordinal, String id) {}

    private final List<List<Callout>> lists = new ArrayList<>();
    private int listIndex;
    private int coIndex;

    Callouts() {
        nextList();
    }

    void register(String ordinal) {
        current().add(new Callout(Str.toInt(ordinal), "CO" + listIndex + "-" + coIndex));
        coIndex++;
    }

    String readNextId() {
        List<Callout> list = current();
        String id = coIndex <= list.size() ? list.get(coIndex - 1).id() : null;
        coIndex++;
        return id;
    }

    boolean contains(int ordinal) {
        return current().stream().anyMatch(callout -> callout.ordinal() == ordinal);
    }

    private List<Callout> current() {
        return lists.get(listIndex - 1);
    }

    void nextList() {
        listIndex++;
        if (lists.size() < listIndex) {
            lists.add(new ArrayList<>());
        }
        coIndex = 1;
    }

    void rewind() {
        listIndex = 1;
        coIndex = 1;
    }
}
