package com.calpano.adoc.js;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.js.jre.Instant;
import com.calpano.adoc.js.jre.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import jsinterop.annotations.JsFunction;
import jsinterop.annotations.JsType;

/** What {@code entry.js} publishes. */
@JsType(namespace = "adocjs")
public final class Adoc {

    /** Is told what there is to say about a document. */
    @JsFunction
    public interface Log {
        void message(String severity, String location, String text);
    }

    /** Stands for an attribute that is not set unless the document sets it. */
    private static final String FALSE = "\0false";

    private Adoc() {}

    /**
     * Converts a document.
     *
     * @param attributes names and values, in turns; a value may be {@code null}
     * @param safe the level of the safe mode
     * @param version {@code main}, {@code 2.0} or {@code next}
     */
    public static String convert(
            String source, String[] attributes, int safe, boolean standalone, String baseDir, String doctype,
            String backend, double now, double modified, String version, Log log, Registry registry) {
        return Asciidoctor.convert(source, (Asciidoctor.Options) options(attributes, safe, standalone, baseDir, doctype,
                backend, now, modified, version, log, registry));
    }

    /** The options, for {@link PortableTextApi}. */
    public static Object options(
            String[] attributes, int safe, boolean standalone, String baseDir, String doctype,
            String backend, double now, double modified, String version, Log log, Registry registry) {
        Map<String, Object> given = new LinkedHashMap<>();
        for (int i = 0; i < attributes.length; i += 2) {
            String value = attributes[i + 1];
            given.put(attributes[i], FALSE.equals(value) ? (Object) false : value);
        }
        Asciidoctor.Options options = Asciidoctor.Options.defaults()
                .withAttributes(given)
                .withSafeLevel(safe)
                .withStandalone(standalone)
                .withBaseDir(baseDir == null ? null : Path.of(baseDir))
                .withDoctype(doctype)
                .withBackend(backend)
                .withNow(Double.isNaN(now) ? null : new Instant(now))
                .withModified(Double.isNaN(modified) ? null : new Instant(modified))
                .withVersion(version.equals("2.0")
                        ? Asciidoctor.Version.V2_0
                        : version.equals("next") ? Asciidoctor.Version.NEXT : Asciidoctor.Version.MAIN);
        if (registry != null) {
            options = options.withExtensions(registry.extensions());
        }
        if (log != null) {
            options = options.withLog(it -> log.message(it.severity().name(), it.location(), it.text()));
        }
        return options;
    }
}
