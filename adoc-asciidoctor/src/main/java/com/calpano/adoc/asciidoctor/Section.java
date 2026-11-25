package com.calpano.adoc.asciidoctor;

import java.util.Locale;

/** {@code section.rb}. */
public final class Section extends Block {

    int index;
    int givenLevel;
    String sectname;
    boolean special;
    /** {@code "true"}, {@code "chapter"}, or {@code null} when the section has no number. */
    String numbered;

    Section(Node parent, Integer level) {
        super(parent, "section", "compound");
        if (parent instanceof Section section) {
            this.level = level == null ? section.level + 1 : level;
            this.special = section.special;
        } else {
            this.level = level == null ? 1 : level;
        }
    }

    /** The level that the title is written with; a special section at level 0 is at level 1. */
    public int givenLevel() {
        return givenLevel;
    }

    @Override
    public boolean hasSections() {
        return nextSectionIndex > 0;
    }

    public String name() {
        return sectname;
    }

    /** @param append what follows the number, or {@code null} for the delimiter */
    String sectnum(String delimiter, String append) {
        String between = delimiter == null ? "" : delimiter;
        String end = append == null ? between : append;
        String own = numeral == null ? "" : numeral;
        return level > 1 && parent instanceof Section section
                ? section.sectnum(delimiter, between) + own + end
                : own + end;
    }

    String sectnum() {
        return sectnum(".", null);
    }

    @Override
    String xreftext(String xrefstyle) {
        String value = reftext();
        if (!Str.empty(value)) {
            return value;
        }
        if (xrefstyle == null) {
            return title();
        }
        boolean emphasised = "chapter".equals(sectname) || "appendix".equals(sectname);
        String basic = emphasised ? subQuotes("_%s_").replace("%s", title()) : title();
        if (numbered == null || !(xrefstyle.equals("full") || xrefstyle.equals("short"))) {
            return basic;
        }
        String signifier = document.attributes.str(sectname + "-refsig");
        String prefix = signifier == null ? "" : signifier + " ";
        return xrefstyle.equals("full")
                ? prefix + sectnum(".", ",") + " " + (emphasised ? basic : quotedTitle())
                : prefix + sectnum(".", "");
    }

    static String generateId(String title, Document document) {
        Attrs attrs = document.attributes;
        String prefix = attrs.str("idprefix", "_");
        String separator = attrs.str("idseparator");
        boolean noSeparator = false;
        if (separator == null) {
            separator = "_";
        } else if (separator.isEmpty()) {
            noSeparator = true;
        } else if (separator.length() > 1) {
            separator = Str.firstChar(separator);
            attrs.put("idseparator", separator);
        }
        String id = prefix + Rx.INVALID_SECTION_ID_CHARS.matcher(title.toLowerCase(Locale.ROOT)).replaceAll("");
        if (noSeparator) {
            id = id.replace(" ", "");
        } else {
            StringBuilder squeezed = new StringBuilder();
            boolean replaced = false;
            for (char c : id.toCharArray()) {
                if (c == ' ' || c == '.' || c == '-' || c == separator.charAt(0)) {
                    if (!replaced) {
                        squeezed.append(separator);
                    }
                    replaced = true;
                } else {
                    squeezed.append(c);
                    replaced = false;
                }
            }
            id = Str.chomp(squeezed.toString(), separator);
            if (prefix.isEmpty() && id.startsWith(separator)) {
                id = id.substring(1);
            }
        }
        if (!document.catalog.refs.containsKey(id)) {
            return id;
        }
        int count = 2;
        while (document.catalog.refs.containsKey(id + separator + count)) {
            count++;
        }
        return id + separator + count;
    }
}
