package com.calpano.adoc.asciidoctor;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

/** AsciiDoc to HTML, exactly as Asciidoctor does it. */
public final class Asciidoctor {

    private Asciidoctor() {}

    /** Which Asciidoctor to be. */
    public enum Version {
        /** Its {@code main} branch, at the commit {@code upstream/asciidoctor} pins. */
        MAIN("2.1.0.alpha.0"),
        /** Its latest release. */
        V2_0("2.0.26");

        private final String number;

        Version(String number) {
            this.number = number;
        }

        public String number() {
            return number;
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
     * @param now the time to report, or {@code null} for the time it is
     * @param version which Asciidoctor to be
     */
    public record Options(
            Map<String, Object> attributes,
            int safe,
            boolean standalone,
            Path baseDir,
            String doctype,
            String backend,
            Instant now,
            Version version) {

        public static Options defaults() {
            return new Options(Map.of(), SafeMode.SECURE.level(), false, null, null, null, null, Version.MAIN);
        }

        public Options withAttributes(Map<String, Object> replacement) {
            return new Options(replacement, safe, standalone, baseDir, doctype, backend, now, version);
        }

        public Options withSafe(SafeMode mode) {
            return new Options(attributes, mode.level(), standalone, baseDir, doctype, backend, now, version);
        }

        public Options withStandalone(boolean page) {
            return new Options(attributes, safe, page, baseDir, doctype, backend, now, version);
        }

        public Options withVersion(Version which) {
            return new Options(attributes, safe, standalone, baseDir, doctype, backend, now, which);
        }

        public Options withBaseDir(Path dir) {
            return new Options(attributes, safe, standalone, dir, doctype, backend, now, version);
        }
    }

    public static String convert(String source, Options options) {
        return new Document(source, options).convert();
    }
}
