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

    /** The ids of the callouts with a number, one after the other; empty for none. */
    String ids(int ordinal) {
        return current().stream().filter(callout -> callout.ordinal() == ordinal).map(Callout::id)
                .collect(java.util.stream.Collectors.joining(" "));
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
