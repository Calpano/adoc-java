package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Node;
import com.calpano.portabletext.Schema;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;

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
        Writing writing = new Writing(options, nodes, true, Set.of());
        String adoc = writing.write(nodes);
        if (writing.isOurs(nodes)) {
            // Parts have been read alone. A part may not say the same among the others.
            int differs = writing.difference(nodes, adoc);
            Set<Integer> carried = new HashSet<>();
            for (int i = 0; differs >= 0 && i <= nodes.size(); i++) {
                writing = new Writing(options, nodes, false, carried);
                adoc = writing.write(nodes);
                differs = writing.difference(nodes, adoc);
                if (differs >= 0) {
                    if (i > 8) {
                        IntStream.range(0, nodes.size()).forEach(carried::add);
                    }
                    for (int at = Math.min(differs, nodes.size() - 1); at >= 0 && !carried.add(at); at--) {
                        // The one before it makes it what it is, then.
                    }
                }
            }
        }
        if (options.onDegradation() != null && !writing.degradations().isEmpty()) {
            options.onDegradation().accept(DegradationReport.of("Portable Text", writing.degradations()));
        }
        return adoc;
    }
}
