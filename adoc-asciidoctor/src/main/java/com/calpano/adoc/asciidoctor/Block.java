package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** {@code abstract_block.rb} and {@code block.rb}. */
public class Block extends Node {

    static final Map<String, String> CAPTION_ATTRIBUTES = Map.of(
            "example", "example-caption", "figure", "figure-caption", "listing", "listing-caption", "table",
            "table-caption");

    String contentModel = "compound";
    final List<Block> blocks;
    /** Shared with other blocks, so it is replaced and not changed. */
    List<String> subs = List.of();
    List<String> lines = List.of();
    String title;
    private String convertedTitle;
    private String givenCaption;
    boolean idGenerated;
    private List<Document.Entry> trailingEntries = List.of();
    String caption;
    String numeral;
    String style;
    Integer level;
    private List<String> defaultSubs;
    int nextSectionIndex;
    int nextSectionOrdinal = 1;

    Block(Node parent, String context, String contentModel, List<String> source, Attrs attributes) {
        super(parent, context, attributes);
        // A document has many cells, and none of them has blocks.
        blocks = context.equals("table_cell") ? List.of() : new ArrayList<>();
        if (contentModel != null) {
            this.contentModel = contentModel;
        }
        if (source != null) {
            lines = new ArrayList<>(source);
        }
        if (context.equals("document") || context.equals("section")) {
            level = 0;
        } else if (parent instanceof Block block) {
            level = block.level;
        }
    }

    Block(Node parent, String context, String contentModel) {
        this(parent, context, contentModel, null, null);
    }

    /** Substitutions taken from another block, rather than from what this one is. */
    Block withSubs(List<String> given) {
        defaultSubs = new ArrayList<>(given);
        attributes.remove("subs");
        commitSubs();
        return this;
    }

    void commitSubs() {
        List<String> defaults = defaultSubs;
        if (defaults == null) {
            switch (contentModel) {
                case "simple" -> defaults = NORMAL_SUBS;
                case "verbatim" -> defaults = context.equals("verse") ? NORMAL_SUBS : VERBATIM_SUBS;
                case "raw" -> defaults = context.equals("stem") ? BASIC_SUBS : List.of();
                default -> {
                    return;
                }
            }
        }
        String custom = attributes.str("subs");
        if (custom != null) {
            List<String> resolved = resolveSubs(custom, false, defaults, context);
            subs = resolved == null ? List.of() : resolved;
        } else {
            subs = defaults;
        }
        if (context.equals("listing") && "source".equals(style) && document.codeFormat != null) {
            subs = new ArrayList<>(subs);
            subs.replaceAll(sub -> sub.equals("specialcharacters") ? "highlight" : sub);
        }
    }

    public String convert() {
        document.playbackAttributes(attributes);
        return document.converter.block(this);
    }

    public String content() {
        return switch (contentModel) {
            case "compound" -> {
                List<String> parts = new ArrayList<>();
                for (Block block : blocks) {
                    String part = block.convert();
                    parts.add(part == null ? "" : part);
                }
                yield String.join("\n", parts);
            }
            case "simple" -> applySubs(String.join("\n", lines), subs);
            case "verbatim", "raw" -> {
                String source = String.join("\n", lines);
                // One empty line is something to highlight, unlike no line.
                List<String> result = Str.lines(source.isEmpty() && !lines.isEmpty() && subs.contains("highlight")
                        ? highlight(source, false)
                        : applySubs(source, subs));
                if (result.size() < 2) {
                    yield result.isEmpty() ? "" : result.getFirst();
                }
                while (!result.isEmpty() && Str.rstrip(result.getFirst()).isEmpty()) {
                    result.removeFirst();
                }
                while (!result.isEmpty() && Str.rstrip(result.getLast()).isEmpty()) {
                    result.removeLast();
                }
                yield String.join("\n", result);
            }
            default -> "";
        };
    }

    public String source() {
        return String.join("\n", lines);
    }

    public void add(Block block) {
        if (block instanceof Section section && this instanceof Section) {
            assignNumeral(section);
        } else if (block instanceof Section section && this instanceof Document) {
            assignNumeral(section);
        }
        if (block.parent != this) {
            block.parent = this;
            block.document = document;
        }
        blocks.add(block);
    }

    public List<Block> blocks() {
        return blocks;
    }

    public List<String> lines() {
        return lines;
    }

    public String style() {
        return style;
    }

    public void setStyle(String value) {
        style = value;
    }

    public int level() {
        return level == null ? 0 : level;
    }

    /** {@code compound}, {@code simple}, {@code verbatim}, {@code raw} or {@code empty}. */
    public String contentModel() {
        return contentModel;
    }

    /** The blocks of a kind, here and below, in the order of the document. */
    public List<Block> find(String ofContext) {
        List<Block> found = new ArrayList<>();
        for (Block block : children()) {
            if (block.context.equals(ofContext)) {
                found.add(block);
            }
            found.addAll(block.find(ofContext));
        }
        return found;
    }

    List<Block> children() {
        return blocks;
    }

    public List<Section> sections() {
        List<Section> sections = new ArrayList<>();
        for (Block block : blocks) {
            if (block instanceof Section section) {
                sections.add(section);
            }
        }
        return sections;
    }

    public boolean hasSections() {
        return false;
    }

    public String alt() {
        String text = attributes.str("alt");
        if (text == null) {
            return "";
        }
        String safe = subSpecialchars(text);
        return text.equals(attributes.str("default-alt")) ? safe : subReplacements(safe);
    }

    String caption() {
        return caption;
    }

    public String captionedTitle() {
        return (caption == null ? "" : caption) + title();
    }

    public String title() {
        if (convertedTitle == null && title != null) {
            convertedTitle = applySubs(title);
        }
        return convertedTitle;
    }

    public boolean hasTitle() {
        return title != null;
    }

    public void setTitle(String value) {
        convertedTitle = null;
        title = value;
    }

    /** The title in the quotes the reference style asks for. */
    String quotedTitle() {
        return subQuotes(document.compatMode ? "``%s''" : "\"`%s`\"").replace("%s", title());
    }

    @Override
    String xreftext(String xrefstyle) {
        String value = reftext();
        if (!Str.empty(value)) {
            return value;
        }
        if (xrefstyle != null && title != null && !Str.empty(caption)) {
            String captionAttribute = CAPTION_ATTRIBUTES.get(context);
            String prefix = numeral != null && captionAttribute != null ? document.attributes.str(captionAttribute) : null;
            String label = prefix == null ? Str.chomp(caption, ". ") : prefix + " " + numeral;
            if (xrefstyle.equals("full")) {
                return label + ", " + quotedTitle();
            }
            return xrefstyle.equals("short") ? label : title();
        }
        return title();
    }

    /** The attribute entries between this block and the one before it. */
    @SuppressWarnings("unchecked")
    public List<Document.Entry> entries() {
        Object entries = attributes.get(":entries");
        return entries == null ? List.of() : (List<Document.Entry>) entries;
    }

    /** The attribute entries after the last block in this one. */
    public List<Document.Entry> trailingEntries() {
        return trailingEntries;
    }

    @SuppressWarnings("unchecked")
    void keepTrailing(Attrs attributes) {
        if (attributes.get(":entries") != null) {
            trailingEntries = new ArrayList<>(trailingEntries);
            trailingEntries.addAll((List<Document.Entry>) attributes.get(":entries"));
        }
    }

    /** Whether the id is made from the title, rather than given. */
    public boolean hasGeneratedId() {
        return idGenerated;
    }

    /** The caption that the block is given, instead of one that is made for it; {@code null} for none. */
    public String givenCaption() {
        return givenCaption;
    }

    public void assignCaption(String value, String captionContext) {
        if (caption != null || title == null) {
            return;
        }
        givenCaption = value;
        caption = value != null ? value : document.attributes.str("caption");
        if (caption != null) {
            return;
        }
        String name = CAPTION_ATTRIBUTES.get(captionContext);
        String prefix = name == null ? null : document.attributes.str(name);
        if (prefix != null) {
            numeral = String.valueOf(document.incrementAndStoreCounter(captionContext + "-number", this));
            caption = prefix + " " + numeral + ". ";
        }
    }

    void assignNumeral(Section section) {
        section.index = nextSectionIndex++;
        if (section.numbered == null) {
            return;
        }
        if ("appendix".equals(section.sectname)) {
            section.numeral = String.valueOf(document.counter("appendix-number", "A"));
            String label = document.attributes.str("appendix-caption");
            section.caption = label == null ? section.numeral + ". " : label + " " + section.numeral + ": ";
        } else if ("chapter".equals(section.sectname) || section.numbered.equals("chapter")) {
            section.numeral = String.valueOf(document.counter("chapter-number", "1"));
        } else {
            section.numeral = "part".equals(section.sectname)
                    ? Str.toRoman(nextSectionOrdinal)
                    : String.valueOf(nextSectionOrdinal);
            nextSectionOrdinal++;
        }
    }
}
