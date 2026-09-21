package com.calpano.adoc.model;

import java.util.List;

/**
 * Everything that precedes a block's first significant line: the exact whitespace gap, then any
 * contiguous metadata lines.
 *
 * <p>The gap is stored verbatim, including blank lines and any spaces they contain. Trivia belongs
 * to the node that <em>follows</em> it, so inserting a block does not orphan the whitespace around
 * it.
 */
public record BlockMeta(String gapBefore, List<MetaLine> lines) {

    public static final BlockMeta NONE = new BlockMeta("", List.of());

    public BlockMeta {
        lines = List.copyOf(lines);
    }

    public static BlockMeta gap(String gapBefore) {
        return new BlockMeta(gapBefore, List.of());
    }

    /** The effective attribute list, merged over all {@code [...]} lines, or {@code null}. */
    public AttrList attrs() {
        AttrList last = null;
        for (MetaLine line : lines) {
            if (line instanceof MetaLine.AttrLine a) {
                last = a.attrs();
            }
        }
        return last;
    }

    public String title() {
        for (MetaLine line : lines) {
            if (line instanceof MetaLine.TitleLine t) {
                return t.title();
            }
        }
        return null;
    }

    /** The block title parsed into inlines, empty when there is no title or it was not parsed. */
    public List<Inline> titleInlines() {
        for (MetaLine line : lines) {
            if (line instanceof MetaLine.TitleLine t) {
                return t.inlines();
            }
        }
        return List.of();
    }

    public String id() {
        for (MetaLine line : lines) {
            if (line instanceof MetaLine.AnchorLine a) {
                return a.id();
            }
        }
        AttrList attrs = attrs();
        return attrs == null ? null : attrs.id();
    }

    /** The block style, e.g. {@code source}, {@code NOTE}, {@code discrete}. */
    public String style() {
        AttrList attrs = attrs();
        return attrs == null ? null : attrs.style();
    }

    public boolean hasStyle(String style) {
        return style.equals(style());
    }
}
