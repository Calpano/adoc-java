package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Schema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Which type of the schema each construct of AsciiDoc becomes.
 *
 * @param styles for {@code normal}, {@code h1} to {@code h6} and {@code blockquote}
 * @param lists for {@code bullet}, {@code number} and {@code task}
 * @param decorators for {@code strong}, {@code em}, {@code code}, {@code strikeThrough}, {@code underline},
 *     {@code highlight}, {@code subscript} and {@code superscript}
 * @param link for links and cross references
 * @param types for {@code code}, {@code horizontalRule}, {@code image}, {@code html}, {@code callout},
 *     {@code table}, {@code definitionList}, {@code example}, {@code sidebar}, {@code math}, {@code video},
 *     {@code audio} and {@code footnote}; and, for who wants an object rather than blocks of text,
 *     {@code blockquote} and {@code list}
 */
public record Matchers(
        Map<String, Named> styles,
        Map<String, Named> lists,
        Map<String, Named> decorators,
        Typed link,
        Map<String, Typed> types) {

    /** @param keys makes a new key each time */
    public record Context(Schema schema, Supplier<String> keys) {}

    /** The name that the construct has in the schema, or {@code null} when it has none. */
    @FunctionalInterface
    public interface Named {
        String match(Context context);
    }

    /** What the construct becomes, or {@code null} when the schema has nothing for it. */
    @FunctionalInterface
    public interface Typed {

        /**
         * @param value its data, as the default type of the same name has it in its fields
         * @param inline whether it is among spans
         */
        Node match(Context context, Map<String, Object> value, boolean inline);
    }

    public Matchers {
        styles = Map.copyOf(styles);
        lists = Map.copyOf(lists);
        decorators = Map.copyOf(decorators);
        types = Map.copyOf(types);
    }

    public static Matchers defaults() {
        Map<String, Named> styles = new LinkedHashMap<>();
        for (String name : new String[] {"normal", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote"}) {
            styles.put(name, context -> context.schema().styles().contains(name) ? name : null);
        }
        Map<String, Named> lists = new LinkedHashMap<>();
        for (String name : new String[] {"bullet", "number", "task"}) {
            lists.put(name, context -> context.schema().lists().contains(name) ? name : null);
        }
        Map<String, Named> decorators = new LinkedHashMap<>();
        for (String name : new String[] {"strong", "em", "code", "underline", "highlight", "subscript", "superscript"}) {
            decorators.put(name, decorator(name));
        }
        decorators.put("strikeThrough", decorator("strike-through"));
        Map<String, Typed> types = new LinkedHashMap<>();
        types.put("code", object("code", "code"));
        types.put("horizontalRule", object("horizontal-rule", null));
        types.put("image", object("image", "src"));
        types.put("html", object("html", "html"));
        types.put("callout", object("callout", "content"));
        types.put("table", object("table", "rows"));
        types.put("definitionList", object("definition-list", "items"));
        types.put("example", object("example", "content"));
        types.put("sidebar", object("sidebar", "content"));
        types.put("math", object("math", "formula"));
        types.put("video", object("video", "src"));
        types.put("audio", object("audio", "src"));
        types.put("footnote", object("footnote", "content"));
        return new Matchers(styles, lists, decorators, (context, value, inline) ->
                context.schema().annotation("link") == null || !context.schema().annotation("link").hasField("href")
                        ? null : new ObjectNode("link", context.keys().get(), value), types);
    }

    private static Named decorator(String name) {
        return context -> context.schema().decorators().contains(name) ? name : null;
    }

    /** @param needed a field that the type must have to be what is meant */
    private static Typed object(String name, String needed) {
        return (context, value, inline) -> {
            Schema.Type type = inline ? context.schema().inlineObject(name) : context.schema().blockObject(name);
            return type == null || needed != null && !type.hasField(needed)
                    ? null : new ObjectNode(name, context.keys().get(), value);
        };
    }

    public Matchers withStyle(String construct, Named matcher) {
        return new Matchers(with(styles, construct, matcher), lists, decorators, link, types);
    }

    public Matchers withList(String construct, Named matcher) {
        return new Matchers(styles, with(lists, construct, matcher), decorators, link, types);
    }

    public Matchers withDecorator(String construct, Named matcher) {
        return new Matchers(styles, lists, with(decorators, construct, matcher), link, types);
    }

    public Matchers withLink(Typed matcher) {
        return new Matchers(styles, lists, decorators, matcher, types);
    }

    public Matchers withType(String construct, Typed matcher) {
        return new Matchers(styles, lists, decorators, link, with(types, construct, matcher));
    }

    private static <T> Map<String, T> with(Map<String, T> map, String name, T value) {
        Map<String, T> changed = new LinkedHashMap<>(map);
        changed.put(name, value);
        return changed;
    }
}
