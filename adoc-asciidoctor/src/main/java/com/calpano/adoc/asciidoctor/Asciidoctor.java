package com.calpano.adoc.asciidoctor;

import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.function.Consumer;

/** AsciiDoc to HTML, exactly as Asciidoctor does it. */
public final class Asciidoctor {

    private Asciidoctor() {}

    /** Which Asciidoctor to be. */
    public enum Version {
        /** Its {@code main} branch, at the commit {@code upstream/asciidoctor} pins. */
        MAIN("2.1.0.alpha.0"),
        /** Its latest release. */
        V2_0("2.0.26"),
        /** {@link #MAIN} with changes that are agreed on in its issue tracker but not made yet. */
        NEXT("2.1.0.alpha.0");

        private final String number;

        Version(String number) {
            this.number = number;
        }

        public String number() {
            return number;
        }
    }

    /** How bad it is. Asciidoctor's command line shows warnings and errors. */
    public enum Severity {
        DEBUG("DEBUG"),
        INFO("INFO"),
        WARN("WARNING"),
        ERROR("ERROR");

        private final String label;

        Severity(String label) {
            this.label = label;
        }
    }

    /**
     * Something Asciidoctor has to say about a document.
     *
     * @param location the file and line, as in {@code guide.adoc: line 12}, or {@code null} where
     *     Asciidoctor does not know
     */
    public record Message(Severity severity, String location, String text) {

        /** As Asciidoctor's command line prints it, after the {@code asciidoctor: }. */
        @Override
        public String toString() {
            return severity.label + ": " + (location == null ? "" : location + ": ") + text;
        }
    }

    /** How far a document is trusted, from most to least. */
    public enum SafeMode {
        UNSAFE(0),
        SAFE(1),
        SERVER(10),
        SECURE(20);

        private final int level;

        SafeMode(int level) {
            this.level = level;
        }

        public int level() {
            return level;
        }
    }

    /**
     * @param attributes document attributes; {@code name!} unsets one, and a value or name that ends
     *     in {@code @} lets the document change it
     * @param safe the safe mode's level
     * @param standalone a whole page rather than a fragment
     * @param baseDir where relative paths start, or {@code null} for the working directory
     * @param doctype the document type, or {@code null} for what the document says
     * @param backend {@code html5} or {@code xhtml5}, or {@code null} for what the document says
     * @param now the time to report for the conversion and the source alike, or {@code null} for
     *     {@code SOURCE_DATE_EPOCH} from the environment, or else the real times
     * @param modified when the source was last changed, or {@code null} for the time it is
     * @param version which Asciidoctor to be
     * @param log who to tell what there is to say about the document, at any severity, or {@code null}
     * @param extensions what to understand beyond AsciiDoc, or {@code null}
     * @param converter what writes the document instead of the backend's converter, or {@code null}
     */
    public record Options(
            Map<String, Object> attributes,
            int safe,
            boolean standalone,
            Path baseDir,
            String doctype,
            String backend,
            Instant now,
            Instant modified,
            Version version,
            Consumer<Message> log,
            Extensions extensions,
            Converter converter) {

        public static Options defaults() {
            return new Options(
                    Map.of(), SafeMode.SECURE.level(), false, null, null, null, null, null, Version.MAIN, null, null, null);
        }

        public Options withAttributes(Map<String, Object> replacement) {
            return new Options(
                    replacement, safe, standalone, baseDir, doctype, backend, now, modified, version, log, extensions, converter);
        }

        public Options withSafe(SafeMode mode) {
            return new Options(
                    attributes, mode.level(), standalone, baseDir, doctype, backend, now, modified, version, log, extensions, converter);
        }

        public Options withStandalone(boolean page) {
            return new Options(attributes, safe, page, baseDir, doctype, backend, now, modified, version, log, extensions, converter);
        }

        /** @param level the level of a safe mode, or one in between */
        public Options withSafeLevel(int level) {
            return new Options(
                    attributes, level, standalone, baseDir, doctype, backend, now, modified, version, log, extensions, converter);
        }

        public Options withDoctype(String name) {
            return new Options(
                    attributes, safe, standalone, baseDir, name, backend, now, modified, version, log, extensions, converter);
        }

        public Options withNow(Instant when) {
            return new Options(
                    attributes, safe, standalone, baseDir, doctype, backend, when, modified, version, log, extensions, converter);
        }

        public Options withModified(Instant when) {
            return new Options(attributes, safe, standalone, baseDir, doctype, backend, now, when, version, log, extensions, converter);
        }

        public Options withVersion(Version which) {
            return new Options(attributes, safe, standalone, baseDir, doctype, backend, now, modified, which, log, extensions, converter);
        }

        public Options withLog(Consumer<Message> sink) {
            return new Options(
                    attributes, safe, standalone, baseDir, doctype, backend, now, modified, version, sink, extensions, converter);
        }

        public Options withExtensions(Extensions registry) {
            return new Options(
                    attributes, safe, standalone, baseDir, doctype, backend, now, modified, version, log, registry, converter);
        }

        public Options withConverter(Converter instead) {
            return new Options(
                    attributes, safe, standalone, baseDir, doctype, backend, now, modified, version, log, extensions, instead);
        }

        public Options withBackend(String name) {
            return new Options(
                    attributes, safe, standalone, baseDir, doctype, name, now, modified, version, log, extensions, converter);
        }

        public Options withBaseDir(Path dir) {
            return new Options(attributes, safe, standalone, dir, doctype, backend, now, modified, version, log, extensions, converter);
        }
    }

    /**
     * The text of a source file: UTF-8, or UTF-16 where a byte order mark says so.
     *
     * @throws CharacterCodingException when it is neither
     */
    public static String decode(byte[] source) throws CharacterCodingException {
        return Str.decode(source);
    }

    /** Reads a document, to look at it or to change it before it is converted. */
    public static Document load(String source, Options options) {
        return new Document(source, options).parse();
    }

    public static String convert(String source, Options options) {
        return new Document(source, options).convert();
    }
}
