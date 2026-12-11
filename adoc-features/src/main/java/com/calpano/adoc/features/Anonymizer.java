package com.calpano.adoc.features;

import com.calpano.adoc.model.AttrList;
import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.MacroForm;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.PassthroughForm;
import com.calpano.adoc.model.RefForm;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.model.XrefTarget;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.BlockMacros;
import com.calpano.adoc.parser.TagMarkers;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces what the author chose in an AsciiDoc file, and keeps what AsciiDoc prescribes.
 *
 * <p>It does not read AsciiDoc itself. The file is parsed into the lossless document model, whose nodes say where
 * every part of the source lies; the anonymizer walks the model, marks the spans that are content, and replaces the
 * characters in them. What no node calls content is syntax, and stays. Which values of the syntax are the author's
 * own -- a style, a role, an attribute name, a language -- is decided by the lists below.
 *
 * <p>Every letter of content becomes {@code m}, {@code a} or {@code x}, in that order and counted over the whole
 * file, in the case it had: {@code Let's go to Paris} becomes {@code Max'm ax ma Xmaxm}. Every digit becomes
 * {@code 0} or {@code 1}, alternating. Names (ids, attribute names, roles of one's own, tag names) are mapped by
 * name, so that a reference still finds what it refers to.
 *
 * <p>An instance keeps the counters and the names of one file: use one per file.
 */
public final class Anonymizer {

    private static final char[] LETTERS = {'m', 'a', 'x'};

    private static final BlockMacros REGISTERED = BlockMacros.ASCIIDOCTOR.with(BlockMacros.DIAGRAMS);

    /** Attribute names that AsciiDoc or Asciidoctor define. They keep their name. */
    static final Set<String> BUILTIN_ATTRIBUTES = set(
            "doctype", "toc", "toc-title", "toclevels", "toc-placement", "toc-class", "toc-position",
            "sectnums", "sectnumlevels", "numbered", "sectanchors", "sectlinks", "sectids", "idprefix",
            "idseparator", "source-highlighter", "highlightjs-theme", "highlightjsdir", "rouge-style",
            "rouge-theme", "pygments-style", "coderay-linenums-mode", "source-linenums-option", "source-language",
            "source-indent", "icons", "iconsdir", "icontype", "imagesdir", "imagesoutdir", "stem", "experimental",
            "hardbreaks", "hardbreaks-option", "nofooter", "noheader", "notitle", "showtitle", "linkattrs", "linkcss",
            "stylesheet", "stylesdir", "copycss", "data-uri", "allow-uri-read", "author", "firstname", "lastname",
            "middlename", "email", "authorinitials", "authors", "revnumber", "revdate", "revremark", "version-label",
            "description", "keywords", "lang", "encoding", "docinfo", "docinfodir", "docinfosubs", "outfilesuffix",
            "relfileprefix", "relfilesuffix", "xrefstyle", "figure-caption", "table-caption", "example-caption",
            "appendix-caption", "listing-caption", "chapter-signifier", "part-signifier", "chapter-label",
            "caution-caption", "important-caption", "note-caption", "tip-caption", "warning-caption",
            "last-update-label", "untitled-label", "preface-title", "appendix-refsig", "chapter-refsig",
            "section-refsig", "part-refsig", "manname-title", "tabsize", "compat-mode", "leveloffset",
            "attribute-missing", "attribute-undefined", "partnums", "front-cover-image", "back-cover-image",
            "title-page", "title-logo-image", "title-page-background-image", "page-background-image", "pdf-theme",
            "pdf-themesdir", "pdf-fontsdir", "pdf-page-size", "kroki-server-url", "kroki-fetch-diagram",
            "kroki-default-format", "plantuml-server-url", "plantuml-format", "diagram-format", "media", "optimize",
            "table-stripes", "table-frame", "table-grid", "hide-uri-scheme", "webfonts", "reproducible",
            "skip-front-matter", "prewrap", "favicon", "max-include-depth", "mathematical-format", "nbsp", "empty",
            "sp", "blank", "zwsp", "wj", "amp", "lt", "gt", "plus", "startsb", "endsb", "vbar", "caret", "asterisk",
            "tilde", "backslash", "backtick", "two-colons", "two-semicolons", "cpp", "cxx", "pp", "deg", "apos",
            "quot", "lsquo", "rsquo", "ldquo", "rdquo", "brvbar", "docdir", "docname", "docfile", "docfilesuffix",
            "doctitle", "docdate", "doctime", "docyear", "docdatetime", "localdate", "localtime", "localyear",
            "localdatetime", "asciidoctor", "asciidoctor-version", "backend", "basebackend", "filetype", "outfile",
            "outdir", "env", "env-github", "env-gitlab", "env-browser", "env-site", "site-gen-antora", "backend-html5",
            "backend-docbook5", "backend-pdf", "backend-manpage", "backend-html", "backend-docbook", "env-vscode", "env-idea", "basebackend-html", "basebackend-docbook",
            "embedded", "safe-mode-name", "safe-mode-secure", "safe-mode-safe", "safe-mode-server",
            "safe-mode-unsafe", "user-home", "manname", "manpurpose", "mantitle", "manvolnum", "mansource",
            "manmanual", "uri-repo", "nofooter", "footer-text", "eqnums", "sectnumoffset", "chapter-number",
            "listing-caption", "highlightjs-languages", "source-highlighter-theme", "linenums", "outlinelevels",
            "docbook-xmlns", "stem-format", "asciimath", "latexmath", "underline", "experimental");

    /** Attributes whose value is a choice among values AsciiDoc knows. Their value stays. */
    static final Set<String> KEEP_VALUE = set(
            "doctype", "toc", "toc-placement", "toc-position", "toclevels", "sectnums", "sectnumlevels", "numbered",
            "sectanchors", "sectlinks", "sectids", "idprefix", "idseparator", "source-highlighter",
            "highlightjs-theme", "rouge-style", "rouge-theme", "pygments-style", "coderay-linenums-mode",
            "source-linenums-option", "source-language", "source-indent", "icons", "icontype", "stem", "experimental",
            "hardbreaks", "hardbreaks-option", "nofooter", "noheader", "notitle", "showtitle", "linkattrs", "linkcss",
            "copycss", "data-uri", "allow-uri-read", "encoding", "docinfo", "outfilesuffix", "xrefstyle",
            "tabsize", "compat-mode", "leveloffset", "attribute-missing", "attribute-undefined", "partnums",
            "kroki-fetch-diagram", "kroki-default-format", "plantuml-format", "diagram-format", "media", "optimize",
            "table-stripes", "table-frame", "table-grid", "hide-uri-scheme", "webfonts", "reproducible",
            "skip-front-matter", "prewrap", "max-include-depth", "mathematical-format", "manvolnum", "eqnums",
            "sectnumoffset", "outlinelevels", "stem-format", "pdf-page-size", "linenums");

    /** Keys of attribute lists whose value AsciiDoc reads. Their value stays. */
    static final Set<String> KEEP_KEYS = set(
            "cols", "format", "separator", "options", "opts", "subs", "frame", "grid", "stripes", "align", "float",
            "halign", "valign", "window", "xrefstyle", "leveloffset", "lines", "indent", "linenums", "start",
            "source-language", "language", "style", "autowidth", "tabsize", "fit", "rowspan", "colspan", "encoding", "type", "level", "reversed",
            "list-style", "number", "poster", "autoplay", "loop", "muted", "controls", "nocontrols", "theme",
            "orientation", "secure", "noheader", "nofooter", "step", "interactive", "inline", "size", "flip",
            "rotate", "mode", "role-position", "position");

    /** Keys of attribute lists that AsciiDoc knows, whose value is content. Any other key is a name. */
    static final Set<String> KEYS = set(
            "role", "roles", "id", "reftext", "title", "caption", "alt", "attribution", "citetitle", "link",
            "xreflabel", "width", "height", "scaledwidth", "pdfwidth", "scale", "tag", "tags", "lang", "target",
            "text", "name", "subject", "body", "cite", "label", "summary", "description", "keywords", "author",
            "email", "revnumber", "revdate", "revremark", "firstname", "lastname", "middlename");

    /** Block styles, admonitions and list styles. */
    static final Set<String> STYLES = set(
            "source", "listing", "literal", "quote", "verse", "example", "sidebar", "open", "pass", "stem",
            "latexmath", "asciimath", "comment", "normal", "abstract", "partintro", "preface", "appendix",
            "glossary", "bibliography", "index", "colophon", "dedication", "acknowledgments", "discrete", "float",
            "horizontal", "qanda", "arabic", "decimal", "loweralpha", "upperalpha", "lowerroman", "upperroman",
            "lowergreek", "note", "tip", "important", "warning", "caution", "chapter", "part", "csv", "tsv", "dsv",
            "psv", "toc", "sect1", "sect2", "sect3", "sect4", "sect5", "synopsis", "glossary", "text", "subs",
            "unstyled", "no-bullet", "square", "circle", "disc", "none", "checklist", "lead", "exercises");

    /** Roles that AsciiDoc or its stylesheet give a meaning. */
    static final Set<String> ROLES = set(
            "underline", "line-through", "overline", "big", "small", "lead", "nowrap", "nobreak", "pre-wrap",
            "text-left", "text-right", "text-center", "text-justify", "left", "right", "center", "bare", "stretch",
            "red", "green", "blue", "yellow", "aqua", "black", "fuchsia", "gray", "lime", "maroon", "navy", "olive",
            "purple", "silver", "teal", "white", "red-background", "green-background", "blue-background",
            "yellow-background", "aqua-background", "black-background", "fuchsia-background", "gray-background",
            "lime-background", "maroon-background", "navy-background", "olive-background", "purple-background",
            "silver-background", "teal-background", "white-background", "unstyled", "no-bullet", "unnumbered",
            "fa-fw", "fa-lg", "fa-2x", "fa-3x", "fa-4x", "fa-5x", "fa-spin", "fa-pulse", "image", "thumb",
            "related", "title", "subtitle", "rel", "noopener", "nofollow", "external", "keyseq", "menuseq", "button",
            "kbd");

    /** Positional values that AsciiDoc reads, wherever they stand. */
    static final Set<String> WORDS = set(
            "linenums", "youtube", "vimeo", "header", "footer", "autowidth", "noheader", "nofooter", "start",
            "end", "left", "right", "center", "top", "bottom", "middle", "svg", "png", "txt", "pdf", "jpg", "jpeg",
            "gif", "_blank", "none", "all", "rows", "cols", "frame", "sides", "ends", "even", "odd", "hover", "full",
            "short", "basic", "inline", "interactive", "attributes", "quotes", "replacements", "macros",
            "post_replacements", "specialcharacters", "specialchars", "verbatim", "callouts", "a", "q", "m", "n",
            "c", "p", "r", "v", "q", "+quotes", "-quotes", "+attributes", "-attributes");

    /**
     * Languages of source blocks that highlighters know, and {@code ddot} and {@code ddot.it}, the languages of
     * our own that stay.
     * Any other is content.
     */
    static final Set<String> LANGUAGES = set(
            "ddot", "ddot.it", "java", "javascript", "js", "typescript", "ts", "tsx", "jsx", "json", "jsonc", "json5", "jsonl",
            "jsonlines", "yaml", "yml", "xml", "html", "xhtml", "css", "scss", "sass", "less", "bash", "sh", "shell",
            "console", "zsh", "fish", "powershell", "ps1", "bat", "cmd", "python", "py", "ruby", "rb", "go", "golang",
            "rust", "rs", "c", "cpp", "c++", "h", "csharp", "cs", "kotlin", "kt", "scala", "groovy", "php", "perl",
            "lua", "r", "sql", "plsql", "sparql", "turtle", "ttl", "graphql", "dockerfile", "docker", "makefile",
            "make", "toml", "ini", "properties", "diff", "patch", "text", "txt", "plaintext", "plain", "asciidoc",
            "adoc", "markdown", "md", "latex", "tex", "haskell", "erlang", "elixir", "clojure", "swift", "objc",
            "objective-c", "dart", "svelte", "vue", "nginx", "apache", "http", "regex", "regexp", "gherkin",
            "cypher", "ebnf", "bnf", "abnf", "prolog", "ocaml", "fsharp", "matlab", "julia", "nix", "terraform",
            "hcl", "protobuf", "proto", "csv", "tsv", "xpath", "xquery", "xslt", "jsp", "jpql", "ocl", "jsonata",
            "rego", "puppet", "reasonml", "scilab", "cmake", "gradle", "awk", "sed", "vim", "elm", "crystal", "d",
            "nim", "zig", "wasm", "asm", "nasm", "verilog", "vhdl", "tcl", "coffeescript", "handlebars", "mustache",
            "twig", "jinja", "liquid", "pug", "haml", "slim", "erb", "lisp", "scheme", "racket", "fortran", "cobol",
            "pascal", "ada", "octave", "conf", "nginxconf", "log", "none", "shell-session", "sh-session", "gql",
            "mermaid", "dot", "svg", "html+erb", "console+sh", "terminal", "pseudocode", "n3", "nquads", "ntriples",
            "trig", "jsonld", "json-ld", "rdf", "owl", "shacl", "xsd", "wsdl", "plantuml", "math", "latexmath",
            "asciimath", "stem", "mathematica", "wolfram", "sas", "stata", "spss", "smalltalk", "solidity", "vb",
            "vbnet", "applescript", "postscript", "glsl", "hlsl", "cuda", "opencl", "jq", "csp", "mojo", "gdscript");

    /** Options of blocks and tables. */
    static final Set<String> OPTIONS = set(
            "header", "footer", "noheader", "nofooter", "autowidth", "collapsible", "open", "step", "hardbreaks",
            "nowrap", "linenums", "unbreakable", "breakable", "interactive", "inline", "loop", "autoplay", "muted",
            "nocontrols", "nofollow", "noopener", "reversed", "rotate", "spread", "stretch", "title", "unnumbered",
            "notitle", "checklist", "landscape", "portrait", "fit", "inline", "novalidate", "compact");

    /** Inline macros, by name. */
    static final Set<String> MACROS = set(
            "link", "mailto", "xref", "image", "icon", "kbd", "btn", "menu", "footnote", "footnoteref", "pass",
            "stem", "latexmath", "asciimath", "indexterm", "indexterm2", "anchor", "http", "https", "ftp", "irc",
            "file", "video", "audio");

    /** Block macros, by name. */
    static final Set<String> BLOCK_MACROS = set("image", "video", "audio", "toc");

    static final Set<String> URL_SCHEMES = set("http", "https", "ftp", "irc", "file", "mailto");

    /** File extensions, which stay so that a file is still the kind it was. */
    static final Set<String> EXTENSIONS = set(
            "adoc", "asciidoc", "asc", "ad", "txt", "html", "htm", "xml", "png", "jpg", "jpeg", "gif", "svg", "webp",
            "pdf", "mp4", "webm", "ogg", "mp3", "wav", "csv", "tsv", "json", "yml", "yaml", "css", "js", "java",
            "kt", "py", "rb", "sh", "ts", "puml", "plantuml", "dot", "mmd", "d2", "md", "ico", "bmp", "tif", "tiff",
            "drawio", "excalidraw", "zip", "jar", "sql", "properties", "toml", "ini", "c", "h", "cpp", "go", "rs");

    private static final Set<String> ADMONITIONS = set("NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION");

    /** What a video macro's first attribute may name instead of a poster image. */
    private static final Set<String> VIDEO_SERVICES = set("youtube", "vimeo", "wistia");

    /** Block macros and preprocessor directives, by name. */
    private static final Set<String> DIRECTIVES = set("include", "ifdef", "ifndef", "ifeval", "endif");

    private static Set<String> set(String... values) {
        return Set.copyOf(List.of(values));
    }

    // --- the edits -----------------------------------------------------------------------------------------------

    /** How the characters of a span are replaced. */
    private enum Kind { TEXT, NAME, TAG, ID, ROLE, OPTION, PATH, URL }

    private record Edit(int start, int end, Kind kind) {}

    private final String source;
    private final List<Edit> edits = new ArrayList<>();
    private int letter;
    private int digit;
    private final Map<String, String> names = new HashMap<>();
    private final Set<String> taken = new HashSet<>();
    /** Text nodes whose span does not hold their value: left as they are, and counted. */
    private int misplaced;
    /** Edits that overlapped one made before: dropped, and counted. */
    private int overlapping;

    private Anonymizer(String source) {
        this.source = source;
    }

    /** Anonymizes one file. */
    public static String anonymize(String text) {
        return run(text).text();
    }

    /**
     * The anonymized file, and how many text nodes and edits had to be left out because the model placed them
     * where their text is not.
     */
    public record Result(String text, int misplaced, int overlapping) {}

    public static Result run(String text) {
        // Parsed as FeatureScan reads it: with the diagram block macros registered.
        Document document = REGISTERED.in(() -> Asciidoc.parse(text));
        String normalised = document.source().text();
        Anonymizer anonymizer = new Anonymizer(normalised);
        anonymizer.blocks(document.blocks(), 0);
        String out = anonymizer.apply();
        return new Result(document.source().lineEnding().apply(out), anonymizer.misplaced, anonymizer.overlapping);
    }

    private void mark(int start, int end, Kind kind) {
        if (start >= 0 && end > start && end <= source.length()) {
            edits.add(new Edit(start, end, kind));
        }
    }

    private void mark(SourceSpan span, int base, Kind kind) {
        if (span != null && span.included() == null) {
            mark(base + span.start(), base + span.end(), kind);
        }
    }

    private String apply() {
        edits.sort(Comparator.comparingInt(Edit::start));
        StringBuilder out = new StringBuilder(source.length());
        int at = 0;
        for (Edit edit : edits) {
            if (edit.start() < at) {
                overlapping++;
                continue;
            }
            out.append(source, at, edit.start());
            String text = source.substring(edit.start(), edit.end());
            out.append(switch (edit.kind()) {
                case TEXT -> noMarkers(edit.start(), plain(text));
                case NAME -> name(text);
                case TAG -> tag(text);
                case ID -> id(text);
                case ROLE -> ROLES.contains(text) ? text : name(text);
                case OPTION -> OPTIONS.contains(text) ? text : name(text);
                case PATH -> path(text);
                case URL -> url(text);
            });
            at = edit.end();
        }
        return ascii(out.append(source.substring(at)).toString());
    }

    /**
     * Content replaced at {@code start}, so that it does not start a line with a list marker it did not have.
     *
     * <p>Only one marker can be made of replaced letters: a Roman numeral, {@code x)}, since {@code x} is one and
     * {@code m} and {@code a} are not. A letter that was a marker already, {@code i)}, is syntax and not here; a
     * lettered one, {@code a.}, starts a list in the source too. So a run of {@code x} at the start of a line and
     * before {@code )} and a blank becomes a run of {@code m}.
     */
    private String noMarkers(int start, String replaced) {
        StringBuilder out = null;
        for (int k = 0; k < replaced.length(); k++) {
            boolean lineStart = k == 0 ? atLineStart(start) : replaced.charAt(k - 1) == '\n';
            if (!lineStart) {
                continue;
            }
            int run = k;
            while (run < replaced.length() && (replaced.charAt(run) == ' ' || replaced.charAt(run) == '\t')) {
                run++;
            }
            int end = run;
            while (end < replaced.length() && (replaced.charAt(end) == 'x' || replaced.charAt(end) == 'X')) {
                end++;
            }
            boolean marker = end > run && end + 1 < replaced.length() && replaced.charAt(end) == ')'
                    && (replaced.charAt(end + 1) == ' ' || replaced.charAt(end + 1) == '\t');
            if (marker) {
                out = out == null ? new StringBuilder(replaced) : out;
                for (int i = run; i < end; i++) {
                    out.setCharAt(i, replaced.charAt(i) == 'x' ? 'm' : 'M');
                }
            }
        }
        return out == null ? replaced : out.toString();
    }

    /** Whether only blanks stand between the start of its line and {@code offset}. */
    private boolean atLineStart(int offset) {
        int i = offset - 1;
        while (i >= 0 && (source.charAt(i) == ' ' || source.charAt(i) == '\t')) {
            i--;
        }
        return i < 0 || source.charAt(i) == '\n';
    }

    // --- blocks --------------------------------------------------------------------------------------------------

    /** {@code base} is added to every span: it is not 0 for a document parsed from a part of the file. */
    private void blocks(List<Block> blocks, int base) {
        for (Block block : blocks) {
            block(block, base);
        }
    }

    private void block(Block block, int base) {
        meta(block.meta(), base);
        switch (block) {
            case Block.Paragraph p -> {
                if (p.span() != null) {
                    comments(p.lines(), base + p.span().start());
                }
                String label = p.admonitionLabel();
                if (p.inlines().isEmpty()) {
                    if (p.span() != null) {
                        int skip = label == null ? 0 : label.length();
                        mark(base + p.span().start() + skip, base + p.span().end(), Kind.TEXT);
                    }
                } else if (label != null && p.inlines().get(0).span() != null) {
                    // The label is syntax; the first text node holds it, and the text after it.
                    SourceSpan first = p.inlines().get(0).span();
                    mark(base + first.start() + label.length(), base + first.end(), Kind.TEXT);
                    inlines(p.inlines().subList(1, p.inlines().size()), base);
                } else {
                    inlines(p.inlines(), base);
                }
            }
            case Block.Literal l -> mark(l.span(), base, Kind.TEXT);
            case Block.Heading h -> {
                if (h.title().isEmpty()) {
                    if (h.span() != null) {
                        mark(base + h.titleStart(), base + h.span().end(), Kind.TEXT);
                    }
                } else {
                    inlines(h.title(), base);
                }
            }
            case Block.Delimited d -> {
                if (d.table() != null) {
                    table(d.table(), base);
                } else if (d.kind().isVerbatim()) {
                    verbatim(d, base);
                } else {
                    blocks(d.blocks(), base);
                }
            }
            case Block.ListBlock list -> {
                for (ListItem item : list.items()) {
                    item(item, base);
                }
            }
            case Block.DList list -> {
                for (DListItem item : list.items()) {
                    item(item, base);
                }
            }
            case Block.AttributeEntry entry -> entry(entry, base);
            case Block.AuthorLine author -> mark(author.span(), base, Kind.TEXT);
            case Block.RevisionLine revision -> mark(revision.span(), base, Kind.TEXT);
            case Block.LineComment comment -> {
                if (comment.span() != null) {
                    int start = base + comment.span().start();
                    int end = base + comment.span().end();
                    int[] marker = tagMarker(source.substring(start, end), start);
                    if (marker == null) {
                        mark(start + 2, end, Kind.TEXT);
                    } else {
                        mark(start + 2, marker[0], Kind.TEXT);
                        mark(marker[1], end, Kind.TEXT);
                    }
                }
            }
            case Block.Break ignored -> {}
            case Block.Macro macro -> macro(macro, base);
        }
    }

    /**
     * The lines of a verbatim block are content, but for what AsciiDoc reads in them: the directives it runs,
     * the callouts it numbers, and the markers of tagged regions an include selects by.
     */
    private void verbatim(Block.Delimited block, int base) {
        SourceSpan content = block.contentSpan();
        if (content == null || content.included() != null) {
            return;
        }
        List<int[]> holes = new ArrayList<>();
        for (Block.Macro directive : block.directives()) {
            if (directive.span() != null && directive.span().included() == null) {
                macro(directive, base);
                holes.add(new int[] {base + directive.span().start(), base + directive.span().end()});
            }
        }
        for (SourceSpan callout : block.callouts()) {
            holes.add(new int[] {base + callout.start(), base + callout.end()});
        }
        int offset = base + content.start();
        for (String line : block.rawLines()) {
            int[] marker = tagMarker(line, offset);
            if (marker != null) {
                holes.add(marker);
            }
            offset += line.length() + 1;
        }
        holes.sort(Comparator.comparingInt(h -> h[0]));
        int at = base + content.start();
        for (int[] hole : holes) {
            mark(at, hole[0], Kind.TEXT);
            at = Math.max(at, hole[1]);
        }
        mark(at, base + content.end(), Kind.TEXT);
    }

    /**
     * The comment lines among the lines of a paragraph or a list item, which start at {@code start}: AsciiDoc
     * leaves them out of the text, so no inline node covers them, but they are the author's all the same.
     */
    private void comments(List<String> lines, int start) {
        int offset = start;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i > 0 && Block.LineComment.isComment(line)) {
                int[] marker = tagMarker(line, offset);
                if (marker == null) {
                    mark(offset + 2, offset + line.length(), Kind.TEXT);
                } else {
                    mark(offset + 2, marker[0], Kind.TEXT);
                    mark(marker[1], offset + line.length(), Kind.TEXT);
                }
            }
            offset += line.length() + 1;
        }
    }

    /**
     * The marker of a tagged region on a line that starts at {@code offset}, {@code tag::name[]}: its name is
     * marked as a name, and the whole marker returned as not content. {@code null} for a line without one.
     */
    private int[] tagMarker(String line, int offset) {
        TagMarkers.Marker marker = TagMarkers.find(line);
        if (marker == null) {
            return null;
        }
        mark(offset + marker.nameStart(), offset + marker.nameEnd(), Kind.TAG);
        return new int[] {offset + marker.nameStart() - "tag::".length(), offset + marker.nameEnd() + "[]".length()};
    }

    private void meta(BlockMeta meta, int base) {
        for (MetaLine line : meta.lines()) {
            if (line.span() == null || line.span().included() != null) {
                continue;
            }
            int start = base + line.span().start();
            switch (line) {
                case MetaLine.AttrLine a -> attributes(a.attrs(), start + a.raw().indexOf('[') + 1, Context.BLOCK);
                case MetaLine.TitleLine t -> {
                    if (t.inlines().isEmpty()) {
                        mark(base + t.titleStart(), base + t.span().end(), Kind.TEXT);
                    } else {
                        inlines(t.inlines(), base);
                    }
                }
                case MetaLine.BlankLine ignored -> {}
                case MetaLine.AnchorLine a -> {
                    int id = a.raw().indexOf(a.id());
                    mark(start + id, start + id + a.id().length(), Kind.ID);
                    if (a.reftext() != null) {
                        int reftext = a.raw().indexOf(a.reftext(), id + a.id().length());
                        mark(start + reftext, start + reftext + a.reftext().length(), Kind.TEXT);
                    }
                }
            }
        }
    }

    private void item(ListItem item, int base) {
        if (item.span() != null) {
            comments(item.lines(), base + item.span().start());
        }
        if (item.span() != null && item.marker().matches("[a-zA-Z]\\.")) {
            // The letter of a lettered list may be an initial; replaced, it is still a letter.
            int marker = base + item.span().start() + item.indent().length();
            mark(marker, marker + 1, Kind.TEXT);
        }
        String checkbox = item.checkbox();
        int skip = checkbox == null ? 0 : checkbox.length();
        if (item.principalInlines().isEmpty()) {
            if (item.span() != null && !item.lines().isEmpty()) {
                int start = base + item.principalStart();
                mark(start + skip, start + item.rawPrincipal().length(), Kind.TEXT);
            }
        } else if (checkbox != null && item.principalInlines().get(0) instanceof Inline.Text first
                && first.value().startsWith(checkbox) && first.span() != null) {
            // The checkbox is syntax; the first text node holds it, and the text after it.
            mark(base + first.span().start() + skip, base + first.span().end(), Kind.TEXT);
            inlines(item.principalInlines().subList(1, item.principalInlines().size()), base);
        } else {
            inlines(item.principalInlines(), base);
        }
        attachments(item.attachments(), base);
    }

    private void item(DListItem item, int base) {
        if (item.span() != null) {
            comments(item.lines(), base + item.span().start());
        }
        for (List<Inline> term : item.termInlines()) {
            inlines(term, base);
        }
        inlines(item.principalInlines(), base);
        attachments(item.attachments(), base);
    }

    private void attachments(List<Attachment> attachments, int base) {
        for (Attachment attachment : attachments) {
            block(attachment.block(), base);
        }
    }

    /** {@code :name: value}: the name is a name, the value content unless AsciiDoc reads it. */
    private void entry(Block.AttributeEntry entry, int base) {
        if (entry.span() == null) {
            return;
        }
        int start = base + entry.span().start();
        int name = entry.raw().indexOf(entry.name());
        mark(start + name, start + name + entry.name().length(), Kind.NAME);
        int colon = entry.raw().indexOf(':', name + entry.name().length());
        if (colon < 0 || KEEP_VALUE.contains(entry.name())) {
            return;
        }
        int valueStart = start + colon + 1;
        content(valueStart, base + entry.span().end());
    }

    /** Content that the model holds as a string: parsed as inline content, from where it lies. */
    private void content(int start, int end) {
        if (end <= start) {
            return;
        }
        inlines(Asciidoc.inlines(source.substring(start, end)), start);
    }

    private void macro(Block.Macro macro, int base) {
        if (macro.span() == null) {
            return;
        }
        int start = base + macro.span().start();
        String raw = macro.raw();
        String name = macro.name();
        int nameAt = raw.indexOf(name);
        boolean known = BLOCK_MACROS.contains(name) || DIRECTIVES.contains(name) || FeatureScan.DIAGRAMS.contains(name);
        if (!known) {
            mark(start + nameAt, start + nameAt + name.length(), Kind.TEXT);
        }
        int target = nameAt + name.length() + 2;
        int targetEnd = target + macro.target().length();
        switch (name) {
            case "ifdef", "ifndef", "endif" -> names(start + target, start + targetEnd);
            case "ifeval", "toc" -> {}
            default -> mark(start + target, start + targetEnd, macro.target().contains("://") ? Kind.URL : Kind.PATH);
        }
        int open = raw.indexOf('[', targetEnd);
        if (open < 0) {
            return;
        }
        if (name.equals("ifeval")) {
            content(start + open + 1, start + raw.lastIndexOf(']'));
        } else if (name.equals("ifdef") || name.equals("ifndef")) {
            // The line they guard is a line of AsciiDoc of its own, a block macro as well as text.
            int from = start + open + 1;
            int to = start + raw.lastIndexOf(']');
            if (to > from) {
                blocks(REGISTERED.in(() -> Asciidoc.parse(source.substring(from, to))).blocks(), from);
            }
        } else {
            attributes(macro.attrs(), start + open + 1, Context.MACRO);
        }
    }

    /** Attribute names joined by {@code ,} or {@code +}, as {@code ifdef} takes them. */
    private void names(int start, int end) {
        int from = start;
        for (int i = start; i <= end; i++) {
            if (i == end || source.charAt(i) == ',' || source.charAt(i) == '+') {
                mark(from, i, Kind.NAME);
                from = i + 1;
            }
        }
    }

    private void table(TableStructure table, int base) {
        for (TableStructure.TableRow row : table.rows()) {
            for (TableStructure.TableCell cell : row.cells()) {
                if (cell.span() == null) {
                    continue;
                }
                // The parser places what is in a cell in the file; where it could not, the whole cell
                // is content: its separators and markup have no letters to lose.
                boolean placed = cell.blocks().stream().allMatch(b -> b.span() != null)
                        && cell.inlines().stream().allMatch(i -> i.span() != null);
                if (!placed) {
                    misplaced++;
                    mark(cell.span(), base, Kind.TEXT);
                } else if (!cell.blocks().isEmpty()) {
                    blocks(cell.blocks(), base);
                } else {
                    inlines(cell.inlines(), base);
                }
            }
        }
    }

    // --- attribute lists -----------------------------------------------------------------------------------------

    /** Where an attribute list stands; a span's positional attributes are its roles. */
    private enum Context { BLOCK, MACRO, INLINE, SPAN }

    /** An attribute list whose raw text starts at {@code at}. */
    private void attributes(AttrList list, int at, Context context) {
        if (list == null) {
            return;
        }
        String style = list.style() == null ? "" : list.style().toLowerCase(Locale.ROOT);
        for (AttrList.Part part : list.parts()) {
            int start = at + part.start();
            int end = at + part.end();
            String value = list.raw().substring(part.start(), part.end());
            switch (part.kind()) {
                case POSITIONAL -> positional(context, style, part.index(), value, start, end);
                case ID -> mark(start, end, Kind.ID);
                case ROLE -> mark(start, end, Kind.ROLE);
                case OPTION -> mark(start, end, Kind.OPTION);
                case KEY -> {
                    if (!(KEEP_KEYS.contains(value) || KEYS.contains(value) || BUILTIN_ATTRIBUTES.contains(value)
                            || value.equals("opts") || value.equals("options"))) {
                        mark(start, end, Kind.NAME);
                    }
                }
                case VALUE -> value(part.key(), start, end);
            }
        }
    }

    private void positional(Context context, String style, int index, String value, int start, int end) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (context == Context.SPAN) {
            mark(start, end, Kind.ROLE);
        } else if (context == Context.BLOCK && index == 0) {
            boolean known = STYLES.contains(lower) || FeatureScan.DIAGRAMS.contains(lower)
                    || ADMONITIONS.contains(value) || ROLES.contains(lower);
            if (!known) {
                mark(start, end, Kind.NAME);
            }
        } else if (context == Context.BLOCK && index == 1 && (style.equals("source") || style.equals("listing"))) {
            if (!LANGUAGES.contains(lower)) {
                mark(start, end, Kind.NAME);
            }
        } else if (context == Context.BLOCK && index == 1 && FeatureScan.DIAGRAMS.contains(style)) {
            mark(start, end, Kind.NAME);
        } else if (context != Context.BLOCK && index == 0 && !VIDEO_SERVICES.contains(lower)) {
            // A macro's first attribute is the author's text: the alt text of an image, a link's text.
            content(start, end);
        } else if (!WORDS.contains(lower)) {
            content(start, end);
        }
    }

    private void value(String key, int start, int end) {
        if (KEEP_KEYS.contains(key)) {
            return;
        }
        switch (key) {
            case "id" -> mark(start, end, Kind.ID);
            case "role", "roles" -> split(start, end, " \t", Kind.ROLE);
            case "opts", "options" -> split(start, end, ", \t", Kind.OPTION);
            case "tag", "tags" -> split(start, end, ";,!* \t", Kind.TAG);
            default -> content(start, end);
        }
    }

    /** The words of a value that lists them, each marked as {@code kind}. */
    private void split(int start, int end, String separators, Kind kind) {
        int from = start;
        for (int i = start; i <= end; i++) {
            if (i == end || separators.indexOf(source.charAt(i)) >= 0) {
                mark(from, i, kind);
                from = i + 1;
            }
        }
    }

    // --- inlines -------------------------------------------------------------------------------------------------

    private void inlines(List<Inline> inlines, int base) {
        for (Inline inline : inlines) {
            inline(inline, base);
        }
    }

    private void inline(Inline inline, int base) {
        SourceSpan span = inline.span();
        if (span == null || span.included() != null) {
            return;
        }
        int start = base + span.start();
        int end = base + span.end();
        switch (inline) {
            case Inline.Text text -> {
                if (end <= source.length() && source.substring(start, end).equals(text.value())) {
                    // What AsciiDoc replaces, (C) or &copy;, is syntax; the text around it is content.
                    int at = start;
                    for (Inline.Replacement replacement : text.replacements()) {
                        mark(at, start + replacement.start(), Kind.TEXT);
                        at = start + replacement.end();
                    }
                    mark(at, end, Kind.TEXT);
                } else {
                    // Its value is not what its span holds, an escape dropped: the span is still content.
                    misplaced++;
                    mark(start, end, Kind.TEXT);
                }
            }
            case Inline.Span formatted -> {
                if (formatted.attrs() != null) {
                    attributes(formatted.attrs(), start + 1, Context.SPAN);
                }
                inlines(formatted.inlines(), base);
            }
            case Inline.Ref ref -> {
                // The model strips blanks from the target; it is found inside the reference's own span.
                int from = start + (ref.form() == RefForm.SHORTHAND ? 2 : "xref:".length());
                int target = source.indexOf(ref.target(), from);
                if (target < 0 || target + ref.target().length() > end) {
                    target = from;
                }
                reference(ref, target, target + ref.target().length());
                inlines(ref.inlines(), base);
            }
            case Inline.Macro macro -> macro(macro, start, end);
            case Inline.Passthrough pass -> {
                if (pass.form() == PassthroughForm.MACRO) {
                    mark(end - 1 - pass.value().length(), end - 1, Kind.TEXT);
                } else {
                    int width = switch (pass.form()) {
                        case SINGLE -> 1;
                        case DOUBLE -> 2;
                        default -> 3;
                    };
                    mark(start + width, end - width, Kind.TEXT);
                }
            }
            case Inline.AttributeRef ref -> {
                String function = ref.function();
                int name = start + 1 + (function == null ? 0 : function.length() + 1);
                mark(name, name + ref.attribute().length(), Kind.NAME);
                if (ref.argument() != null) {
                    int argument = name + ref.attribute().length() + 1;
                    mark(argument, argument + ref.argument().length(), Kind.TEXT);
                }
            }
            case Inline.Escaped ignored -> {}
            case Inline.LineBreak ignored -> {}
        }
    }

    /** The target of a cross reference: a path, an id, or both. */
    private void reference(Inline.Ref ref, int start, int end) {
        int hash = ref.target().indexOf('#');
        if (hash >= 0) {
            mark(start, start + hash, Kind.PATH);
            mark(start + hash + 1, end, Kind.ID);
        } else {
            mark(start, end, XrefTarget.of(ref).path() != null ? Kind.PATH : Kind.ID);
        }
    }

    private void macro(Inline.Macro macro, int start, int end) {
        if (macro.form() == MacroForm.AUTOLINK) {
            mark(start, end, Kind.URL);
            return;
        }
        if (macro.form() == MacroForm.URL) {
            int targetEnd = start + macro.target().length();
            mark(start, targetEnd, Kind.URL);
            attributes(macro.attrs(), targetEnd + 1, Context.INLINE);
            return;
        }
        String name = macro.name();
        if (!MACROS.contains(name)) {
            // Not a macro to AsciiDoc, only to the model's reading of name:target[...].
            mark(start, end, Kind.TEXT);
            return;
        }
        int target = start + name.length() + 1;
        int targetEnd = target + macro.target().length();
        switch (name) {
            case "link" -> mark(target, targetEnd, macro.target().contains(":") ? Kind.URL : Kind.PATH);
            case "image", "video", "audio" -> mark(target, targetEnd, Kind.PATH);
            case "footnote", "footnoteref", "anchor" -> mark(target, targetEnd, Kind.ID);
            case "stem", "latexmath", "asciimath" -> {}
            default -> mark(target, targetEnd, Kind.TEXT);
        }
        int open = targetEnd + 1;
        switch (name) {
            case "link", "image", "icon", "video", "audio", "anchor" ->
                    attributes(macro.attrs(), open, Context.INLINE);
            // What a footnote says is inline content, with links and formatting of its own.
            case "footnote", "footnoteref" -> content(open, end - 1);
            default -> mark(open, end - 1, Kind.TEXT);
        }
    }

    // --- replacing -----------------------------------------------------------------------------------------------

    /** Content: every letter and digit is replaced. */
    String plain(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> out.appendCodePoint(replace(cp)));
        return out.toString();
    }

    /** What every character outside ASCII becomes that is neither a letter nor a digit: emojis, symbols, box drawing. */
    static final String OTHER = "\u2B21";

    /** A list item marked with bullets, which Asciidoctor takes for {@code *}: the bullets are syntax and stay. */
    private static final Pattern BULLET_MARKER = Pattern.compile("^[ \t]*\u2022{1,5}(?=[ \t])", Pattern.MULTILINE);

    /**
     * Leaves nothing outside ASCII of the source, wherever it is: a letter becomes {@code m}, {@code a} or {@code x},
     * a digit {@code 0} or {@code 1}, and anything else {@link #OTHER}. Bullets that mark a list item stay, and so
     * does a byte order mark at the very start.
     */
    static String ascii(String text) {
        Set<Integer> kept = new HashSet<>();
        Matcher bullets = BULLET_MARKER.matcher(text);
        while (bullets.find()) {
            for (int k = bullets.start(); k < bullets.end(); k++) {
                kept.add(k);
            }
        }
        StringBuilder out = new StringBuilder(text.length());
        int letters = 0, digits = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (cp < 0x80 || kept.contains(i) || (cp == 0xFEFF && i == 0)) {
                out.appendCodePoint(cp);
            } else if (Character.isLetter(cp)) {
                char x = LETTERS[letters++ % 3];
                out.append(Character.isUpperCase(cp) || Character.isTitleCase(cp) ? Character.toUpperCase(x) : x);
            } else if (Character.isDigit(cp)) {
                out.append(digits++ % 2 == 0 ? '0' : '1');
            } else {
                out.append(OTHER);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private int replace(int cp) {
        if (Character.isLetter(cp)) {
            char x = LETTERS[letter++ % 3];
            return Character.isUpperCase(cp) || Character.isTitleCase(cp) ? Character.toUpperCase(x) : x;
        }
        int type = Character.getType(cp);
        if (Character.isDigit(cp) || type == Character.OTHER_NUMBER || type == Character.LETTER_NUMBER) {
            return digit++ % 2 == 0 ? '0' : '1';
        }
        return cp;
    }

    /** A URL: the scheme stays, the rest is a path. */
    private String url(String url) {
        int scheme = url.indexOf("://");
        if (scheme < 0 && url.startsWith("mailto:")) {
            return "mailto:" + path(url.substring(7));
        }
        if (scheme < 0) {
            return path(url);
        }
        // The host has no extension to keep: in example.rs, the rs says where, not what.
        String rest = url.substring(scheme + 3);
        int hostEnd = 0;
        while (hostEnd < rest.length() && "/?#".indexOf(rest.charAt(hostEnd)) < 0) {
            hostEnd++;
        }
        return url.substring(0, scheme + 3) + path(rest.substring(0, hostEnd), false) + path(rest.substring(hostEnd));
    }

    /** A path: attribute references are names, the extension of the last segment stays, the rest is content. */
    private String path(String path) {
        return path(path, true);
    }

    private String path(String path, boolean extension) {
        java.util.function.UnaryOperator<String> part = extension ? this::segments : this::plain;
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (Inline inline : Asciidoc.inlines(path)) {
            if (inline instanceof Inline.AttributeRef ref && inline.span() != null) {
                out.append(part.apply(path.substring(at, inline.span().start())));
                out.append('{').append(name(ref.name())).append('}');
                at = inline.span().end();
            }
        }
        return out.append(part.apply(path.substring(at))).toString();
    }

    private String segments(String path) {
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        if (dot > slash && dot < path.length() - 1) {
            String extension = path.substring(dot + 1);
            int cut = 0;
            while (cut < extension.length() && Character.isLetterOrDigit(extension.charAt(cut))) {
                cut++;
            }
            if (EXTENSIONS.contains(extension.substring(0, cut).toLowerCase(Locale.ROOT))) {
                return plain(path.substring(0, dot + 1)) + extension.substring(0, cut) + plain(extension.substring(cut));
            }
        }
        return plain(path);
    }

    /** An attribute name, a role or a tag: the same one always gets the same replacement. Built-in names stay. */
    String name(String name) {
        if (name.isEmpty() || BUILTIN_ATTRIBUTES.contains(name)) {
            return name;
        }
        return replacement(name, name);
    }

    /** A tag of an included region: like a name, but no tag stays, not even one spelled like a built-in attribute. */
    String tag(String tag) {
        return tag.isEmpty() ? tag : replacement("tag::" + tag, tag);
    }

    /** An id: like a name, but no id stays, not even one spelled like a built-in attribute. */
    String id(String id) {
        return id.isEmpty() ? id : replacement("#" + id, id);
    }

    private String replacement(String key, String name) {
        String known = names.get(key);
        if (known != null) {
            return known;
        }
        int letters = (int) name.codePoints().filter(Character::isLetter).count();
        String candidate;
        for (long k = 0; ; k++) {
            candidate = shape(name, k);
            if (taken.add(candidate) || letters == 0 || k >= Math.pow(3, Math.min(letters, 12)) - 1) {
                break;
            }
        }
        names.put(key, candidate);
        return candidate;
    }

    /** The {@code k}-th replacement of the shape of {@code name}; the 0th is m, a, x, m, … */
    private static String shape(String name, long k) {
        StringBuilder out = new StringBuilder();
        int position = 0;
        int digits = 0;
        long rest = k;
        for (int cp : name.codePoints().toArray()) {
            if (Character.isLetter(cp)) {
                char x = LETTERS[(int) ((position + rest % 3) % 3)];
                rest /= 3;
                position++;
                out.append(Character.isUpperCase(cp) || Character.isTitleCase(cp) ? Character.toUpperCase(x) : x);
            } else if (Character.isDigit(cp)) {
                out.append(digits++ % 2 == 0 ? '0' : '1');
            } else {
                out.appendCodePoint(cp);
            }
        }
        return out.toString();
    }
}
