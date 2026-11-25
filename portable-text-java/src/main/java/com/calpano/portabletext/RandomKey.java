package com.calpano.portabletext;

import java.security.SecureRandom;
import java.util.HexFormat;

/** Twelve random hex digits. */
final class RandomKey {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RandomKey() {}

    static String get() {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
