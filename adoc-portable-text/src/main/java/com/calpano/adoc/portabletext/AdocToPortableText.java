package com.calpano.adoc.portabletext;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.Schema;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** AsciiDoc to Portable Text. */
public final class AdocToPortableText {

    /** What becomes of HTML in a text, from a passthrough. */
    public enum InlineHtml {
        /** Each tag is an object, where the schema has an inline {@code html}. */
        OBJECT,
        SKIP,
        TEXT
    }

    /** What becomes of what AsciiDoc replaces, such as {@code (C)}, {@code ->}, {@code --} and apostrophes. */
    public enum Typography {
        /**
         * It stays as it is written. What is not replaced, although it looks as if it would be, has the
         * annotation {@code literal}, where the schema has it; what is replaced in code is what it is replaced by.
         */
        SOURCE,
        /** It becomes the character that AsciiDoc writes for it. */
        UNICODE
    }

    /**
     * @param schema what there may be
     * @param matchers what of it the constructs become
     * @param keys where keys come from, or {@code null} for random ones
     * @param onDegradation is told, once, what got lost, when something did; or {@code null}
     * @param asciidoctor how to read AsciiDoc; by default a document gets no access to files
     */
    public record Options(
            Schema schema,
            Matchers matchers,
            Supplier<String> keys,
            InlineHtml inlineHtml,
            Typography typography,
            Consumer<DegradationReport> onDegradation,
            Asciidoctor.Options asciidoctor) {

        public static Options defaults() {
            return new Options(AdocSchema.DEFAULT, Matchers.defaults(), null, InlineHtml.OBJECT, Typography.SOURCE, null,
                    Asciidoctor.Options.defaults());
        }

        public Options withSchema(Schema it) {
            return new Options(it, matchers, keys, inlineHtml, typography, onDegradation, asciidoctor);
        }

        public Options withMatchers(Matchers it) {
            return new Options(schema, it, keys, inlineHtml, typography, onDegradation, asciidoctor);
        }

        public Options withKeys(Supplier<String> it) {
            return new Options(schema, matchers, it, inlineHtml, typography, onDegradation, asciidoctor);
        }

        public Options withInlineHtml(InlineHtml it) {
            return new Options(schema, matchers, keys, it, typography, onDegradation, asciidoctor);
        }

        public Options withTypography(Typography it) {
            return new Options(schema, matchers, keys, inlineHtml, it, onDegradation, asciidoctor);
        }

        public Options withDegradations(Consumer<DegradationReport> it) {
            return new Options(schema, matchers, keys, inlineHtml, typography, it, asciidoctor);
        }

        public Options withAsciidoctor(Asciidoctor.Options it) {
            return new Options(schema, matchers, keys, inlineHtml, typography, onDegradation, it);
        }
    }

    private AdocToPortableText() {}

    public static List<Node> convert(String adoc) {
        return convert(adoc, Options.defaults());
    }

    public static List<Node> convert(String adoc, Options options) {
        Reading reading = new Reading(options);
        List<Node> nodes = reading.read(adoc);
        if (options.onDegradation() != null && !reading.degradations().isEmpty()) {
            options.onDegradation().accept(DegradationReport.of("AsciiDoc", reading.degradations()));
        }
        return nodes;
    }
}
