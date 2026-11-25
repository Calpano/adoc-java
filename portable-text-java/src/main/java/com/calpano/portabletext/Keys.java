package com.calpano.portabletext;

import java.security.SecureRandom;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.function.Supplier;

/** Makes keys, each of them once. */
public final class Keys implements Supplier<String> {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Supplier<String> source;
    private final Set<String> used = new HashSet<>();

    /** @param source where keys come from, or {@code null} for twelve random hex digits */
    public Keys(Supplier<String> source) {
        this.source = source == null ? Keys::random : source;
    }

    /** {@code k0}, {@code k1}, ... */
    public static Supplier<String> counting() {
        int[] next = {0};
        return () -> "k" + next[0]++;
    }

    private static String random() {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** Keeps keys from being made. */
    public void reserve(Collection<String> keys) {
        used.addAll(keys);
    }

    @Override
    public String get() {
        String key = source.get();
        for (int i = 0; i < 3 && used.contains(key); i++) {
            key = source.get();
        }
        String base = key;
        for (int i = 2; !used.add(key); i++) {
            key = base + "-" + i;
        }
        return key;
    }
}
