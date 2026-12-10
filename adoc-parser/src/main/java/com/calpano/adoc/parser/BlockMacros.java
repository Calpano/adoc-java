package com.calpano.adoc.parser;

import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The block macros a parse knows: a line {@code name::target[attrs]} is a block macro only if its
 * name is one of them, and otherwise a line of text, as in Asciidoctor, where a name that no
 * extension registered makes a paragraph. The preprocessor directives -- {@code include},
 * {@code ifdef}, {@code ifndef}, {@code ifeval}, {@code endif} -- are not block macros and are
 * always known.
 *
 * <p>{@link #ASCIIDOCTOR} holds what Asciidoctor knows without extensions and is what a parse uses
 * unless {@link #in} says otherwise:
 *
 * <pre>{@code
 * Document doc = BlockMacros.ASCIIDOCTOR.with(BlockMacros.DIAGRAMS).in(() -> Asciidoc.parse(text));
 * }</pre>
 */
public final class BlockMacros {

    /** The block macros of Asciidoctor itself. */
    public static final Set<String> BUILT_IN = Set.of("image", "video", "audio", "toc");

    /** The preprocessor directives, which are known to every parse. */
    public static final Set<String> DIRECTIVES = Set.of("include", "ifdef", "ifndef", "ifeval", "endif");

    /** The block macros Asciidoctor Diagram registers, one per diagram type. */
    public static final Set<String> DIAGRAMS = Set.of("a2s", "actdiag", "barcode", "blockdiag", "bpmn",
            "bytefield", "c4plantuml", "d2", "dbml", "ditaa", "dot", "erd", "excalidraw", "gnuplot", "graphviz",
            "lilypond", "meme", "mermaid", "msc", "nomnoml", "nwdiag", "packetdiag", "pikchr", "pintora", "plantuml",
            "rackdiag", "salt", "seqdiag", "shaape", "smcat", "structurizr", "svgbob", "symbolator", "syntrax",
            "tikz", "umlet", "vega", "vegalite", "wavedrom");

    /** Asciidoctor without extensions. */
    public static final BlockMacros ASCIIDOCTOR = new BlockMacros(BUILT_IN);

    static final ScopedValue<BlockMacros> CURRENT = ScopedValue.newInstance();

    private final Set<String> names;

    private BlockMacros(Set<String> names) {
        this.names = Set.copyOf(names);
    }

    /** These block macros and those an extension registers. */
    public BlockMacros with(Set<String> registered) {
        Set<String> all = new TreeSet<>(names);
        all.addAll(registered);
        return new BlockMacros(all);
    }

    /** Whether a line {@code name::target[attrs]} is a block macro or a directive. */
    public boolean knows(String name) {
        return names.contains(name) || DIRECTIVES.contains(name);
    }

    /** The block macros, without the directives. */
    public Set<String> names() {
        return names;
    }

    /** Runs {@code parse} with these block macros known, includes and table cells parsed in it too. */
    public <T> T in(Supplier<T> parse) {
        return ScopedValue.where(CURRENT, this).call(parse::get);
    }

    /** The block macros of the parse that is running. */
    static BlockMacros current() {
        return CURRENT.orElse(ASCIIDOCTOR);
    }
}
