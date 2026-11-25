package com.calpano.adoc.asciidoctor;

/** {@code inline.rb}. */
final class Inline extends Node {

    final String text;
    final String type;
    String target;

    Inline(Node parent, String context, String text, String type, Attrs attributes) {
        super(parent, context, attributes);
        this.text = text;
        this.type = type;
    }

    Inline(Node parent, String context, String text, String type) {
        this(parent, context, text, type, null);
    }

    Inline target(String target) {
        this.target = target;
        return this;
    }

    String convert() {
        return document.converter.inline(this);
    }

    String alt() {
        return attr("alt", "");
    }

    @Override
    String reftext() {
        return text == null ? null : applyReftext(text);
    }

    private String applyReftext(String value) {
        return applySubs(value, java.util.List.of("specialcharacters", "quotes", "replacements"));
    }

    @Override
    String xreftext(String style) {
        return reftext();
    }
}
