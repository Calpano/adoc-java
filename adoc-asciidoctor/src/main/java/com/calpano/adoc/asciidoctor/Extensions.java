package com.calpano.adoc.asciidoctor;

import com.calpano.portabletext.highlight.Highlighter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * What to understand beyond AsciiDoc: {@code extensions.rb}, for extensions in Java.
 *
 * <pre>{@code
 * Extensions extensions = new Extensions();
 * extensions.block("shout", (parent, reader, attributes) ->
 *         Nodes.block(parent, "paragraph", List.of(String.join(" ", reader.readLines()).toUpperCase()), attributes))
 *     .contexts("paragraph").contentModel("simple");
 * Asciidoctor.convert(source, Asciidoctor.Options.defaults().withExtensions(extensions));
 * }</pre>
 *
 * <p>A registry may be used for many documents, as long as its processors may.
 */
public final class Extensions {

    /** Adds extensions by a name, found with {@link java.util.ServiceLoader}. */
    public interface Provider {

        /** What the command line's {@code -r} calls it. */
        String name();

        void register(Extensions extensions);
    }

    /** Changes the lines before they are read. */
    @FunctionalInterface
    public interface Preprocessor {
        void process(Document document, Reader reader);
    }

    /** Changes the document before it is converted. */
    @FunctionalInterface
    public interface TreeProcessor {
        void process(Document document);
    }

    /** Changes the output. */
    @FunctionalInterface
    public interface Postprocessor {
        String process(Document document, String output);
    }

    /** Adds to the head, header or footer of a page; {@code null} adds nothing. */
    @FunctionalInterface
    public interface DocinfoProcessor {
        String process(Document document);
    }

    /** Takes care of an include directive, usually with {@link PreprocessorReader#pushInclude}. */
    @FunctionalInterface
    public interface IncludeProcessor {
        void process(Document document, PreprocessorReader reader, String target, Attrs attributes);
    }

    /** Makes a block of the lines in {@code reader}, or {@code null} for none. */
    @FunctionalInterface
    public interface BlockProcessor {
        Block process(Block parent, Reader reader, Attrs attributes);
    }

    /** Makes a block of {@code name::target[attributes]}, or {@code null} for none. */
    @FunctionalInterface
    public interface BlockMacroProcessor {
        Block process(Block parent, String target, Attrs attributes);
    }

    /** Makes an inline node of {@code name:target[attributes]}, or {@code null} for none. */
    @FunctionalInterface
    public interface InlineMacroProcessor {
        Inline process(Node parent, String target, Attrs attributes);
    }

    /** How a block or macro is read. Changed by the calls that follow its registration. */
    public static final class Syntax {

        final Object processor;
        Set<String> contexts = Set.of("open", "paragraph");
        String contentModel;
        List<String> positional = List.of();
        Map<String, String> defaults = Map.of();
        Pattern pattern;
        boolean isShort;

        private Syntax(Object processor, String contentModel) {
            this.processor = processor;
            this.contentModel = contentModel;
        }

        /** The kinds of block that may have the name as their style: {@code paragraph}, {@code listing}, and so on. */
        public Syntax contexts(String... names) {
            contexts = Set.of(names);
            return this;
        }

        /**
         * How the content is read: {@code compound}, the default for blocks, {@code simple}, {@code verbatim},
         * {@code raw} or {@code skip}; for macros {@code attributes}, the default, or {@code text}.
         */
        public Syntax contentModel(String model) {
            contentModel = model;
            return this;
        }

        /** The names of the attributes that are given by their position, the style of a block not counted. */
        public Syntax positional(String... names) {
            positional = List.of(names);
            return this;
        }

        public Syntax defaults(Map<String, String> attributes) {
            defaults = new LinkedHashMap<>(attributes);
            return this;
        }

        /** An inline macro without a target, {@code name:[attributes]}. The target is then what is in the brackets. */
        public Syntax shortFormat() {
            isShort = true;
            return this;
        }

        /** An inline macro of another form, with the groups {@code target} and {@code content}, or two that stand for them. */
        public Syntax pattern(Pattern form) {
            pattern = form;
            return this;
        }
    }

    private record Docinfo(String location, DocinfoProcessor processor) {}

    private record Include(BiPredicate<Document, String> handles, IncludeProcessor processor) {}

    private final List<Preprocessor> preprocessors = new ArrayList<>();
    private final List<TreeProcessor> treeProcessors = new ArrayList<>();
    private final List<Postprocessor> postprocessors = new ArrayList<>();
    private final List<Docinfo> docinfos = new ArrayList<>();
    private final List<Include> includes = new ArrayList<>();
    private final Map<String, Syntax> blocks = new LinkedHashMap<>();
    private final Map<String, Syntax> blockMacros = new LinkedHashMap<>();
    private final Map<String, Syntax> inlineMacros = new LinkedHashMap<>();
    private final Map<String, Highlighter> highlighters = new LinkedHashMap<>();

    public Extensions preprocessor(Preprocessor processor) {
        preprocessors.add(processor);
        return this;
    }

    public Extensions treeProcessor(TreeProcessor processor) {
        treeProcessors.add(processor);
        return this;
    }

    public Extensions postprocessor(Postprocessor processor) {
        postprocessors.add(processor);
        return this;
    }

    /** @param location {@code head}, {@code header} or {@code footer} */
    public Extensions docinfo(String location, DocinfoProcessor processor) {
        docinfos.add(new Docinfo(location, processor));
        return this;
    }

    /** @param handles whether a target is for this processor */
    public Extensions include(BiPredicate<Document, String> handles, IncludeProcessor processor) {
        includes.add(new Include(handles, processor));
        return this;
    }

    /** @param name the value of {@code source-highlighter} that asks for it */
    public Extensions highlighter(String name, Highlighter highlighter) {
        highlighters.put(name, highlighter);
        return this;
    }

    public Syntax block(String name, BlockProcessor processor) {
        return register(blocks, name, new Syntax(processor, "compound"));
    }

    public Syntax blockMacro(String name, BlockMacroProcessor processor) {
        return register(blockMacros, name, new Syntax(processor, "attributes"));
    }

    public Syntax inlineMacro(String name, InlineMacroProcessor processor) {
        return register(inlineMacros, name, new Syntax(processor, "attributes"));
    }

    private static Syntax register(Map<String, Syntax> all, String name, Syntax syntax) {
        if (!Rx.matches(Rx.MACRO_NAME, name)) {
            throw new IllegalArgumentException("invalid name for an extension: " + name);
        }
        all.put(name, syntax);
        return syntax;
    }

    // ------------------------------------------------------------------ for the engine

    void preprocess(Document document, PreprocessorReader reader) {
        preprocessors.forEach(processor -> processor.process(document, reader));
    }

    void processTree(Document document) {
        treeProcessors.forEach(processor -> processor.process(document));
    }

    String postprocess(Document document, String output) {
        String result = output;
        for (Postprocessor processor : postprocessors) {
            result = processor.process(document, result);
        }
        return result;
    }

    List<String> docinfo(Document document, String location) {
        List<String> content = new ArrayList<>();
        for (Docinfo docinfo : docinfos) {
            String text = docinfo.location().equals(location) ? docinfo.processor().process(document) : null;
            if (text != null) {
                content.add(text);
            }
        }
        return content;
    }

    IncludeProcessor includeProcessor(Document document, String target) {
        for (Include include : includes) {
            if (include.handles().test(document, target)) {
                return include.processor();
            }
        }
        return null;
    }

    Highlighter highlighter(String name) {
        return highlighters.get(name);
    }

    /** The extension for a block of a kind, or {@code null}. */
    Syntax block(String name, String context) {
        Syntax syntax = blocks.get(name);
        return syntax != null && syntax.contexts.contains(context) ? syntax : null;
    }

    Syntax blockMacro(String name) {
        return blockMacros.get(name);
    }

    String inlineMacros(Node node, String source) {
        String text = source;
        for (Map.Entry<String, Syntax> entry : inlineMacros.entrySet()) {
            Syntax syntax = entry.getValue();
            if (syntax.pattern == null) {
                syntax.pattern = Rx.rx("\\\\?" + entry.getKey() + ":" + (syntax.isShort ? "(){0}" : "(\\S+?)")
                        + "\\[(|.*?[^\\\\])\\]");
            }
            text = Rx.gsub(syntax.pattern, text, m -> inlineMacro(node, syntax, m));
        }
        return text;
    }

    private static String group(MatchResult m, Syntax syntax, String name, int number) {
        Map<String, Integer> names = syntax.pattern.namedGroups();
        return names.isEmpty()
                ? number <= m.groupCount() ? m.group(number) : null
                : names.containsKey(name) ? m.group(names.get(name)) : null;
    }

    private static String inlineMacro(Node node, Syntax syntax, MatchResult m) {
        if (m.group().startsWith("\\")) {
            return m.group().substring(1);
        }
        String target = syntax.isShort && syntax.pattern.namedGroups().isEmpty() ? null : group(m, syntax, "target", 1);
        String content = group(m, syntax, "content", 2);
        Attrs attributes = new Attrs(syntax.defaults);
        if (content != null) {
            if (content.isEmpty()) {
                if (!syntax.contentModel.equals("attributes")) {
                    attributes.put("text", content);
                }
            } else {
                content = Node.normalizeText(content, true, true);
                if (syntax.contentModel.equals("attributes")) {
                    node.parseAttributes(content, syntax.positional, attributes, false);
                } else {
                    attributes.put("text", content);
                }
            }
            target = target == null && syntax.isShort ? content : target;
        }
        Inline replacement = ((InlineMacroProcessor) syntax.processor).process(node, target, attributes);
        if (replacement == null) {
            return "";
        }
        Object subs = replacement.attributes.remove("subs");
        if (subs != null) {
            List<String> resolved = node.resolveSubs(subs.toString(), true, null, "custom inline macro");
            if (resolved != null) {
                replacement.text = node.applySubs(replacement.text, resolved);
            }
        }
        return replacement.convert();
    }
}
