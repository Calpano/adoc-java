package com.calpano.adoc.asciidoctor;

import com.calpano.portabletext.highlight.Highlighter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/** {@code document.rb}. */
public final class Document extends Block {

    static final int SAFE = 1;
    static final int SERVER = 10;
    static final int SECURE = 20;
    static final List<String> ASCIIDOC_EXTENSIONS = List.of(".adoc", ".asciidoc", ".asc", ".ad", ".txt");

    private static final Map<String, String> DEFAULT_ATTRIBUTES = map(
            "appendix-caption", "Appendix", "appendix-refsig", "Appendix", "caution-caption", "Caution",
            "chapter-refsig", "Chapter", "example-caption", "Example", "figure-caption", "Figure",
            "important-caption", "Important", "last-update-label", "Last updated", "note-caption", "Note",
            "part-refsig", "Part", "prewrap", "", "sectids", "", "section-refsig", "Section", "table-caption",
            "Table", "tip-caption", "Tip", "toc-placement", "auto", "toc-title", "Table of Contents",
            "untitled-label", "Untitled", "version-label", "Version", "warning-caption", "Warning");
    static final Map<String, String> INTRINSIC_ATTRIBUTES = map(
            "startsb", "[", "endsb", "]", "vbar", "|", "caret", "^", "asterisk", "*", "tilde", "~", "plus", "&#43;",
            "backslash", "\\", "backtick", "`", "blank", "", "empty", "", "sp", " ", "two-colons", "::",
            "two-semicolons", ";;", "nbsp", "&#160;", "deg", "&#176;", "zwsp", "&#8203;", "quot", "&#34;", "apos",
            "&#39;", "lsquo", "&#8216;", "rsquo", "&#8217;", "ldquo", "&#8220;", "rdquo", "&#8221;", "wj", "&#8288;",
            "brvbar", "&#166;", "pp", "&#43;&#43;", "cpp", "C&#43;&#43;", "cxx", "C&#43;&#43;", "amp", "&", "lt", "<",
            "gt", ">");

    private static Map<String, String> map(String... entries) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], entries[i + 1]);
        }
        return map;
    }

    record Footnote(Object index, String id, String text) {}

    /** Some parts may be {@code null}. */
    record Author(
            String name, String firstname, String middlename, String lastname, String initials, String email) {}

    /** An attribute entry in the body, kept with the block below it and replayed on conversion. */
    record AttributeEntry(String name, Object value) {}

    /** An attribute entry as it is written. @param value {@code null} when it unsets the attribute */
    public record Entry(String name, String value) {}

    private final List<Entry> headerEntries = new ArrayList<>();
    private String authorLine;
    private String revisionLine;

    static final class Catalog {
        final Map<String, Node> refs;
        final List<Footnote> footnotes;
        final Callouts callouts;
        final Map<String, Boolean> includes;

        /** @param shareFootnotes whether the footnotes are the parent's, rather than a cell's own */
        Catalog(Catalog parent, boolean shareFootnotes) {
            footnotes = shareFootnotes ? parent.footnotes : new ArrayList<>();
            refs = parent == null ? new LinkedHashMap<>() : parent.refs;
            callouts = parent == null ? new Callouts() : parent.callouts;
            includes = parent == null ? new HashMap<>() : parent.includes;
        }
    }

    final int safe;
    /** Whether to be Asciidoctor 2.0 rather than its main branch. */
    final boolean v20;
    /** Whether to have the changes {@code spec/asciidoctor-next.adoc} lists. */
    final boolean next;
    final Asciidoctor.Options options;
    final Document parentDocument;
    final Paths paths;
    final Log log;
    /** What is registered beyond AsciiDoc, or {@code null}. */
    final Extensions extensions;
    final Catalog catalog;
    final String baseDir;
    boolean compatMode;
    String backend;
    String doctype;
    String outfilesuffix;
    Converter converter;
    SyntaxHighlighter syntaxHighlighter;
    /** The highlighter that works here rather than in the browser, or {@code null}. */
    CodeFormat codeFormat;
    Section header;
    private final boolean standalone;
    private final Map<String, Object> overrides;
    final Set<String> modified = new HashSet<>();
    private final Map<String, Object> counters = new HashMap<>();
    private Attrs headerAttributes;
    private Map<String, String> reftexts;
    private boolean parsed;
    private final Integer maxAttributeValueSize;
    private final Reader reader;

    Document(String source, Asciidoctor.Options options) {
        this(Str.sourceLines(source, true), options, null, null);
    }

    /** The document in an AsciiDoc table cell, which is parsed at once. */
    Document(List<String> lines, Document parent, Reader.Cursor cursor) {
        this(lines, parent.options, parent, cursor);
    }

    private Document(List<String> lines, Asciidoctor.Options options, Document parent, Reader.Cursor cursor) {
        super(null, "document", "compound");
        this.document = this;
        this.options = options;
        this.v20 = options.version() == Asciidoctor.Version.V2_0;
        this.next = options.version() == Asciidoctor.Version.NEXT;
        this.parentDocument = parent;
        Attrs attrs = attributes;
        String parentDoctype = null;
        if (parent != null) {
            catalog = new Catalog(parent.catalog, next);
            overrides = new LinkedHashMap<>(parent.overrides);
            overrides.putAll(parent.attributes);
            overrides.remove("compat-mode");
            compatMode = parent.compatMode;
            if (compatMode) {
                attrs.put("compat-mode", "");
            }
            Object inherited = overrides.remove("doctype");
            parentDoctype = inherited == null ? "article" : inherited.toString();
            overrides.remove("notitle");
            overrides.remove("showtitle");
            overrides.remove("toc");
            Object placement = overrides.remove("toc-placement");
            attrs.put("toc-placement", placement == null ? "auto" : placement);
            overrides.remove("toc-position");
            safe = parent.safe;
            outfilesuffix = parent.outfilesuffix;
            paths = parent.paths;
            log = parent.log;
            extensions = parent.extensions;
            converter = parent.converter;
            syntaxHighlighter = parent.syntaxHighlighter;
            codeFormat = parent.codeFormat;
        } else {
            catalog = new Catalog(null, false);
            overrides = new LinkedHashMap<>();
            options.attributes().forEach(this::override);
            safe = options.safe();
            compatMode = v20 ? overrides.containsKey("compat-mode") : truthy(overrides.get("compat-mode"));
            log = new Log(options.log());
            extensions = options.extensions();
            paths = new Paths(v20, log);
        }
        standalone = parent == null && options.standalone();
        if (parent == null) {
            attrs.put("attribute-undefined", "drop-line");
            attrs.put("attribute-missing", "skip");
            attrs.putAll(DEFAULT_ATTRIBUTES);
        }
        if (standalone) {
            overrides.put("embedded", null);
            attrs.put("copycss", "");
            attrs.put("iconfont-remote", "");
            attrs.put("stylesheet", "");
            attrs.put("webfonts", "");
        } else {
            overrides.put("embedded", "");
            List<String> order = new ArrayList<>(overrides.keySet());
            if (overrides.containsKey("showtitle") && order.indexOf("showtitle") > order.indexOf("notitle")) {
                overrides.put("notitle", opposite(overrides.get("showtitle")));
            } else if (overrides.containsKey("notitle")) {
                overrides.put("showtitle", opposite(overrides.get("notitle")));
            } else {
                attrs.put("notitle", "");
            }
        }
        overrides.put("asciidoctor", "");
        overrides.put("asciidoctor-version", options.version().number());
        String safeName = safe >= SECURE ? "secure" : safe >= SERVER ? "server" : safe >= SAFE ? "safe" : "unsafe";
        overrides.put("safe-mode-name", safeName);
        overrides.put("safe-mode-" + safeName, "");
        overrides.put("safe-mode-level", safe);
        orSet("max-include-depth", 64);
        orSet("allow-uri-read", null);
        if (overrides.containsKey("numbered")) {
            overrides.put("sectnums", overrides.remove("numbered"));
        }
        if (overrides.containsKey("hardbreaks")) {
            overrides.put("hardbreaks-option", overrides.remove("hardbreaks"));
        }
        if (parent != null) {
            baseDir = parent.baseDir;
            overrides.put("docdir", baseDir);
        } else if (options.baseDir() != null) {
            baseDir = Platform.absolutePath(options.baseDir());
            overrides.put("docdir", baseDir);
        } else if (truthy(overrides.get("docdir"))) {
            baseDir = overrides.get("docdir").toString();
        } else {
            baseDir = Platform.workingDir();
            overrides.put("docdir", baseDir);
        }
        if (parent == null && options.backend() != null) {
            overrides.put("backend", options.backend());
        }
        if (parent == null && options.doctype() != null) {
            overrides.put("doctype", options.doctype());
        }
        if (safe >= SERVER) {
            orSet("copycss", null);
            orSet("source-highlighter", null);
            orSet("backend", "html5");
            if (parent == null && truthy(overrides.get("docfile"))) {
                String docfile = overrides.get("docfile").toString();
                String docdir = overrides.get("docdir").toString();
                overrides.put("docfile", docfile.length() > docdir.length() ? docfile.substring(docdir.length() + 1) : null);
            }
            overrides.put("docdir", "");
            orSet("user-home", ".");
            if (safe >= SECURE) {
                overrides.putIfAbsent("max-attribute-value-size", overrides.containsKey("max-attribute-value-size")
                        ? overrides.get("max-attribute-value-size") : 4096);
                if (!overrides.containsKey("linkcss")) {
                    overrides.put("linkcss", "");
                }
                orSet("icons", null);
            }
        } else {
            orSet("user-home", Platform.home());
        }
        orSet("max-attribute-value-size", null);
        Object size = overrides.get("max-attribute-value-size");
        maxAttributeValueSize = size == null ? null : Math.abs(Str.toInt(size));
        overrides.entrySet().removeIf(entry -> {
            Object val = entry.getValue();
            if (truthy(val)) {
                boolean soft = val instanceof String s && s.endsWith("@");
                attrs.put(entry.getKey(), soft ? Str.chop((String) val) : val);
                return soft;
            }
            attrs.remove(entry.getKey());
            return Boolean.FALSE.equals(val);
        });
        if (parent != null) {
            backend = attrs.str("backend");
            doctype = parentDoctype;
            attrs.put("doctype", doctype);
            if (!doctype.equals("article")) {
                updateDoctypeAttributes("article");
            }
            reader = new Reader(lines, cursor, log);
            Parser.parse(reader, this);
            restoreAttributes();
            parsed = true;
        } else {
            if ("manpage".equals(attrs.str("backend"))) {
                overrides.put("doctype", "manpage");
                attrs.put("doctype", "manpage");
            }
            doctype = attrs.orSet("doctype", "article").toString();
            updateBackendAttributes(attrs.str("backend", "html5"), true);
            attrs.orSet("stylesdir", ".");
            attrs.orSet("iconsdir", attrs.str("imagesdir", "./images") + "/icons");
            fillDatetime();
            reader = new PreprocessorReader(
                    this, lines, new Reader.Cursor(attrs.str("docfile"), baseDir, null, 1));
        }
    }

    private static boolean truthy(Object value) {
        return value != null && !Boolean.FALSE.equals(value);
    }

    private static Object opposite(Object value) {
        return value == null ? "" : Boolean.FALSE.equals(value) ? "@" : "@".equals(value) ? Boolean.FALSE : null;
    }

    private void orSet(String name, Object value) {
        if (!truthy(overrides.get(name))) {
            overrides.put(name, value);
        }
    }

    /** One attribute from outside: {@code name!} unsets, {@code name@} lets the document change it. */
    private void override(String name, Object given) {
        String key = name;
        Object val = given;
        if (key.endsWith("@")) {
            if (key.startsWith("!")) {
                key = key.substring(1, key.length() - 1);
                val = false;
            } else if (key.endsWith("!@")) {
                key = key.substring(0, key.length() - 2);
                val = false;
            } else {
                key = Str.chop(key);
                val = (val == null ? "" : val) + "@";
            }
        } else if (key.startsWith("!")) {
            key = key.substring(1);
            val = "@".equals(val) ? false : null;
        } else if (key.endsWith("!")) {
            key = Str.chop(key);
            val = "@".equals(val) ? false : null;
        }
        overrides.put(key.toLowerCase(java.util.Locale.ROOT), val);
    }

    public Document parse() {
        if (!parsed) {
            if (extensions != null) {
                extensions.preprocess(this, (PreprocessorReader) reader);
            }
            Parser.parse(reader, this);
            restoreAttributes();
            if (extensions != null) {
                extensions.processTree(this);
            }
            parsed = true;
        }
        return this;
    }

    /** The section that has the document's title, or {@code null}. */
    public Section header() {
        return header;
    }

    public String doctype() {
        return doctype;
    }

    public String backend() {
        return backend;
    }

    /** The level of the safe mode. */
    public int safe() {
        return safe;
    }

    public String baseDir() {
        return baseDir;
    }

    /** The document that has this one in a table cell, or {@code null}. */
    public Document parentDocument() {
        return parentDocument;
    }

    /** The node with an id, or {@code null}. */
    public Node reference(String refId) {
        return catalog.refs.get(refId);
    }

    /** An absolute path, from a path and where it starts; either may be {@code null}. */
    public String resolvePath(String path, String base) {
        return paths.systemPath(path == null ? base : path, path == null ? null : base, null, "path");
    }

    /** Where the block that is being read starts, as in {@code guide.adoc: line 12}. */
    public String location() {
        return reader.location();
    }

    /** Says something about the document, to whoever listens. */
    public void log(Asciidoctor.Severity severity, String location, String text) {
        log.add(severity, location, text);
    }

    public Object counter(String name, String seed) {
        if (parentDocument != null) {
            return parentDocument.counter(name, seed);
        }
        boolean locked = attributeLocked(name);
        Object current = locked ? counters.get(name) : null;
        if (current == null) {
            current = attributes.get(name);
        }
        Object next;
        if (current != null && !current.toString().isEmpty()) {
            next = Str.nextval(current);
        } else if (seed != null) {
            next = String.valueOf(Str.toInt(seed)).equals(seed) ? (Object) Str.toInt(seed) : seed;
        } else {
            next = 1;
        }
        counters.put(name, next);
        if (!locked) {
            attributes.put(name, next);
        }
        return next;
    }

    Object incrementAndStoreCounter(String name, Block block) {
        Object value = counter(name, null);
        saveTo(block.attributes, name, value);
        return value;
    }

    @SuppressWarnings("unchecked")
    static void saveTo(Attrs attrs, String name, Object value) {
        ((List<AttributeEntry>) attrs.computeIfAbsent(":attribute_entries", k -> new ArrayList<AttributeEntry>()))
                .add(new AttributeEntry(name, value));
    }

    /** Whether the id was still free. */
    boolean register(String refId, Node ref) {
        return catalog.refs.putIfAbsent(refId, ref) == null;
    }

    Footnote footnote(String noteId) {
        return catalog.footnotes.stream().filter(note -> noteId.equals(note.id())).findFirst().orElse(null);
    }

    String resolveId(String text) {
        if (reftexts != null) {
            return reftexts.get(text);
        }
        Map<String, String> found = new HashMap<>();
        if (parsed) {
            reftexts = found;
            new ArrayList<>(catalog.refs.entrySet())
                    .forEach(entry -> found.putIfAbsent(entry.getValue().xreftext(null), entry.getKey()));
            return found.get(text);
        }
        // While this looks, a title may ask the same question; it then sees what is known so far.
        reftexts = found;
        try {
            for (Map.Entry<String, Node> entry : new ArrayList<>(catalog.refs.entrySet())) {
                String reftext = entry.getValue().xreftext(null);
                if (text.equals(reftext)) {
                    return entry.getKey();
                }
                found.putIfAbsent(reftext, entry.getKey());
            }
            return null;
        } finally {
            reftexts = null;
        }
    }

    @Override
    public boolean hasSections() {
        return nextSectionIndex > 0;
    }

    boolean isMultipart() {
        if (!doctype.equals("book")) {
            return false;
        }
        for (Section section : sections()) {
            if (section.level == 0) {
                return true;
            }
            if (!section.special) {
                return false;
            }
        }
        return false;
    }

    public boolean isNested() {
        return parentDocument != null;
    }

    @Override
    public boolean hasTitle() {
        return title != null;
    }

    @Override
    public String title() {
        return doctitle(false, false);
    }

    void setDocTitle(String value) {
        if (header == null) {
            header = new Section(this, 0);
            header.sectname = "header";
        }
        header.setTitle(value);
    }

    public String doctitle(boolean sanitize, boolean useFallback) {
        String val = attributes.str("title");
        if (val == null) {
            Section first = header != null ? header : sections().stream().findFirst().orElse(null);
            if (first != null) {
                val = first.title();
            } else if (useFallback) {
                val = attributes.str("untitled-label");
            }
            if (val == null) {
                return null;
            }
        }
        return sanitize && val.contains("<")
                ? Str.strip(Str.squeeze(Rx.XML_SANITIZE.matcher(val).replaceAll(""), ' '))
                : val;
    }

    @Override
    String xreftext(String xrefstyle) {
        String value = reftext();
        return Str.empty(value) ? title() : value;
    }

    List<Author> authors() {
        List<Author> authors = new ArrayList<>();
        if (attributes.has("author")) {
            authors.add(author(""));
            for (int i = 2; i <= Str.toInt(attributes.get("authorcount")); i++) {
                authors.add(author("_" + i));
            }
        }
        return authors;
    }

    private Author author(String suffix) {
        return new Author(
                attributes.str("author" + suffix, ""),
                attributes.str("firstname" + suffix),
                attributes.str("middlename" + suffix),
                attributes.str("lastname" + suffix),
                attributes.str("authorinitials" + suffix),
                attributes.str("email" + suffix));
    }

    boolean notitle() {
        return attributes.has("notitle");
    }

    Attrs finalizeHeader(Attrs unrooted, boolean valid) {
        unrooted.remove(":attribute_entries");
        saveAttributes();
        if (!valid) {
            unrooted.put("invalid-header", true);
        }
        return unrooted;
    }

    @SuppressWarnings("unchecked")
    void playbackAttributes(Attrs block) {
        Object entries = block.get(":attribute_entries");
        if (entries == null) {
            return;
        }
        for (AttributeEntry entry : (List<AttributeEntry>) entries) {
            if (entry.value() == null) {
                attributes.remove(entry.name());
            } else {
                attributes.put(entry.name(), entry.value());
            }
            if (v20 && entry.name().equals("compat-mode")) {
                compatMode = entry.value() != null;
            }
        }
    }

    /** The attribute entries of the header, in order. */
    public List<Entry> headerEntries() {
        return headerEntries;
    }

    /** The line in the header that says who the authors are, or {@code null}. */
    public String authorLine() {
        return authorLine;
    }

    /** The line in the header with the revision, or {@code null}. */
    public String revisionLine() {
        return revisionLine;
    }

    void setAuthorLine(String line) {
        authorLine = line;
    }

    void setRevisionLine(String line) {
        revisionLine = line;
    }

    /** Keeps an entry as it is written: with the header, or with the block that follows. */
    @SuppressWarnings("unchecked")
    void keepEntry(String name, String value, Attrs attrs) {
        boolean unset = name.startsWith("!") || name.endsWith("!");
        Entry entry = new Entry(name.replace("!", ""), unset ? null : value);
        if (headerAttributes == null || attrs == null) {
            headerEntries.add(entry);
        } else {
            ((List<Entry>) attrs.computeIfAbsent(":entries", k -> new ArrayList<Entry>())).add(entry);
        }
    }

    void restoreAttributes() {
        if (parentDocument == null) {
            catalog.callouts.rewind();
        }
        attributes.clear();
        attributes.putAll(headerAttributes);
    }

    /** The value as it was set, or {@code null} when the attribute is locked. */
    public String setAttribute(String name, String given) {
        if (attributeLocked(name)) {
            return null;
        }
        String value = given.isEmpty() ? given : attributeValueSubs(given);
        if (headerAttributes != null) {
            attributes.put(name, value);
            return value;
        }
        switch (name) {
            case "backend" -> updateBackendAttributes(value, modified.remove("htmlsyntax") && value.equals(backend));
            case "compat-mode" -> {
                compatMode = compatMode || !v20;
                attributes.put(name, value);
            }
            case "doctype" -> updateDoctypeAttributes(value);
            default -> attributes.put(name, value);
        }
        modified.add(name);
        return value;
    }

    public boolean deleteAttribute(String name) {
        if (attributeLocked(name)) {
            return false;
        }
        attributes.remove(name);
        if (headerAttributes == null || v20) {
            modified.add(name);
            if (!v20 && name.equals("compat-mode")) {
                compatMode = false;
            }
        }
        return true;
    }

    boolean attributeLocked(String name) {
        return overrides.containsKey(name);
    }

    @Override
    public String convert() {
        parse();
        String output = output();
        return extensions == null || isNested() ? output : extensions.postprocess(this, output);
    }

    private String output() {
        if (doctype.equals("inline")) {
            Block block = blocks.isEmpty() ? header : blocks.getFirst();
            if (block == null) {
                return "";
            }
            if (block.contentModel.equals("compound") || block.contentModel.equals("empty")) {
                log.warn("no inline candidate; use the inline doctype to convert a single paragragh, verbatim, "
                        + "or raw block");
                return "";
            }
            return block.content();
        }
        return standalone ? converter.document(this) : converter.embedded(this);
    }

    @Override
    public String content() {
        attributes.remove("title");
        return super.content();
    }

    String docinfo(String location) {
        List<String> content = docinfoFiles(location);
        if (extensions != null) {
            content.addAll(extensions.docinfo(this, location));
        }
        return String.join("\n", content);
    }

    private List<String> docinfoFiles(String location) {
        List<String> content = new ArrayList<>();
        if (safe >= SECURE) {
            return content;
        }
        String value = attributes.str("docinfo");
        List<String> which = null;
        if (Str.empty(value)) {
            if (attributes.has("docinfo2")) {
                which = List.of("private", "shared");
            } else if (attributes.has("docinfo1")) {
                which = List.of("shared");
            } else if (value != null) {
                which = List.of("private");
            }
        } else {
            which = Arrays.stream(value.split(",")).map(Str::strip).toList();
        }
        if (which == null) {
            return content;
        }
        String file = "docinfo" + (location.equals("head") ? "" : "-" + location) + outfilesuffix;
        String dir = attributes.str("docinfodir");
        List<String> docinfoSubs = attributes.has("docinfosubs")
                ? resolveSubs(attributes.str("docinfosubs"), false, null, "docinfo")
                : List.of("attributes");
        if (which.contains("shared") || which.contains("shared-" + location)) {
            String text = readAsset(normalizeSystemPath(file, dir, "path"), true, null);
            if (text != null) {
                content.add(applySubs(text, docinfoSubs));
            }
        }
        String docname = attributes.str("docname");
        if (!Str.empty(docname) && (which.contains("private") || which.contains("private-" + location))) {
            String text = readAsset(normalizeSystemPath(docname + "-" + file, dir, "path"), true, null);
            if (text != null) {
                content.add(applySubs(text, docinfoSubs));
            }
        }
        return content;
    }

    private String attributeValueSubs(String given) {
        Matcher m = Rx.match(Rx.ATTRIBUTE_ENTRY_PASS, given);
        String value;
        if (m != null) {
            value = m.group(1) == null ? m.group(2) : applySubs(m.group(2), resolvePassSubs(m.group(1), "passthrough macro"));
        } else {
            value = applySubs(given, HEADER_SUBS);
        }
        return maxAttributeValueSize == null ? value : limit(value, maxAttributeValueSize);
    }

    private static String limit(String text, int max) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= max) {
            return text;
        }
        int end = max;
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(bytes, 0, end, StandardCharsets.UTF_8);
    }

    private void saveAttributes() {
        Attrs attrs = attributes;
        if (!attrs.has("doctitle")) {
            String doctitle = doctitle(false, false);
            if (doctitle != null) {
                attrs.put("doctitle", doctitle);
            }
        }
        if (id == null) {
            id = attrs.str("css-signature");
        }
        String toc = attrs.remove("toc2") != null ? "left" : attrs.str("toc");
        if (toc != null) {
            String placement = attrs.has("toc-placement") ? attrs.str("toc-placement") : "macro";
            String position = placement != null && !placement.equals("auto") ? placement : attrs.str("toc-position");
            if (!toc.isEmpty() || !Str.empty(position)) {
                String where = Str.empty(position) ? toc.isEmpty() ? "left" : toc : position;
                attrs.put("toc", "");
                attrs.put("toc-placement", "auto");
                boolean side = true;
                switch (where) {
                    case "left", "<", "&lt;" -> attrs.put("toc-position", "left");
                    case "right", ">", "&gt;" -> attrs.put("toc-position", "right");
                    case "top", "^" -> attrs.put("toc-position", "top");
                    case "bottom", "v" -> attrs.put("toc-position", "bottom");
                    case "preamble", "macro" -> {
                        attrs.put("toc-position", "content");
                        attrs.put("toc-placement", where);
                        side = false;
                    }
                    default -> {
                        attrs.remove("toc-position");
                        side = false;
                    }
                }
                if (side) {
                    attrs.orSet("toc-class", "toc2");
                }
            }
        }
        String icons = attrs.str("icons");
        if (icons != null && !attrs.has("icontype") && !icons.isEmpty() && !icons.equals("font")) {
            attrs.put("icons", "");
            if (!icons.equals("image")) {
                attrs.put("icontype", icons);
            }
        }
        if (v20) {
            compatMode = attrs.has("compat-mode");
        }
        if (compatMode && attrs.has("language")) {
            attrs.put("source-language", attrs.get("language"));
        }
        if (parentDocument == null) {
            String basebackend = attrs.str("basebackend");
            String highlighter = "html".equals(basebackend) ? attrs.str("source-highlighter") : null;
            if ("docbook".equals(basebackend)) {
                for (String name : List.of("toc", "sectnums")) {
                    if (!attributeLocked(name) && !modified.contains(name)) {
                        attrs.put(name, "");
                    }
                }
            }
            if (highlighter != null && attrs.get(highlighter + "-unavailable") == null) {
                Highlighter own = extensions == null ? null : extensions.highlighter(highlighter);
                codeFormat = own == null ? null : new CodeFormat(own, highlighter);
                syntaxHighlighter = own == null ? SyntaxHighlighter.of(highlighter) : null;
            }
            outfilesuffix = attrs.str("outfilesuffix");
            if (truthy(overrides.get("sectnums"))) {
                overrides.remove("sectnums");
            }
        }
        headerAttributes = new Attrs(attrs);
    }

    private void fillDatetime() {
        Attrs attrs = attributes;
        Instant fixed = options.now();
        String epoch = Platform.env("SOURCE_DATE_EPOCH");
        if (fixed == null && !Str.empty(epoch)) {
            fixed = Instant.ofEpochSecond(Long.parseLong(epoch));
        }
        Platform.Time now = Platform.time(fixed, fixed != null);
        fillDatetime(attrs, "local", now);
        fillDatetime(attrs, "doc", fixed != null || options.modified() == null
                ? now
                : Platform.time(options.modified(), false));
    }

    private static void fillDatetime(Attrs attrs, String kind, Platform.Time time) {
        String date = attrs.str(kind + "date");
        if (date != null) {
            attrs.orSet(kind + "year", date.indexOf('-') == 4 ? date.substring(0, 4) : null);
        } else {
            date = time.date();
            attrs.put(kind + "date", date);
            attrs.orSet(kind + "year", time.year());
        }
        attrs.orSet(kind + "time", time.time());
        attrs.orSet(kind + "datetime", date + " " + attrs.str(kind + "time"));
    }

    private void updateBackendAttributes(String given, boolean init) {
        if (!init && given.equals(backend)) {
            return;
        }
        Attrs attrs = attributes;
        String name = given.contains(":") ? given.substring(given.indexOf(':') + 1) : given;
        if (name.startsWith("xhtml")) {
            attrs.put("htmlsyntax", "xml");
            name = name.substring(1);
        } else if (name.startsWith("html")) {
            attrs.orSet("htmlsyntax", "html");
        }
        name = name.equals("html") ? "html5" : name.equals("docbook") ? "docbook5" : name;
        if (backend != null) {
            attrs.remove("backend-" + backend);
            attrs.remove("backend-" + backend + "-doctype-" + doctype);
        }
        attrs.put("backend-" + name + "-doctype-" + doctype, "");
        attrs.put("doctype-" + doctype, "");
        attrs.put("backend-" + name, "");
        backend = name;
        attrs.put("backend", name);
        String oldBase = attrs.str("basebackend");
        String base;
        String filetype;
        switch (name) {
            case "html5" -> {
                base = "html";
                filetype = "html";
                boolean xml = "xml".equals(attrs.str("htmlsyntax"));
                converter = new Html5Converter(xml, v20, next);
                attrs.put("htmlsyntax", xml ? "xml" : "html");
            }
            case "docbook5" -> {
                base = "docbook";
                filetype = "xml";
                converter = new Docbook5Converter(v20);
            }
            case "manpage" -> {
                base = "manpage";
                filetype = "man";
                converter = new ManPageConverter(v20);
            }
            default -> throw new UnsupportedOperationException(
                    "missing converter for backend '" + name + "'. Processing aborted.");
        }
        if (options.converter() != null) {
            converter = options.converter();
        }
        if (init) {
            attrs.orSet("outfilesuffix", "." + filetype);
        } else if (!attributeLocked("outfilesuffix")) {
            attrs.put("outfilesuffix", "." + filetype);
        }
        if (attrs.str("filetype") != null) {
            attrs.remove("filetype-" + attrs.str("filetype"));
        }
        attrs.put("filetype", filetype);
        attrs.put("filetype-" + filetype, "");
        if (base.equals("docbook")) {
            attrs.put("pagewidth", 425);
        } else {
            attrs.remove("pagewidth");
        }
        if (!base.equals(oldBase)) {
            if (oldBase != null) {
                attrs.remove("basebackend-" + oldBase);
                attrs.remove("basebackend-" + oldBase + "-doctype-" + doctype);
            }
            attrs.put("basebackend-" + base + "-doctype-" + doctype, "");
            attrs.put("basebackend-" + base, "");
            attrs.put("basebackend", base);
        }
    }

    private void updateDoctypeAttributes(String name) {
        if (name.equals(doctype)) {
            return;
        }
        Attrs attrs = attributes;
        String basebackend = attrs.str("basebackend");
        attrs.remove("doctype-" + doctype);
        if (backend != null) {
            attrs.remove("backend-" + backend + "-doctype-" + doctype);
            attrs.put("backend-" + backend + "-doctype-" + name, "");
        }
        if (basebackend != null) {
            attrs.remove("basebackend-" + basebackend + "-doctype-" + doctype);
            attrs.put("basebackend-" + basebackend + "-doctype-" + name, "");
        }
        attrs.put("doctype-" + name, "");
        doctype = name;
        attrs.put("doctype", name);
    }

    static String stemType(String name) {
        return "latexmath".equals(name) || "latex".equals(name) || "tex".equals(name) ? "latexmath" : "asciimath";
    }
}
