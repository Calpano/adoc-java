package com.calpano.adoc.tck;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The anonymized real-world documents of {@code test-data/real-world-anon.zip}, read straight out of the zip, one at a
 * time, without unpacking it. {@code test-data/all-features/} is a directory, and the walks over this repository's
 * {@code .adoc} files take it in already.
 */
final class AnonymizedCorpus {

    static final Path ZIP = Path.of("..", "test-data", "real-world-anon.zip").toAbsolutePath().normalize();

    /** A document of the zip: its name in the zip, and its text. */
    record Entry(String name, String source) {
        @Override
        public String toString() {
            return "real-world-anon.zip/" + name;
        }
    }

    private AnonymizedCorpus() {}

    /**
     * The documents in the order of the zip. The stream holds the zip open until it is read to the end or closed;
     * JUnit closes what a {@code @TestFactory} or a {@code @MethodSource} returns.
     */
    static Stream<Entry> documents() {
        ZipInputStream in;
        try {
            in = new ZipInputStream(new BufferedInputStream(Files.newInputStream(ZIP)), UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("test-data/real-world-anon.zip is part of the repository", e);
        }
        Iterator<Entry> entries = new Iterator<>() {
            private Entry next;
            private boolean done;

            @Override
            public boolean hasNext() {
                if (next == null && !done) {
                    next = read();
                }
                return next != null;
            }

            @Override
            public Entry next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                Entry entry = next;
                next = null;
                return entry;
            }

            private Entry read() {
                try {
                    for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                        if (!entry.isDirectory() && entry.getName().endsWith(".adoc")) {
                            String name = entry.getName().startsWith("./") ? entry.getName().substring(2) : entry.getName();
                            return new Entry(name, new String(in.readAllBytes(), UTF_8));
                        }
                    }
                    done = true;
                    in.close();
                    return null;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(entries, Spliterator.ORDERED | Spliterator.NONNULL), false)
                .onClose(() -> {
                    try {
                        in.close();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
    }
}
