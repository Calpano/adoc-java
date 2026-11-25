package com.calpano.adoc.js.jre;

/** Stands for that of {@code java.time}. */
public record Instant(double epochMilli) {

    public static Instant ofEpochSecond(long second) {
        return new Instant(second * 1000.0);
    }
}
