package com.calpano.adoc.features;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Converter;
import com.calpano.adoc.asciidoctor.Document;
import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.asciidoctor.ListBlock;
import com.calpano.adoc.asciidoctor.Section;
import com.calpano.adoc.asciidoctor.Table;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Which features of {@code docs/adoc-features.adoc} a document uses, and how often. Ids are those of that document.
 *
 * <p>Most features are read off what the engine makes of the document: it is converted with a converter that writes
 * nothing and counts each block and inline node instead. What the engine does not keep, such as comments, references
 * to attributes and typographic replacements, is looked for in the lines of the document, outside verbatim blocks.
 * Those lines are only the document's own, not those of the files it includes.
 */
public final class FeatureScan {

    /** The features that can be found in a document; the others of the list are about processors. */
    public static final List<String> FEATURES = List.of(
            "document-title", "author-revision", "attribute-entries", "attribute-references", "comments", "doctype",
            "includes", "conditionals",
            "section-headings", "ids-roles-options", "section-numbers", "special-sections", "discrete-headings", "toc",
            "paragraphs", "hard-line-breaks", "literal-paragraphs", "listing-blocks", "source-highlighting", "callouts",
            "literal-blocks", "admonitions", "example-blocks", "sidebars", "quotes", "verses", "open-blocks",
            "passthrough-blocks", "stem", "thematic-breaks", "page-breaks", "block-images", "video-audio",
            "block-titles", "collapsible",
            "unordered-lists", "ordered-lists", "checklists", "description-lists", "horizontal-qanda-lists",
            "list-continuation",
            "table-blocks", "table-header-footer", "table-columns", "table-spans", "table-cell-styles",
            "table-data-formats", "nested-tables",
            "strong-emphasis-code", "highlight", "sub-superscript", "underline-strike", "phrase-roles", "smart-quotes",
            "replacements", "character-references", "links", "autolinks", "cross-references", "inline-anchors",
            "footnotes", "inline-images", "icons", "ui-macros", "inline-passthrough", "index-terms", "bibliography",
            "counters", "man-pages", "diagrams");

    /** Not a feature: the engine failed on the document, so that only some of it was measured. */
    public static final String FAILED = "failed";

    private static final Set<String> SPECIAL_SECTIONS = Set.of("preface", "abstract", "appendix", "glossary",
            "bibliography", "index", "colophon", "dedication", "acknowledgments", "partintro");
    private static final Set<String> DIAGRAMS = Set.of("plantuml", "salt", "graphviz", "dot", "mermaid", "ditaa",
            "d2", "blockdiag", "seqdiag", "actdiag", "nwdiag", "packetdiag", "rackdiag", "c4plantuml", "bpmn",
            "bytefield", "erd", "gnuplot", "nomnoml", "pikchr", "structurizr", "svgbob", "symbolator", "tikz",
            "umlet", "vega", "vegalite", "wavedrom", "dbml", "excalidraw", "pintora", "a2s", "barcode", "lilypond",
            "meme", "msc", "shaape", "smcat", "syntrax");
    /** Options that the engine sets by itself, and that say nothing about what is written. */
    private static final Set<String> IMPLIED_OPTIONS = Set.of("header-option", "checklist-option");

    private static final Pattern DELIMITER = Pattern.compile("(-{4,}|\\.{4,}|\\+{4,}|/{4,}|`{3,}.*)");
    private static final Pattern LINE_COMMENT = Pattern.compile("//(?!/).*|//");
    private static final Pattern ENTRY = Pattern.compile(":!?([\\w][\\w-]*)!?:(\\s.*)?");
    private static final Pattern INCLUDE = Pattern.compile("include::\\S.*\\[.*]");
    private static final Pattern CONDITIONAL = Pattern.compile("(ifdef|ifndef|ifeval)::.*\\[.*]");
    private static final Pattern COUNTER = Pattern.compile("\\{counter2?:[\\w-]+(:[^}]*)?}");
    private static final Pattern REFERENCE = Pattern.compile("(?<!\\\\)\\{(?!counter2?:)[\\w][\\w-]*}");
    private static final Pattern CHARACTER = Pattern.compile("&(?:[a-zA-Z][a-zA-Z0-9]+|#\\d+|#x[0-9a-fA-F]+);");
    private static final Pattern REPLACEMENT = Pattern.compile(
            "\\((?:C|R|TM)\\)|\\w--\\w| -- |(?<!\\.)\\.\\.\\.(?!\\.)|(?<![<-])->|(?<![<=])=>|<-(?!-)|<=(?!=)|\\w'\\w");
    private static final Pattern PASSTHROUGH = Pattern.compile(
            "pass:[a-z,]*\\[|\\+\\+\\+.+?\\+\\+\\+|(?<![\\w+\\\\])\\+\\+?(?=\\S)[^+\\n]*?(?<=\\S)\\+\\+?(?![\\w+])");
    private static final Pattern INLINE_STEM = Pattern.compile("(?:stem|asciimath|latexmath):\\[");
    private static final Pattern DUPLICATED_CELL = Pattern.compile("(?:^|\\s)\\d+\\*[.<^>]*[a-z]?\\|");

    private FeatureScan() {}

    /** Counts per feature, in the order of {@link #FEATURES}, of those that occur. */
    public static Map<String, Integer> scan(String source, Path baseDir) {
        Counter counter = new Counter();
        Asciidoctor.Options options = Asciidoctor.Options.defaults()
                .withSafe(Asciidoctor.SafeMode.SAFE)
                .withLog(message -> {})
                .withConverter(counter);
        if (baseDir != null) {
            options = options.withBaseDir(baseDir);
        }
        try {
            Asciidoctor.convert(source, options);
        } catch (RuntimeException e) {
            // What could be counted until then is still counted.
            counter.count(FAILED);
        }
        lines(source, counter);
        Map<String, Integer> ordered = new TreeMap<>((a, b) -> Integer.compare(order(a), order(b)));
        counter.counts.forEach((id, n) -> {
            if (FEATURES.contains(id) || id.equals(FAILED)) {
                ordered.put(id, n);
            }
        });
        return ordered;
    }

    private static int order(String id) {
        return id.equals(FAILED) ? -1 : FEATURES.indexOf(id);
    }

    /** What the engine does not keep, from the lines of the document. */
    private static void lines(String source, Counter counter) {
        String verbatim = null;
        boolean header = true;
        // Literal blocks between delimiters; the other literal blocks are paragraphs.
        int literalDelimiters = 0;
        for (String line : source.split("\r?\n", -1)) {
            if (INCLUDE.matcher(line).matches()) {
                counter.count("includes");
            } else if (CONDITIONAL.matcher(line).matches() || line.startsWith("endif::")) {
                if (!line.startsWith("endif::")) {
                    counter.count("conditionals");
                }
                continue;
            }
            if (verbatim != null) {
                if (line.equals(verbatim)) {
                    verbatim = null;
                }
                continue;
            }
            if (DELIMITER.matcher(line).matches()) {
                verbatim = line.startsWith("```") ? "```" : line;
                if (line.startsWith("////")) {
                    counter.count("comments");
                } else if (line.startsWith("....")) {
                    literalDelimiters++;
                }
                continue;
            }
            if (line.isEmpty()) {
                header = false;
                continue;
            }
            if (LINE_COMMENT.matcher(line).matches()) {
                counter.count("comments");
                continue;
            }
            var entry = ENTRY.matcher(line);
            if (entry.matches()) {
                counter.count("attribute-entries");
                switch (entry.group(1)) {
                    case "doctype" -> {
                        counter.count("doctype");
                        if (line.contains("manpage")) {
                            counter.count("man-pages");
                        }
                    }
                    case "sectnums", "numbered" -> counter.count("section-numbers");
                    case "toc" -> counter.count("toc");
                    case "source-highlighter" -> counter.count("source-highlighting");
                    case "hardbreaks-option", "hardbreaks" -> counter.count("hard-line-breaks");
                    default -> {}
                }
                continue;
            }
            if (line.equals("+")) {
                continue;
            }
            counter.count("counters", COUNTER.matcher(line).results().count());
            counter.count("attribute-references", REFERENCE.matcher(line).results().count());
            counter.count("character-references", CHARACTER.matcher(line).results().count());
            counter.count("replacements", REPLACEMENT.matcher(line).results().count());
            counter.count("inline-passthrough", PASSTHROUGH.matcher(line).results().count());
            counter.count("stem", INLINE_STEM.matcher(line).results().count());
            counter.count("table-spans", DUPLICATED_CELL.matcher(line).results().count());
            if (line.startsWith("[") && line.contains("%hardbreaks")) {
                counter.count("hard-line-breaks");
            }
        }
        counter.counts.put("literal-blocks", literalDelimiters);
        int paragraphs = counter.counts.getOrDefault("literal", 0) - literalDelimiters;
        counter.counts.put("literal-paragraphs", paragraphs);
        counter.counts.values().removeIf(n -> n <= 0);
    }

    /** Converts to nothing, and counts what it is given. */
    private static final class Counter implements Converter {

        final Map<String, Integer> counts = new TreeMap<>();
        private int nested;

        void count(String id) {
            count(id, 1);
        }

        void count(String id, long n) {
            if (n > 0) {
                counts.merge(id, (int) n, Integer::sum);
            }
        }

        @Override
        public String document(Document node) {
            return embedded(node);
        }

        @Override
        public String embedded(Document node) {
            if (node.header() != null && node.header().hasTitle() || node.hasTitle() && node.attr("doctitle") != null
                    && !node.isNested()) {
                count("document-title");
            }
            if (node.authorLine() != null || node.revisionLine() != null) {
                count("author-revision");
            }
            node.content();
            return "";
        }

        @Override
        public String block(Block node) {
            String context = node.context();
            String style = node.style();
            common(node);
            switch (context) {
                case "section" -> {
                    count("section-headings");
                    if (SPECIAL_SECTIONS.contains(((Section) node).name())) {
                        count("special-sections");
                    }
                }
                case "floating_title" -> count("discrete-headings");
                case "preamble" -> {}
                case "paragraph" -> count("paragraphs");
                case "literal" -> count("literal");
                case "listing" -> {
                    count("listing-blocks");
                    diagram(node);
                }
                case "colist" -> count("callouts");
                case "admonition" -> count("admonitions");
                case "example" -> {
                    count("example-blocks");
                    if (node.option("collapsible")) {
                        count("collapsible");
                    }
                }
                case "sidebar" -> count("sidebars");
                case "quote" -> count("quotes");
                case "verse" -> count("verses");
                case "open" -> {
                    if (style == null || style.equals("open")) {
                        count("open-blocks");
                    }
                    diagram(node);
                }
                case "pass" -> {
                    count("passthrough-blocks");
                    diagram(node);
                }
                case "stem" -> count("stem");
                case "thematic_break" -> count("thematic-breaks");
                case "page_break" -> count("page-breaks");
                case "image" -> count("block-images");
                case "video", "audio" -> count("video-audio");
                case "toc" -> count("toc");
                case "ulist" -> count(node.option("checklist") ? "checklists" : "unordered-lists");
                case "olist" -> count("ordered-lists");
                case "dlist" -> count("horizontal".equals(style) || "qanda".equals(style)
                        ? "horizontal-qanda-lists" : "description-lists");
                case "table" -> table((Table) node);
                default -> {}
            }
            if (node instanceof ListBlock list) {
                for (ListBlock.Item item : list.items()) {
                    item(item);
                }
                for (ListBlock.Pair pair : list.pairs()) {
                    pair.terms().forEach(this::item);
                    if (pair.description() != null) {
                        item(pair.description());
                    }
                }
            } else if (!(node instanceof Table)) {
                node.content();
            }
            return "";
        }

        private void item(ListBlock.Item item) {
            item.text();
            if (item.blocks().stream().anyMatch(it -> !(it instanceof ListBlock))) {
                count("list-continuation");
            }
            item.content();
        }

        private void diagram(Block node) {
            String given = node.attr("1");
            if (DIAGRAMS.contains(style(node)) || given != null && DIAGRAMS.contains(given)) {
                count("diagrams");
            }
        }

        private static String style(Block node) {
            return node.style() == null ? "" : node.style();
        }

        /** What any block may have. */
        private void common(Block node) {
            boolean id = node.id() != null && !node.hasGeneratedId();
            boolean options = node.attributes().keySet().stream()
                    .anyMatch(it -> it.endsWith("-option") && !IMPLIED_OPTIONS.contains(it));
            if (id || node.role() != null || options) {
                count("ids-roles-options");
            }
            if (!(node instanceof Section) && !(node instanceof ListBlock.Item) && node.hasTitle()) {
                count("block-titles");
            }
            if (node.hasTitle()) {
                node.title();
            }
        }

        private void table(Table table) {
            count("table-blocks");
            if (nested > 0) {
                count("nested-tables");
            }
            if (!table.head().isEmpty() && table.option("header") || !table.foot().isEmpty()) {
                count("table-header-footer");
            }
            if (table.hasAttr("cols")) {
                count("table-columns");
            }
            String format = table.attr("format");
            if (format != null && !format.equals("psv")) {
                count("table-data-formats");
            }
            for (List<List<Table.Cell>> rows : List.of(table.head(), table.body(), table.foot())) {
                for (List<Table.Cell> row : rows) {
                    for (Table.Cell cell : row) {
                        if (cell.colspan() > 1 || cell.rowspan() > 1) {
                            count("table-spans");
                        }
                        if (cell.style() != null && !cell.style().equals("header")) {
                            count("table-cell-styles");
                        }
                        if (cell.inner() != null) {
                            nested++;
                            cell.inner().content();
                            nested--;
                        } else {
                            cell.text();
                        }
                    }
                }
            }
        }

        @Override
        public String inline(Inline node) {
            String type = node.type() == null ? "" : node.type();
            String role = node.role();
            switch (node.context()) {
                case "quoted" -> {
                    switch (type) {
                        case "strong", "emphasis", "monospaced" -> count("strong-emphasis-code");
                        case "superscript", "subscript" -> count("sub-superscript");
                        case "double", "single" -> count("smart-quotes");
                        case "asciimath", "latexmath" -> count("stem");
                        case "mark", "unquoted" -> {
                            if (role != null && (role.contains("underline") || role.contains("line-through"))) {
                                count("underline-strike");
                            } else if (role != null || node.id() != null) {
                                count("phrase-roles");
                            } else if (type.equals("mark")) {
                                count("highlight");
                            }
                        }
                        default -> {}
                    }
                    if (!type.equals("mark") && !type.equals("unquoted") && role != null) {
                        count("phrase-roles");
                    }
                }
                case "anchor" -> {
                    String target = node.target() == null ? "" : node.target();
                    switch (type) {
                        case "link" -> {
                            boolean email = target.startsWith("mailto:") && target.substring(7).equals(node.text());
                            count(role != null && role.contains("bare") || email ? "autolinks" : "links");
                        }
                        case "xref" -> count("cross-references");
                        case "ref" -> count("inline-anchors");
                        case "bibref" -> count("bibliography");
                        default -> {}
                    }
                }
                case "footnote" -> count("footnotes");
                case "image" -> count("icon".equals(type) ? "icons" : "inline-images");
                case "indexterm" -> count("index-terms");
                case "kbd", "button", "menu" -> count("ui-macros");
                case "callout" -> count("callouts");
                case "break" -> count("hard-line-breaks");
                default -> {}
            }
            return node.text() == null ? "" : node.text();
        }
    }
}
