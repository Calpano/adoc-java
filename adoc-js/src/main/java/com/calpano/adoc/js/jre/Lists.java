package com.calpano.adoc.js.jre;

import java.util.Deque;
import java.util.List;
import java.util.NoSuchElementException;

/** What lists can do since Java 21. */
public final class Lists {

    private Lists() {}

    private static <T> List<T> some(List<T> list) {
        if (list.isEmpty()) {
            throw new NoSuchElementException();
        }
        return list;
    }

    public static <T> T getFirst(List<T> list) {
        return some(list).get(0);
    }

    public static <T> T getLast(List<T> list) {
        return some(list).get(list.size() - 1);
    }

    public static <T> T removeFirst(List<T> list) {
        return some(list).remove(0);
    }

    public static <T> T removeLast(List<T> list) {
        return some(list).remove(list.size() - 1);
    }

    public static <T> T getFirst(Deque<T> deque) {
        return deque.getFirst();
    }

    public static <T> T getLast(Deque<T> deque) {
        return deque.getLast();
    }

    public static <T> T removeFirst(Deque<T> deque) {
        return deque.removeFirst();
    }

    public static <T> T removeLast(Deque<T> deque) {
        return deque.removeLast();
    }
}
