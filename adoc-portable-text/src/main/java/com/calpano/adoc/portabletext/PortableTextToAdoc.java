package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Node;
import com.calpano.portabletext.Schema;
import java.util.List;
import java.util.function.Consumer;

/** Portable Text to AsciiDoc. */
public final class PortableTextToAdoc {

    /**
     * @param schema what the AsciiDoc is to be read with again: an object that it does not have is written as
     *     JSON; {@code null} for {@link AdocSchema#DEFAULT}
     * @param renderers what to write otherwise than by default
     * @param onDegradation is told, once, what got lost, when something did; or {@code null}
     */
    public record Options(Schema schema, Renderers renderers, Consumer<DegradationReport> onDegradation) {

        public static Options defaults() {
            return new Options(null, Renderers.defaults(), null);
        }

        public Options withSchema(Schema it) {
            return new Options(it, renderers, onDegradation);
        }

        public Options withRenderers(Renderers it) {
            return new Options(schema, it, onDegradation);
        }

        public Options withDegradations(Consumer<DegradationReport> it) {
            return new Options(schema, renderers, it);
        }
    }

    private PortableTextToAdoc() {}

    public static String convert(List<? extends Node> nodes) {
        return convert(nodes, Options.defaults());
    }

    /** @return AsciiDoc without a line end at its end; empty when there are no nodes */
    public static String convert(List<? extends Node> nodes, Options options) {
        Writing writing = new Writing(options, nodes);
        String adoc = writing.write(nodes);
        if (options.onDegradation() != null && !writing.degradations().isEmpty()) {
            options.onDegradation().accept(DegradationReport.of("Portable Text", writing.degradations()));
        }
        return adoc;
    }
}
