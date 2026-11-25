package com.calpano.adoc.js;

import com.calpano.adoc.asciidoctor.Attrs;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.asciidoctor.Highlighter;
import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.diagram.CustomDrawer;
import com.calpano.adoc.diagram.Diagrams;
import com.calpano.adoc.highlight.Scopes;
import com.calpano.adoc.js.jre.Pattern;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jsinterop.annotations.JsFunction;
import jsinterop.annotations.JsType;

/** The engine's extensions, for {@code registry.js}. */
@JsType(namespace = "adocjs")
public final class Registry {

    /** Any processor: what it is given depends on its kind. */
    @JsFunction
    public interface Process {
        Object process(Object a, Object b, Object c);
    }

    /** The tokens of each line, as kinds and texts in turns. */
    @JsFunction
    public interface Tokens {
        String[][] tokens(String source, String language);
    }

    @JsFunction
    public interface Stylesheet {
        String stylesheet(String style);
    }

    private final Extensions extensions = new Extensions();

    public Registry() {}

    Extensions extensions() {
        return extensions;
    }

    public void preprocessor(Process process) {
        extensions.preprocessor((document, reader) -> process.process(document, reader, null));
    }

    public void treeProcessor(Process process) {
        extensions.treeProcessor(document -> process.process(document, null, null));
    }

    public void postprocessor(Process process) {
        extensions.postprocessor((document, output) -> (String) process.process(document, output, null));
    }

    public void docinfo(String location, Process process) {
        extensions.docinfo(location, document -> (String) process.process(document, null, null));
    }

    /** @param handles is given the target; @param process the document and reader, the target and the attributes */
    public void include(Process handles, Process process) {
        extensions.include(
                (document, target) -> Boolean.TRUE.equals(handles.process(target, document, null)),
                (document, reader, target, attributes) ->
                        process.process(new Object[] {document, reader}, target, Views.flat(attributes)));
    }

    public void block(String name, Process process, String[] contexts, String model, String[] positional, String[] defaults) {
        Extensions.Syntax syntax = extensions.block(name, (parent, reader, attributes) ->
                (Block) process.process(parent, reader, Views.flat(attributes)));
        if (contexts.length > 0) {
            syntax.contexts(contexts);
        }
        shaped(syntax, model, positional, defaults);
    }

    public void blockMacro(String name, Process process, String model, String[] positional, String[] defaults) {
        shaped(extensions.blockMacro(name, (parent, target, attributes) ->
                (Block) process.process(parent, target, Views.flat(attributes))), model, positional, defaults);
    }

    public void inlineMacro(
            String name, Process process, String model, String[] positional, String[] defaults, boolean isShort, String pattern) {
        Extensions.Syntax syntax = extensions.inlineMacro(name, (parent, target, attributes) ->
                (Inline) process.process(parent, target, Views.flat(attributes)));
        if (isShort) {
            syntax.shortFormat();
        }
        if (pattern != null) {
            syntax.pattern(Pattern.compile(pattern, Pattern.MULTILINE | Pattern.UNIX_LINES));
        }
        shaped(syntax, model, positional, defaults);
    }

    private static void shaped(Extensions.Syntax syntax, String model, String[] positional, String[] defaults) {
        if (model != null) {
            syntax.contentModel(model);
        }
        syntax.positional(positional);
        Map<String, String> given = new LinkedHashMap<>();
        for (int i = 0; i < defaults.length; i += 2) {
            given.put(defaults[i], defaults[i + 1]);
        }
        syntax.defaults(given);
    }

    // ------------------------------------------------------------------ diagrams and highlighting

    public void diagrams() {
        new Diagrams().register(extensions);
    }

    public void drawer(String type, CustomDrawer.Draw draw) {
        CustomDrawer.register(extensions, type, draw);
    }

    public void highlighter(String name, Tokens tokens, Stylesheet stylesheet) {
        extensions.highlighter(name, new Highlighter() {
            @Override
            public List<List<Token>> tokens(String source, String language) {
                List<List<Token>> lines = new ArrayList<>();
                for (String[] line : tokens.tokens(source, language)) {
                    List<Token> found = new ArrayList<>();
                    for (int i = 0; i < line.length; i += 2) {
                        found.add(new Token(line[i], line[i + 1]));
                    }
                    lines.add(found);
                }
                return lines;
            }

            @Override
            public String stylesheet(String style) {
                return stylesheet.stylesheet(style);
            }
        });
    }

    /** The class of Rouge for TextMate's scopes, or {@code null}. */
    public static String scopeKind(String[] scopes) {
        return Scopes.kind(List.of(scopes));
    }
}
