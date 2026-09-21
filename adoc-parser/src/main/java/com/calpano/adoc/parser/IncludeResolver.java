package com.calpano.adoc.parser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Turns an {@code include::target[]} into the text to include.
 *
 * <p>An interface rather than a hard-coded file read, for two reasons. Resolving an include is the
 * one place the processing phase touches the world outside the document, and a caller that runs
 * untrusted input — a server, the TCK adapter — must be able to say where, or whether, that is
 * allowed. And a test should be able to describe a document tree in a map instead of on disk.
 */
@FunctionalInterface
public interface IncludeResolver {

    /**
     * The resolved content, or empty when the target cannot be found.
     *
     * @param target the include target, already attribute-substituted
     * @param from the origin of the document doing the including, so that a relative target
     *     resolves against the right directory and a nested include against the included file
     */
    Optional<Included> resolve(String target, String from);

    /** Resolved content, plus the origin nested includes inside it resolve against. */
    record Included(String origin, String text) {}

    /** Refuses every include. The right default when the source did not come from a file. */
    static IncludeResolver none() {
        return (target, from) -> Optional.empty();
    }

    /** Resolves against the filesystem, relative to the including document's directory. */
    static IncludeResolver filesystem() {
        return (target, from) -> {
            try {
                Path base = from == null ? null : Path.of(from).toAbsolutePath().getParent();
                Path file = base == null ? Path.of(target) : base.resolve(target).normalize();
                if (!Files.isReadable(file)) {
                    return Optional.empty();
                }
                return Optional.of(
                        new Included(
                                file.toString(), Files.readString(file, StandardCharsets.UTF_8)));
            } catch (IOException | InvalidPathException e) {
                return Optional.empty();
            }
        };
    }

    /** Resolves from a map of target to content: what a test wants, and no filesystem at all. */
    static IncludeResolver of(Map<String, String> files) {
        Map<String, String> copy = Map.copyOf(files);
        return (target, from) ->
                Optional.ofNullable(copy.get(target)).map(text -> new Included(target, text));
    }
}
