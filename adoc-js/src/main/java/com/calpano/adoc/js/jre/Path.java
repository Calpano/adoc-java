package com.calpano.adoc.js.jre;

/** Stands for that of {@code java.nio.file}. */
public record Path(String path) {

    public static Path of(String path) {
        return new Path(path);
    }
}
