package com.calpano.portabletext;

/** Twelve random hex digits. */
final class RandomKey {

    private RandomKey() {}

    static String get() {
        StringBuilder out = new StringBuilder();
        while (out.length() < 12) {
            out.append(Integer.toHexString((int) (Math.random() * 16)));
        }
        return out.toString();
    }
}
