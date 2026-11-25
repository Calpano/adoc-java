package com.calpano.adoc.js;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.portabletext.AdocEdit;
import com.calpano.adoc.portabletext.AdocSchema;
import com.calpano.adoc.portabletext.AdocToPortableText;
import com.calpano.adoc.portabletext.Degradation;
import com.calpano.adoc.portabletext.DegradationReport;
import com.calpano.adoc.portabletext.PortableTextToAdoc;
import com.calpano.adoc.portabletext.Renderers;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Schema;
import com.calpano.portabletext.Schema.Field;
import com.calpano.portabletext.Schema.Kind;
import com.calpano.portabletext.Schema.Type;
import com.calpano.portabletext.Validator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import jsinterop.annotations.JsFunction;
import jsinterop.annotations.JsType;

/** Portable Text for {@code entry.js}. Values go to and fro as JSON, which JavaScript reads faster than it walks them. */
@JsType(namespace = "adocjs")
public final class PortableTextApi {

    /** Is told something, as JSON. */
    @JsFunction
    public interface Listener {
        void on(String json);
    }

    @JsFunction
    public interface KeySource {
        String get();
    }

    @JsFunction
    public interface Nested {
        String render(String json);
    }

    /** Writes AsciiDoc for something that has a renderer, by kind and name; {@code data} is JSON. */
    @JsFunction
    public interface Renderer {
        String render(String kind, String name, String data, Nested nested);
    }

    private PortableTextApi() {}

    /**
     * @param schema JSON, or {@code null} for the schema of AsciiDoc
     * @param how the options for AsciiDoc, from {@link Adoc#options}
     */
    private static AdocToPortableText.Options reading(
            String schema, KeySource keys, String inlineHtml, String typography, Listener onDegradation, Object how) {
        AdocToPortableText.Options options = AdocToPortableText.Options.defaults()
                .withInlineHtml(AdocToPortableText.InlineHtml.valueOf(inlineHtml.toUpperCase(Locale.ROOT)))
                .withTypography(AdocToPortableText.Typography.valueOf(typography.toUpperCase(Locale.ROOT)))
                .withDegradations(reporting(onDegradation));
        if (schema != null) {
            options = options.withSchema(schema(schema));
        }
        if (keys != null) {
            options = options.withKeys(keys::get);
        }
        return how == null ? options : options.withAsciidoctor((Asciidoctor.Options) how);
    }

    private static PortableTextToAdoc.Options writing(
            String schema, String[] renderers, Renderer renderer, String hardBreak, Listener onDegradation) {
        Renderers all = Renderers.defaults();
        for (int i = 0; i + 1 < renderers.length; i += 2) {
            String kind = renderers[i];
            String name = renderers[i + 1];
            switch (kind) {
                case "type" -> all = all.withType(name, (object, inline, nested) ->
                        renderer.render(kind, name, data("value", object.toJson(), "isInline", inline), nested(nested)));
                case "unknownType" -> all = all.withUnknownType((object, inline, nested) ->
                        renderer.render(kind, name, data("value", object.toJson(), "isInline", inline), nested(nested)));
                case "style" -> all = all.withStyle(name, (block, children) ->
                        renderer.render(kind, name, data("value", block.toJson(), "children", children), null));
                case "mark" -> all = all.withMark(name, (definition, children, text) -> renderer.render(kind, name,
                        data("value", definition == null ? null : definition.toJson(), "children", children, "text", text), null));
                default -> all = all.withListItem(name, (block, children, depth, index) -> renderer.render(kind, name,
                        data("value", block.toJson(), "children", children, "depth", depth, "index", index), null));
            }
        }
        PortableTextToAdoc.Options options = PortableTextToAdoc.Options.defaults()
                .withRenderers(hardBreak == null ? all : all.withHardBreak(hardBreak))
                .withDegradations(reporting(onDegradation));
        return schema == null ? options : options.withSchema(schema(schema));
    }

    private static Nested nested(Renderers.Nested nested) {
        return json -> nested.render(PortableText.parse(json));
    }

    private static String data(Object... namesAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            map.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return Json.write(map);
    }

    public static String read(
            String source, String schema, KeySource keys, String inlineHtml, String typography, Listener onDegradation,
            Object how) {
        return PortableText.write(AdocToPortableText.convert(
                source, reading(schema, keys, inlineHtml, typography, onDegradation, how)));
    }

    public static String write(
            String json, String schema, String[] renderers, Renderer renderer, String hardBreak, Listener onDegradation) {
        return PortableTextToAdoc.convert(PortableText.parse(json), writing(schema, renderers, renderer, hardBreak, onDegradation));
    }

    /** @param json what is stored */
    public static String edit(
            String json, String adoc, String schema, KeySource keys, String inlineHtml, String typography, Object how,
            Listener onReconciliation) {
        AdocEdit.Options options = AdocEdit.Options.defaults()
                .withReading(reading(schema, keys, inlineHtml, typography, null, how));
        if (schema != null) {
            options = options.withWriting(PortableTextToAdoc.Options.defaults().withSchema(schema(schema)));
        }
        if (onReconciliation != null) {
            options = options.withReconciliation(it -> {
                List<Object> preserved = new ArrayList<>();
                it.preserved().forEach(one -> preserved.add(
                        map("key", one.key(), "basis", one.basis().name(), "path", one.path())));
                onReconciliation.on(data("matched", it.matched(), "preserved", preserved, "renamed", it.renamed(),
                        "hiddenLosses", degradations(it.hiddenLosses()), "adocLosses", degradations(it.adocLosses())));
            });
        }
        return PortableText.write(AdocEdit.apply(PortableText.parse(json), adoc, options));
    }

    /** The problems of the nodes, as JSON. */
    public static String validate(String json, String schema) {
        List<Object> problems = new ArrayList<>();
        Validator.validate(PortableText.parse(json), schema == null ? AdocSchema.DEFAULT : schema(schema))
                .forEach(it -> problems.add(it.toString()));
        return Json.write(problems);
    }

    public static String toPlainText(String json) {
        return PortableText.toPlainText(PortableText.parse(json));
    }

    private static Consumer<DegradationReport> reporting(Listener listener) {
        return listener == null ? null : report -> listener.on(
                data("message", report.message(), "degradations", degradations(report.degradations())));
    }

    private static List<Object> degradations(List<Degradation> all) {
        List<Object> result = new ArrayList<>();
        all.forEach(it -> result.add(
                map("type", it.type().name(), "message", it.message(), "snippet", it.snippet(), "path", it.path())));
        return result;
    }

    private static Map<String, Object> map(Object... namesAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            map.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return map;
    }

    // ------------------------------------------------------------------ schemas

    /** The schema of AsciiDoc, as JSON. */
    public static String defaultSchema() {
        Schema schema = AdocSchema.DEFAULT;
        return data("block", map("fields", fields(schema.blockFields())), "styles", named(schema.styles()),
                "lists", named(schema.lists()), "decorators", named(schema.decorators()),
                "annotations", types(schema.annotations()), "blockObjects", types(schema.blockObjects()),
                "inlineObjects", types(schema.inlineObjects()));
    }

    private static List<Object> named(List<String> names) {
        List<Object> all = new ArrayList<>();
        names.forEach(it -> all.add(map("name", it)));
        return all;
    }

    private static List<Object> types(List<Type> types) {
        List<Object> all = new ArrayList<>();
        types.forEach(it -> all.add(map("name", it.name(), "fields", fields(it.fields()))));
        return all;
    }

    private static List<Object> fields(List<Field> fields) {
        List<Object> all = new ArrayList<>();
        fields.forEach(it -> {
            Map<String, Object> field = map("name", it.name(), "type", it.kind().name().toLowerCase(Locale.ROOT));
            if (!it.of().isEmpty()) {
                field.put("of", types(it.of()));
            }
            all.add(field);
        });
        return all;
    }

    private static Schema schema(String json) {
        Map<?, ?> map = (Map<?, ?>) Json.parse(json);
        Map<?, ?> block = map.get("block") instanceof Map<?, ?> it ? it : new LinkedHashMap<>();
        List<String> styles = names(map.get("styles"));
        if (!styles.contains("normal")) {
            styles.add(0, "normal");
        }
        return new Schema(fieldsOf(block.get("fields")), styles, names(map.get("lists")), names(map.get("decorators")),
                typesOf(map.get("annotations")), typesOf(map.get("blockObjects")), typesOf(map.get("inlineObjects")));
    }

    private static List<?> list(Object value) {
        return value instanceof List<?> list ? list : new ArrayList<>();
    }

    private static String name(Object value) {
        Object name = value instanceof Map<?, ?> map ? map.get("name") : value;
        return String.valueOf(name);
    }

    private static List<String> names(Object value) {
        List<String> names = new ArrayList<>();
        list(value).forEach(it -> names.add(name(it)));
        return names;
    }

    private static List<Type> typesOf(Object value) {
        List<Type> types = new ArrayList<>();
        list(value).forEach(it -> types.add(new Type(name(it), it instanceof Map<?, ?> map
                ? fieldsOf(map.get("fields")) : new ArrayList<>())));
        return types;
    }

    private static List<Field> fieldsOf(Object value) {
        List<Field> fields = new ArrayList<>();
        for (Object it : list(value)) {
            Map<?, ?> map = it instanceof Map<?, ?> given ? given : new LinkedHashMap<>();
            Object type = map.get("type");
            fields.add(new Field(name(it), type == null ? Kind.STRING : Kind.valueOf(type.toString().toUpperCase(Locale.ROOT)),
                    typesOf(map.get("of"))));
        }
        return fields;
    }
}
