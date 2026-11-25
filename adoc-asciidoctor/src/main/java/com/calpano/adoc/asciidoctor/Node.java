package com.calpano.adoc.asciidoctor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;

/** {@code abstract_node.rb} and {@code substitutors.rb}: what every node has, and its substitutions. */
public abstract class Node {

    static final List<String> BASIC_SUBS = List.of("specialcharacters");
    static final List<String> HEADER_SUBS = List.of("specialcharacters", "attributes");
    static final List<String> NORMAL_SUBS =
            List.of("specialcharacters", "quotes", "attributes", "replacements", "macros", "post_replacements");
    private static final List<String> REFTEXT_SUBS = List.of("specialcharacters", "quotes", "replacements");
    static final List<String> VERBATIM_SUBS = List.of("specialcharacters", "callouts");
    private static final Map<String, List<String>> SUB_GROUPS =
            Map.of("none", List.of(), "normal", NORMAL_SUBS, "verbatim", VERBATIM_SUBS, "specialchars", BASIC_SUBS);
    private static final Map<String, String> SUB_HINTS =
            Map.of(
                    "a", "attributes", "m", "macros", "n", "normal", "p", "post_replacements", "q", "quotes",
                    "r", "replacements", "c", "specialcharacters", "v", "verbatim");

    private static final String CAN = "\u0018";
    private static final String DEL = "\u007f";
    private static final String PASS_START = "\u0096";
    private static final String PASS_END = "\u0097";
    static final java.util.regex.Pattern PASS_SLOT = Rx.rx(PASS_START + "(\\d+)" + PASS_END);

    /** Text taken out of the way of the substitutions; {@code subs} of {@code null} means none. */
    private record Pass(String text, List<String> subs, String type, Attrs attributes) {}

    Node parent;
    Document document;
    String context;
    String id;
    final Attrs attributes;
    /** Made when there is one, which is rare. */
    private List<Pass> passthroughs = List.of();
    private boolean passthroughsLocked;

    Node(Node parent, String context, Attrs attributes) {
        this.parent = parent;
        this.context = context;
        if (parent != null) {
            this.document = parent.document;
        }
        this.attributes = attributes == null ? new Attrs() : new Attrs(attributes);
    }

    public String context() {
        return context;
    }

    public String id() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    public Node parent() {
        return parent;
    }

    public Document document() {
        return document;
    }

    /** The attributes themselves, which may be changed. */
    public Attrs attributes() {
        return attributes;
    }

    // ------------------------------------------------------------------ attributes

    public String attr(String name) {
        return attributes.str(name);
    }

    public String attr(String name, String fallback) {
        return attributes.str(name, fallback);
    }

    /** The attribute here, or the document attribute {@code fallbackName}, or {@code fallback}. */
    public String attr(String name, String fallback, String fallbackName) {
        String value = attributes.str(name);
        if (value == null && parent != null) {
            value = document.attributes.str(fallbackName);
        }
        return value == null ? fallback : value;
    }

    public boolean hasAttr(String name) {
        return attributes.has(name);
    }

    public boolean isAttr(String name, String expected) {
        return expected.equals(attributes.str(name));
    }

    public boolean option(String name) {
        return attributes.get(name + "-option") != null;
    }

    public String role() {
        return attributes.str("role");
    }

    String reftext() {
        String value = attributes.str("reftext");
        return value == null ? null : applyReftextSubs(value);
    }

    String applyReftextSubs(String value) {
        return applySubs(value, REFTEXT_SUBS);
    }

    abstract String xreftext(String style);

    /** What a cross reference to this says, or {@code null}. */
    public String referenceText() {
        return xreftext(null);
    }

    // ------------------------------------------------------------------ paths

    String iconUri(String name) {
        String icon = attr("icon");
        if (icon == null) {
            icon = name + "." + document.attr("icontype", "png");
        } else if (!Str.hasExtname(icon, document.v20)) {
            icon = icon + "." + document.attr("icontype", "png");
        }
        return imageUri(icon, "iconsdir");
    }

    String imageFormat(String uri) {
        String format = attr("format");
        if (!Str.empty(format)) {
            return format.equals("jpg") ? "jpeg" : format;
        }
        if (uri.startsWith("data:") && Rx.matches(Rx.IMAGE_DATA_URI, uri)) {
            format = uri.substring(11, uri.indexOf(';'));
            return format.equals("svg+xml") ? "svg" : format;
        }
        String ext = Str.extname(uri, null, document.v20);
        if (ext == null) {
            return null;
        }
        return ext.equals(".svg") || ext.startsWith(".svg") && (ext.charAt(4) == '?' || ext.charAt(4) == '#')
                ? "svg"
                : ext.substring(1);
    }

    /** The directory of images and icons, which in Asciidoctor 2.0 only the document can say. */
    private String assetDir(String dirKey) {
        return document.v20 ? document.attr(dirKey) : attr(dirKey, null, dirKey);
    }

    public String imageUri(String target, String dirKey) {
        if (document.safe < Document.SECURE && document.hasAttr("data-uri")) {
            String image = target;
            if (Str.uriish(image)) {
                return remoteImage(image.replace(" ", "%20"));
            }
            String base = assetDir(dirKey);
            if (base != null && Str.uriish(base)) {
                return remoteImage(normalizeWebPath(image, base, false));
            }
            return dataUri(image, dirKey);
        }
        return normalizeWebPath(target, assetDir(dirKey), true);
    }

    private String remoteImage(String uri) {
        if (!document.hasAttr("allow-uri-read")
                || !document.v20 && uri.startsWith("data:") && Rx.matches(Rx.IMAGE_DATA_URI, uri)) {
            return uri;
        }
        try {
            Platform.Content image = Platform.readUri(uri);
            String format = document.v20 ? null : imageFormat(uri);
            String type = format == null ? image.type() : format.equals("svg") ? "image/svg+xml" : "image/" + format;
            return "data:" + type + ";base64," + Platform.base64(image.bytes());
        } catch (IOException unreadable) {
            document.log.warn("could not retrieve image data from URI: " + uri);
            return uri;
        }
    }

    String mediaUri(String target) {
        return normalizeWebPath(target, assetDir("imagesdir"), true);
    }

    private String dataUri(String target, String dirKey) {
        String path = normalizeSystemPath(target, assetDir(dirKey), "image");
        String ext = Str.extname(target, null, document.v20);
        String format = !document.v20
                ? imageFormat(path)
                : ext == null ? null : ext.equals(".svg") ? "svg" : ext.substring(1);
        String type = format == null
                ? "application/octet-stream"
                : format.equals("svg") ? "image/svg+xml" : "image/" + format;
        try {
            return "data:" + type + ";base64," + Platform.base64(Platform.readFile(path));
        } catch (IOException unreadable) {
            document.log.warn("image to embed not found or not readable: " + path);
            return "data:" + type + ";base64,";
        }
    }

    /**
     * The path of a file, kept inside the document's directory unless the safe mode trusts it.
     *
     * @param name what the path is, for messages
     */
    public String normalizeSystemPath(String target, String start, String name) {
        String from = start;
        String within = null;
        if (document.safe < Document.SAFE) {
            if (from == null) {
                from = document.baseDir;
            } else if (!Paths.root(from)) {
                from = document.baseDir + "/" + from;
            }
        } else {
            from = from == null ? document.baseDir : from;
            within = document.baseDir;
        }
        return document.paths.systemPath(target, from, within, name);
    }

    String normalizeWebPath(String target, String start, boolean preserveUri) {
        return preserveUri && Str.uriish(target)
                ? target.replace(" ", "%20")
                : document.paths.webPath(target, start);
    }

    /**
     * The text of a file, normalised line by line when asked to, or {@code null}.
     *
     * @param label what it is, for the message when it cannot be read; {@code null} for no message
     */
    String readAsset(String path, boolean normalize, String label) {
        try {
            byte[] bytes = Platform.readFile(path);
            return normalize
                    ? String.join("\n", Str.sourceLines(Str.decode(bytes), true))
                    : Platform.decode(bytes, 0, bytes.length, null);
        } catch (IOException unreadable) {
            if (label != null) {
                String docfile = (document.v20 ? this : document).attr("docfile", "<stdin>");
                document.log.warn(docfile + ": " + label + " does not exist or cannot be read: " + path);
            }
            return null;
        }
    }

    String readContents(String target, String start, boolean normalize, String label, boolean warnIfEmpty) {
        String path;
        String contents;
        if (Str.uriish(target) || start != null && Str.uriish(start)) {
            path = Str.uriish(target) ? target : document.paths.webPath(target, start);
            contents = readRemote(path, normalize, label);
        } else {
            path = normalizeSystemPath(target, start, label);
            contents = readAsset(path, normalize, label);
        }
        if (warnIfEmpty && contents != null && contents.isEmpty()) {
            document.log.warn("contents of " + label + " is empty: " + path);
        }
        return contents;
    }

    private String readRemote(String uri, boolean normalize, String label) {
        if (!document.hasAttr("allow-uri-read")) {
            document.log.warn("cannot retrieve contents of " + label + " at URI: " + uri
                    + " (allow-uri-read attribute not enabled)");
            return null;
        }
        try {
            String text = Str.decode(Platform.readUri(uri).bytes());
            return normalize ? String.join("\n", Str.sourceLines(text, true)) : text;
        } catch (IOException unreadable) {
            document.log.warn("could not retrieve contents of " + label + " at URI: " + uri);
            return null;
        }
    }

    // ------------------------------------------------------------------ substitutions

    public String applySubs(String text) {
        return applySubs(text, NORMAL_SUBS);
    }

    public String applySubs(String source, List<String> subs) {
        if (source.isEmpty() || subs == null) {
            return source;
        }
        String text = source;
        boolean restore = false;
        boolean clear = false;
        if (subs.contains("macros")) {
            text = extractPassthroughs(text);
            if (!passthroughs.isEmpty()) {
                restore = true;
                if (!passthroughsLocked) {
                    passthroughsLocked = clear = true;
                }
            }
        }
        for (String sub : subs) {
            text = switch (sub) {
                case "specialcharacters" -> subSpecialchars(text);
                case "quotes" -> subQuotes(text);
                case "attributes" -> text.contains("{") ? subAttributes(text, null) : text;
                case "replacements" -> subReplacements(text);
                case "macros" -> subMacros(text);
                case "highlight" -> highlight(text, subs.contains("callouts"));
                case "callouts" -> subs.contains("highlight") ? text : subCallouts(text);
                case "post_replacements" -> subPostReplacements(text);
                default -> {
                    document.log.warn("unknown substitution type " + sub);
                    yield text;
                }
            };
        }
        if (restore) {
            text = restorePassthroughs(text);
            if (clear) {
                passthroughs = List.of();
                passthroughsLocked = false;
            }
        }
        return text;
    }

    static String subSpecialchars(String text) {
        return Platform.escape(text);
    }

    String subQuotes(String source) {
        String text = source;
        for (Rx.Quote quote : document.compatMode ? Rx.Quoting.of(document).compatQuotes() : Rx.Quoting.of(document).quotes()) {
            if (text.contains(quote.mark())) {
                text = Rx.gsub(quote.pattern(), text, m -> quoted(m, quote));
            }
        }
        return text;
    }

    private String quoted(MatchResult m, Rx.Quote quote) {
        String type = quote.type();
        String unescaped = null;
        if (m.group().startsWith("\\")) {
            if (quote.constrained() && m.group(2) != null) {
                unescaped = "[" + m.group(2) + "]";
            } else {
                return m.group().substring(1);
            }
        }
        if (unescaped != null) {
            return unescaped + new Inline(this, "quoted", m.group(3), type).convert();
        }
        int at = quote.constrained() ? 2 : 1;
        Attrs attrs = null;
        if (m.group(at) != null) {
            attrs = quotedTextAttributes(m.group(at));
            type = type.equals("mark") ? "unquoted" : type;
        }
        Inline inline = new Inline(this, "quoted", m.group(at + 1), type, attrs);
        inline.id = attrs == null ? null : attrs.str("id");
        return (quote.constrained() ? m.group(1) : "") + inline.convert();
    }

    private Attrs quotedTextAttributes(String source) {
        String str = source.contains("{") ? subAttributes(source, null) : source;
        if (str.contains(",")) {
            str = str.substring(0, str.indexOf(','));
        }
        str = Str.strip(str);
        Attrs attrs = new Attrs();
        if (str.isEmpty()) {
            return attrs;
        }
        if (!str.startsWith(".") && !str.startsWith("#")) {
            attrs.put("role", str);
            return attrs;
        }
        int hash = str.indexOf('#');
        String before = hash < 0 ? str : str.substring(0, hash);
        String after = hash < 0 ? "" : str.substring(hash + 1);
        String roles = "";
        if (!after.isEmpty()) {
            int dot = after.indexOf('.');
            String newId = dot < 0 ? after : after.substring(0, dot);
            roles = dot < 0 ? "" : after.substring(dot + 1);
            if (!newId.isEmpty()) {
                attrs.put("id", newId);
            }
        }
        if (!roles.isEmpty()) {
            attrs.put(
                    "role",
                    before.length() > 1
                            ? Str.lstrip((before + "." + roles).replace('.', ' '))
                            : roles.replace('.', ' '));
        } else if (before.length() > 1) {
            attrs.put("role", Str.lstrip(before.replace('.', ' ')));
        }
        return attrs;
    }

    /** @param missing what to do about a missing attribute, or {@code null} for what the document says */
    public String subAttributes(String source, String missing) {
        return subAttributes(source, missing, false);
    }

    /** @param quiet whether to say nothing about a line that is dropped */
    String subAttributes(String source, String missing, boolean quiet) {
        Attrs docAttrs = document.attributes;
        boolean[] drop = new boolean[2]; // a line, an empty line
        String text = Rx.gsub(Rx.ATTRIBUTE_REFERENCE, source, m -> {
            if (m.group(1) != null || m.group(4) != null) {
                return "{" + m.group(2) + "}";
            }
            if (m.group(3) != null) {
                List<String> args = new ArrayList<>(Arrays.asList(m.group(2).split(":", 3)));
                String directive = args.removeFirst();
                if (directive.equals("set")) {
                    boolean set = Parser.storeAttribute(
                                    args.get(0), args.size() > 1 ? args.get(1) : "", document, null);
                    if (set || !"drop-line".equals(docAttrs.str("attribute-undefined", "drop-line"))) {
                        drop[1] = true;
                        return DEL;
                    }
                    drop[0] = true;
                    return CAN;
                }
                Object next = document.counter(args.get(0), args.size() > 1 ? args.get(1) : null);
                if (directive.equals("counter2")) {
                    drop[1] = true;
                    return DEL;
                }
                return next.toString();
            }
            String key = m.group(2).toLowerCase(Locale.ROOT);
            if (docAttrs.has(key)) {
                return docAttrs.str(key, "");
            }
            String intrinsic = Document.INTRINSIC_ATTRIBUTES.get(key);
            if (intrinsic != null && !(document.v20 && key.equals("cxx"))) {
                return intrinsic;
            }
            return switch (missing == null ? docAttrs.str("attribute-missing", "skip") : missing) {
                case "drop" -> {
                    drop[1] = true;
                    yield DEL;
                }
                case "drop-line" -> {
                    if (!quiet) {
                        document.log.info("dropping line containing reference to missing attribute: " + key);
                    }
                    drop[0] = true;
                    yield CAN;
                }
                case "warn" -> {
                    document.log.warn("skipping reference to missing attribute: " + key);
                    yield m.group();
                }
                default -> m.group();
            };
        });
        if (drop[1]) {
            List<String> kept = new ArrayList<>();
            for (String line : Str.lines(Str.squeeze(text, DEL.charAt(0)))) {
                if (!line.equals(DEL) && !(drop[0] && line.contains(CAN))) {
                    kept.add(line);
                }
            }
            return String.join("\n", kept).replace(DEL, "");
        }
        if (drop[0]) {
            List<String> kept = new ArrayList<>();
            if (text.contains("\n")) {
                for (String line : Str.lines(text)) {
                    if (!line.contains(CAN)) {
                        kept.add(line);
                    }
                }
            }
            return String.join("\n", kept);
        }
        return text;
    }

    String subReplacements(String source) {
        if (!Rx.matches(Rx.REPLACEABLE_TEXT, source)) {
            return source;
        }
        String text = source;
        for (Rx.Replacement r : Rx.REPLACEMENTS) {
            if (!text.contains(r.mark())) {
                continue;
            }
            text = Rx.gsub(r.pattern(), text, m -> {
                if (m.group().contains("\\")) {
                    return m.group().replaceFirst("\\\\", "");
                }
                return switch (r.restore()) {
                    case 'n' -> r.text();
                    case 'b' -> m.group(1) + r.text() + m.group(2);
                    default -> m.group(1) + r.text();
                };
            });
        }
        return text;
    }

    private static String unescapeBracket(String text) {
        return text.replace("\\]", "]");
    }

    static String normalizeText(String text, boolean whitespace, boolean unescapeBrackets) {
        if (text.isEmpty()) {
            return text;
        }
        String out = whitespace ? Str.strip(text).replace('\n', ' ') : text;
        return unescapeBrackets ? unescapeBracket(out) : out;
    }

    String subMacros(String source) {
        String text = document.extensions == null ? source : document.extensions.inlineMacros(this, source);
        boolean square = text.contains("[");
        boolean colon = text.contains(":");
        boolean macroish = square && colon;
        boolean macroishShort = macroish && text.contains(":[");
        Attrs docAttrs = document.attributes;
        if (docAttrs.has("experimental")) {
            if (macroishShort && (text.contains("kbd:") || text.contains("btn:"))) {
                text = Rx.gsub(Rx.INLINE_KBD_BTN, text, this::kbdBtn);
            }
            if (macroish && text.contains("menu:")) {
                text = Rx.gsub(Rx.INLINE_MENU_MACRO, text, this::menuMacro);
            }
            if (text.contains("\"") && text.contains("&gt;")) {
                text = Rx.gsub(Rx.INLINE_MENU, text, m -> {
                    if (m.group().startsWith("\\")) {
                        return m.group().substring(1);
                    }
                    List<String> items = new ArrayList<>();
                    Str.split(m.group(1), "&gt;").forEach(item -> items.add(Str.strip(item)));
                    String menu = items.removeFirst();
                    String item = items.isEmpty() ? null : items.removeLast();
                    return menu(menu, items, item);
                });
            }
        }
        if (macroish && (text.contains("image:") || text.contains("icon:"))) {
            text = Rx.gsub(Rx.INLINE_IMAGE, text, this::image);
        }
        if (text.contains("((") && text.contains("))") || macroishShort && text.contains("dexterm")) {
            text = Rx.gsub(Rx.INLINE_INDEXTERM, text, this::indexterm);
        }
        if (colon && text.contains("://")) {
            text = Rx.gsub(Rx.INLINE_LINK, text, this::link);
        }
        if (macroish && (text.contains("link:") || text.contains("ilto:"))) {
            text = Rx.gsub(Rx.INLINE_LINK_MACRO, text, this::linkMacro);
        }
        if (text.contains("@")) {
            text = Rx.gsub(Rx.INLINE_EMAIL, text, m -> {
                if (m.group(1) != null) {
                    return m.group(1).equals("\\") ? m.group().substring(1) : m.group();
                }
                return new Inline(this, "anchor", m.group(), "link").target("mailto:" + m.group()).convert();
            });
        }
        if (square && "list_item".equals(context) && parent instanceof Block list
                && "bibliography".equals(list.style)) {
            Matcher m = Rx.match(Rx.INLINE_BIBLIO_ANCHOR, text);
            if (m != null) {
                Inline anchor = new Inline(this, "anchor", m.group(2), "bibref");
                anchor.id = m.group(1);
                text = text.substring(0, m.start()) + anchor.convert() + text.substring(m.end());
            }
        }
        if (square && text.contains("[[") || macroish && text.contains("or:")) {
            text = Rx.gsub(document.next ? Rx.INLINE_ANCHOR_NEXT : Rx.INLINE_ANCHOR, text, m -> {
                if (m.group(1) != null) {
                    return m.group().substring(1);
                }
                boolean shorthand = m.group(2) != null;
                String reftext = shorthand ? m.group(3) : m.group(5) == null ? null : unescapeBracket(m.group(5));
                Inline anchor = new Inline(this, "anchor", reftext, "ref");
                anchor.id = shorthand ? m.group(2) : m.group(4);
                return anchor.convert();
            });
        }
        if (text.contains("&") && text.contains(";&l") || macroish && text.contains("xref:")) {
            text = Rx.gsub(Rx.INLINE_XREF, text, this::xref);
        }
        if (macroish && text.contains("tnote")) {
            text = Rx.gsub(Rx.INLINE_FOOTNOTE, text, this::footnote);
        }
        return text;
    }

    private String kbdBtn(MatchResult m) {
        if (m.group(1) != null) {
            return m.group().substring(1);
        }
        if (m.group(2).equals("btn")) {
            return new Inline(this, "button", normalizeText(m.group(3), true, true), null).convert();
        }
        String keys = unescapeBracket(Str.strip(m.group(3)));
        List<String> all = new ArrayList<>();
        int comma = keys.length() > 1 ? keys.indexOf(',', 1) : -1;
        int plus = keys.length() > 1 ? keys.indexOf('+', 1) : -1;
        int at = comma < 0 ? plus : plus < 0 ? comma : Math.min(comma, plus);
        if (at > 0) {
            String delimiter = keys.substring(at, at + 1);
            if (keys.endsWith(delimiter)) {
                Str.splitAll(Str.chop(keys), delimiter).forEach(key -> all.add(Str.strip(key)));
                all.set(all.size() - 1, all.getLast() + delimiter);
            } else {
                Str.split(keys, delimiter).forEach(key -> all.add(Str.strip(key)));
            }
        } else {
            all.add(keys);
        }
        Attrs attrs = new Attrs();
        attrs.put("keys", all);
        return new Inline(this, "kbd", null, null, attrs).convert();
    }

    private String menuMacro(MatchResult m) {
        if (m.group().startsWith("\\")) {
            return m.group().substring(1);
        }
        List<String> submenus = new ArrayList<>();
        String item = null;
        String items = m.group(2);
        if (items != null) {
            items = unescapeBracket(items);
            String delimiter = items.contains("&gt;") ? "&gt;" : items.contains(",") ? "," : null;
            if (delimiter == null) {
                item = Str.rstrip(items);
            } else {
                Str.split(items, delimiter).forEach(submenu -> submenus.add(Str.strip(submenu)));
                item = submenus.isEmpty() ? null : submenus.removeLast();
            }
        }
        return menu(m.group(1), submenus, item);
    }

    private String menu(String menu, List<String> submenus, String item) {
        Attrs attrs = new Attrs();
        attrs.put("menu", menu);
        attrs.put("submenus", submenus);
        attrs.put("menuitem", item);
        return new Inline(this, "menu", null, null, attrs).convert();
    }

    private String image(MatchResult m) {
        String all = m.group();
        if (all.startsWith("\\")) {
            return all.substring(1);
        }
        boolean icon = all.startsWith("icon:");
        String target = m.group(1);
        Attrs attrs = parseAttributes(
                normalizeText(m.group(2), true, true),
                icon ? List.of("size") : List.of("alt", "width", "height"), null, false);
        if (!icon) {
            setImagesdir(attrs);
        }
        if (attrs.get("alt") == null) {
            String alt = Str.stem(target, document.v20).replace('_', ' ').replace('-', ' ');
            attrs.put("default-alt", alt);
            attrs.put("alt", alt);
        }
        Inline image = new Inline(this, "image", null, icon ? "icon" : "image", attrs).target(target);
        image.id = icon || document.v20 ? null : attrs.str("id");
        return image.convert();
    }

    final void setImagesdir(Attrs attrs) {
        if (document.v20) {
            attrs.put("imagesdir", document.attributes.get("imagesdir"));
        } else {
            attrs.orSet("imagesdir", document.attributes.get("imagesdir"));
        }
    }

    private static List<String> simpleCsv(String str) {
        List<String> values = new ArrayList<>();
        if (str.isEmpty()) {
            return values;
        }
        if (!str.contains("\"")) {
            Str.split(str, ",").forEach(value -> values.add(Str.strip(value)));
            return values;
        }
        StringBuilder accum = new StringBuilder();
        boolean open = false;
        for (char c : str.toCharArray()) {
            if (c == ',' && !open) {
                values.add(Str.strip(accum.toString()));
                accum.setLength(0);
            } else if (c == '"') {
                open = !open;
            } else {
                accum.append(c);
            }
        }
        values.add(Str.strip(accum.toString()));
        return values;
    }

    private static void seeAlso(Attrs attrs) {
        String also = attrs.str("see-also");
        if (also != null) {
            List<String> all = new ArrayList<>();
            for (String item : also.contains(",") ? Str.split(also, ",") : List.of(also)) {
                all.add(also.contains(",") ? Str.lstrip(item) : item);
            }
            attrs.put("see-also", all);
        }
    }

    private String indexterm(MatchResult m) {
        String all = m.group();
        boolean escaped = all.startsWith("\\");
        if (m.group(1) != null) {
            if (escaped) {
                return all.substring(1);
            }
            String term = normalizeText(m.group(2), true, true);
            Attrs attrs = null;
            if (term.contains("=")) {
                attrs = new AttributeList(term, this, document.v20).parse(List.of());
            }
            boolean visible = m.group(1).equals("indexterm2");
            String first = attrs == null ? null : attrs.str("1");
            if (first == null) {
                attrs = new Attrs();
                attrs.put("terms", term.contains("=")
                        // 2.0 takes the text for a list, and so its letters for terms.
                        ? document.v20 ? Str.chars(term) : List.of(term)
                        : simpleCsv(term));
            } else {
                List<String> terms = new ArrayList<>();
                for (String number : List.of("1", "2", "3")) {
                    if (attrs.get(number) == null) {
                        break;
                    }
                    terms.add(attrs.str(number));
                }
                attrs.put("terms", terms);
                seeAlso(attrs);
                term = first;
            }
            return new Inline(this, "indexterm", visible ? term : null, visible ? "visible" : null, attrs).convert();
        }
        String text = m.group(3);
        boolean visible = true;
        String before = null;
        String after = "";
        if (escaped) {
            if (!(text.startsWith("(") && text.endsWith(")"))) {
                return all.substring(1);
            }
            text = text.length() < 2 ? "" : text.substring(1, text.length() - 1);
            before = "(";
            after = ")";
        } else if (text.startsWith("(")) {
            if (text.endsWith(")")) {
                text = text.length() < 2 ? "" : text.substring(1, text.length() - 1);
                visible = false;
            } else {
                text = text.substring(1);
                before = "(";
            }
        } else if (text.endsWith(")")) {
            text = Str.chop(text);
            before = "";
            after = ")";
        }
        String term = normalizeText(text, true, false);
        Attrs attrs = new Attrs();
        if (term.contains(";&")) {
            int see = term.indexOf(" &gt;&gt; ");
            if (see >= 0) {
                attrs.put("see", term.substring(see + 10));
                term = term.substring(0, see);
            } else if (term.contains(" &amp;&gt; ")) {
                List<String> parts = Str.split(term, " &amp;&gt; ");
                term = parts.isEmpty() ? null : parts.removeFirst();
                attrs.put("see-also", parts);
            }
        }
        if (!visible) {
            attrs.put("terms", simpleCsv(term));
        }
        String subbed =
                new Inline(this, "indexterm", visible ? term : null, visible ? "visible" : null, attrs).convert();
        return before == null ? subbed : before + subbed + after;
    }

    /** The link's text and, through {@code attrs}, what else its brackets say. */
    private String attributesFromText(String text, String fallback, Attrs attrs) {
        Attrs parsed = new AttributeList(text.replace('\n', ' '), this, document.v20).parse(List.of());
        String first = parsed.str("1");
        if (first == null) {
            attrs.putAll(parsed);
            return fallback;
        }
        if (first.equals(text.replace('\n', ' '))) {
            return text;
        }
        attrs.putAll(parsed);
        return first;
    }

    private String withoutScheme(String target) {
        return document.attributes.has("hide-uri-scheme")
                ? Rx.URI_SNIFF.matcher(target).replaceFirst("")
                : target;
    }

    private static Attrs bare(Attrs given) {
        Attrs attrs = given == null ? new Attrs() : given;
        attrs.put("role", attrs.has("role") ? "bare " + attrs.str("role", "") : "bare");
        return attrs;
    }

    private String link(MatchResult m) {
        String all = m.group();
        String prefix = m.group(1);
        String scheme = m.group(3);
        if (m.group(2) != null && m.group(5) == null) {
            if (prefix.startsWith("\\")) {
                return all.substring(1);
            }
            if (scheme.startsWith("\\")) {
                return prefix + all.substring(prefix.length() + 1);
            }
            if (m.group(6) == null) {
                return all;
            }
            String target = scheme + m.group(6);
            return new Inline(this, "anchor", withoutScheme(target), "link", bare(null)).target(target).convert();
        }
        if (scheme.startsWith("\\")) {
            return prefix + all.substring(prefix.length() + 1);
        }
        String target = scheme + (m.group(4) == null ? m.group(7) : m.group(4));
        String suffix = "";
        String linkText = null;
        if (m.group(5) != null) {
            prefix = prefix.equals("link:") ? "" : prefix;
            linkText = m.group(5).isEmpty() ? null : m.group(5);
        } else {
            if (prefix.equals("link:") || prefix.equals("\"") || prefix.equals("'")) {
                return all;
            }
            String last = m.group(8);
            if (last.equals(";") || last.equals(":")) {
                target = Str.chop(target);
                suffix = last;
                if (target.endsWith(")")) {
                    target = Str.chop(target);
                    suffix = ")" + last;
                }
                if (target.equals(scheme)) {
                    return all;
                }
            }
        }
        Attrs attrs = null;
        String linkId = null;
        boolean isBare = false;
        if (linkText != null) {
            boolean changed = linkText.contains("]");
            linkText = unescapeBracket(linkText);
            if (!document.compatMode && linkText.contains("=")) {
                attrs = new Attrs();
                linkText = attributesFromText(linkText, "", attrs);
                changed = true;
                linkId = attrs.str("id");
            }
            if (linkText.endsWith("^")) {
                linkText = Str.chop(linkText);
                changed = true;
                attrs = attrs == null ? new Attrs() : attrs;
                attrs.orSet("window", "_blank");
            }
            if (changed && linkText.isEmpty()) {
                linkText = withoutScheme(target);
                isBare = true;
            }
        } else {
            linkText = withoutScheme(target);
            isBare = true;
        }
        if (isBare) {
            attrs = bare(attrs);
        }
        Inline link = new Inline(this, "anchor", linkText, "link", attrs).target(target);
        link.id = linkId;
        return prefix + link.convert() + suffix;
    }

    private String linkMacro(MatchResult m) {
        if (m.group().startsWith("\\")) {
            return m.group().substring(1);
        }
        boolean mailto = m.group(1) != null;
        String target = mailto ? "mailto:" + m.group(2) : m.group(2);
        Attrs attrs = null;
        String linkId = null;
        String linkText = m.group(3);
        if (!linkText.isEmpty()) {
            linkText = unescapeBracket(linkText);
            if (mailto) {
                if (!document.compatMode && linkText.contains(",")) {
                    attrs = new Attrs();
                    linkText = attributesFromText(linkText, "", attrs);
                    linkId = attrs.str("id");
                    if (attrs.has("2")) {
                        target += "?subject=" + Str.encodeUriComponent(attrs.str("2", ""));
                        if (attrs.has("3")) {
                            target += "&amp;body=" + Str.encodeUriComponent(attrs.str("3", ""));
                        }
                    }
                }
            } else if (!document.compatMode && linkText.contains("=")) {
                attrs = new Attrs();
                linkText = attributesFromText(linkText, "", attrs);
                linkId = attrs.str("id");
            }
            if (linkText.endsWith("^")) {
                linkText = Str.chop(linkText);
                attrs = attrs == null ? new Attrs() : attrs;
                attrs.orSet("window", "_blank");
            }
        }
        if (linkText.isEmpty()) {
            if (mailto) {
                linkText = m.group(2);
            } else {
                linkText = withoutScheme(target);
                linkText = linkText.isEmpty() ? target : linkText;
                attrs = bare(attrs);
            }
        }
        Inline link = new Inline(this, "anchor", linkText, "link", attrs).target(target);
        link.id = linkId;
        return link.convert();
    }

    private String xref(MatchResult m) {
        if (m.group().startsWith("\\")) {
            return m.group().substring(1);
        }
        Attrs attrs = new Attrs();
        boolean macro = m.group(1) == null;
        String refid = macro ? m.group(2) : m.group(1);
        String linkText = null;
        if (!macro) {
            int comma = refid.indexOf(',');
            if (comma >= 0) {
                linkText = Str.lstrip(refid.substring(comma + 1));
                linkText = linkText.isEmpty() ? null : linkText;
                refid = refid.substring(0, comma);
            }
        } else if (m.group(3) != null) {
            linkText = unescapeBracket(m.group(3));
            if (!document.compatMode && linkText.contains("=")) {
                linkText = attributesFromText(linkText, null, attrs);
            }
        }
        String target = null;
        String path = null;
        String fragment = null;
        boolean toSource = false;
        int hash = refid.indexOf('#');
        if (document.compatMode) {
            fragment = refid;
        } else if (hash >= 0 && refid.charAt(hash > 0 ? hash - 1 : refid.length() - 1) != '&') {
            if (hash == 0) {
                target = refid;
                fragment = refid.substring(1);
            } else {
                path = refid.substring(0, hash);
                fragment = hash + 1 < refid.length() ? refid.substring(hash + 1) : null;
                if (macro) {
                    if (path.endsWith(".adoc")) {
                        path = path.substring(0, path.length() - 5);
                        toSource = true;
                    } else {
                        toSource = !Str.hasExtname(path, document.v20);
                    }
                } else {
                    toSource = true;
                    if (Document.ASCIIDOC_EXTENSIONS.stream().anyMatch(path::endsWith)) {
                        path = path.substring(0, path.lastIndexOf('.'));
                    }
                }
            }
        } else if (macro && refid.endsWith(".adoc")) {
            path = refid.substring(0, refid.length() - 5);
            toSource = true;
        } else if (macro && Str.hasExtname(refid, document.v20)) {
            path = refid;
        } else {
            fragment = refid;
        }
        if (target != null) {
            refid = fragment;
            checkReference(refid);
        } else if (path != null) {
            if (toSource && (path.equals(document.attributes.str("docname"))
                    || Boolean.TRUE.equals(document.catalog.includes.get(path)))) {
                refid = fragment;
                path = null;
                target = fragment == null ? "#" : "#" + fragment;
                if (fragment != null) {
                    checkReference(fragment);
                }
            } else {
                refid = path;
                path = document.attributes.str("relfileprefix", "") + path
                        + (toSource ? document.attributes.has("relfilesuffix")
                                ? document.attributes.str("relfilesuffix", "")
                                : document.outfilesuffix : "");
                target = path;
                if (fragment != null) {
                    refid = refid + "#" + fragment;
                    target = path + "#" + fragment;
                }
            }
        } else if (document.compatMode || document.catalog.refs.containsKey(fragment)) {
            refid = fragment;
            target = "#" + fragment;
            checkReference(refid);
        } else {
            String resolved = fragment.contains(" ") || !fragment.toLowerCase(Locale.ROOT).equals(fragment)
                    ? document.resolveId(fragment)
                    : null;
            if (resolved == null) {
                document.log.info("possible invalid reference: " + fragment);
            }
            fragment = resolved == null ? fragment : resolved;
            refid = fragment;
            target = "#" + fragment;
        }
        attrs.put("path", path);
        attrs.put("fragment", fragment);
        attrs.put("refid", refid);
        return new Inline(this, "anchor", linkText, "xref", attrs).target(target).convert();
    }

    private void checkReference(String refid) {
        if (!document.catalog.refs.containsKey(refid)) {
            document.log.info("possible invalid reference: " + refid);
        }
    }

    private String footnote(MatchResult m) {
        if (m.group().startsWith("\\")) {
            return m.group().substring(1);
        }
        String noteId;
        String content;
        if (m.group(1) != null) {
            if (m.group(3) == null) {
                return m.group();
            }
            String[] parts = m.group(3).split(",", 2);
            noteId = parts[0];
            content = parts.length > 1 ? parts[1] : null;
            if (!document.compatMode) {
                document.log.warn("found deprecated footnoteref macro: " + m.group()
                        + "; use footnote macro with target instead");
            }
        } else {
            noteId = m.group(2);
            content = m.group(3);
        }
        String type = null;
        String target = null;
        Object index = null;
        if (noteId != null) {
            Document.Footnote known = document.footnote(noteId);
            if (known != null) {
                index = known.index();
                content = known.text();
                type = "xref";
                target = noteId;
                noteId = null;
            } else if (content != null) {
                content = restorePassthroughs(normalizeText(content, true, true));
                index = document.counter("footnote-number", null);
                document.catalog.footnotes.add(new Document.Footnote(index, noteId, content));
                type = "ref";
            } else {
                document.log.warn("invalid footnote reference: " + noteId);
                type = "xref";
                target = noteId;
                content = noteId;
                noteId = null;
            }
        } else if (content != null) {
            content = restorePassthroughs(normalizeText(content, true, true));
            index = document.counter("footnote-number", null);
            document.catalog.footnotes.add(new Document.Footnote(index, null, content));
        } else {
            return m.group();
        }
        Attrs attrs = new Attrs();
        attrs.put("index", index);
        Inline note = new Inline(this, "footnote", content, type, attrs).target(target);
        note.id = noteId;
        return note.convert();
    }

    private String subPostReplacements(String text) {
        if (attributes.get("hardbreaks-option") != null || document.attributes.get("hardbreaks-option") != null) {
            List<String> lines = Str.lines(text);
            if (lines.size() < 2) {
                return text;
            }
            for (int i = 0; i < lines.size() - 1; i++) {
                lines.set(i, new Inline(this, "break", Str.chomp(lines.get(i), " +"), "line").convert());
            }
            return String.join("\n", lines);
        }
        if (text.contains(" +")) {
            return Rx.gsub(Rx.HARD_LINE_BREAK, text, m -> new Inline(this, "break", m.group(1), "line").convert());
        }
        return text;
    }

    private record Conum(Object guard, String number) {}

    /** The source with its tokens marked, and its callouts taken out meanwhile. */
    String highlight(String given, boolean callouts) {
        String source = given;
        Map<Integer, List<Conum>> conums = new TreeMap<>();
        if (callouts) {
            List<String> lines = Str.splitAll(given, "\n");
            int[] autonum = {0};
            for (int i = 0; i < lines.size(); i++) {
                int line = i + 1;
                lines.set(i, Rx.gsub(
                        hasAttr("line-comment") ? Rx.calloutExtract(attr("line-comment", "")) : Rx.CALLOUT_EXTRACT,
                        lines.get(i), m -> {
                            if (m.group(2) != null) {
                                return m.group().replaceFirst("\\\\", "");
                            }
                            Object guard = m.group(1) != null
                                    ? m.group(1) : "--".equals(m.group(3)) ? List.of("<!--", "-->") : null;
                            conums.computeIfAbsent(line, key -> new ArrayList<>()).add(new Conum(
                                    guard, m.group(4).equals(".") ? String.valueOf(++autonum[0]) : m.group(4)));
                            return "";
                        }));
            }
            source = String.join("\n", lines) + (conums.containsKey(lines.size()) ? "\n" : "");
        }
        CodeFormat.Highlighted result = document.codeFormat.highlight((Block) this, source, !conums.isEmpty());
        String html = result.html();
        if (conums.isEmpty()) {
            return html;
        }
        List<String> lines = Str.splitAll(html.substring(result.start()), "\n");
        for (int i = 0; i < lines.size(); i++) {
            List<String> marks = new ArrayList<>();
            for (Conum conum : conums.getOrDefault(i + 1, List.of())) {
                Attrs attrs = new Attrs();
                attrs.put("guard", conum.guard());
                Inline callout = new Inline(this, "callout", conum.number(), null, attrs);
                callout.id = document.catalog.callouts.readNextId();
                marks.add(callout.convert());
            }
            lines.set(i, lines.get(i) + String.join(" ", marks));
        }
        return html.substring(0, result.start()) + String.join("\n", lines);
    }

    private String subCallouts(String text) {
        int[] autonum = {0};
        return Rx.gsub(
                hasAttr("line-comment") ? Rx.calloutSource(attr("line-comment", "")) : Rx.CALLOUT_SOURCE, text, m -> {
                    if (m.group(2) != null) {
                        return m.group().replaceFirst("\\\\", "");
                    }
                    Attrs attrs = new Attrs();
                    attrs.put("guard", m.group(1) != null ? m.group(1) : "--".equals(m.group(3)) ? List.of("<!--", "-->") : null);
                    Inline callout = new Inline(this, "callout",
                            m.group(4).equals(".") ? String.valueOf(++autonum[0]) : m.group(4), null, attrs);
                    callout.id = document.catalog.callouts.readNextId();
                    return callout.convert();
                });
    }

    // ------------------------------------------------------------------ passthroughs

    private String keep(String text, List<String> subs, String type, Attrs attrs) {
        if (passthroughs.isEmpty()) {
            passthroughs = new ArrayList<>();
        }
        passthroughs.add(new Pass(text, subs, type, attrs));
        return PASS_START + (passthroughs.size() - 1) + PASS_END;
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }

    private String extractPassthroughs(String source) {
        boolean compat = document.compatMode;
        String text = source;
        if (text.contains("++") || text.contains("$$") || text.contains("ss:")) {
            text = Rx.gsub(Rx.Quoting.of(document).passMacro(), text, this::passMacro);
        }
        if (compat ? text.contains("`") : text.contains("+") || text.contains("-")) {
            text = Rx.gsub(compat ? Rx.Quoting.of(document).compatPass() : Rx.Quoting.of(document).pass(), text, this::passInline);
        }
        if (text.contains(":") && (text.contains("stem:") || text.contains("math:"))) {
            text = Rx.gsub(Rx.INLINE_STEM, text, m -> {
                if (m.group().startsWith("\\")) {
                    return m.group().substring(1);
                }
                String type = m.group(1).equals("stem") ? Document.stemType(document.attributes.str("stem")) : m.group(1);
                String content = normalizeText(m.group(3), false, true);
                if (type.equals("latexmath") && content.startsWith("$") && content.endsWith("$")) {
                    content = content.length() < 2 ? "" : content.substring(1, content.length() - 1);
                }
                return keep(content, m.group(2) != null
                        ? resolvePassSubs(m.group(2), "stem macro")
                        : "html".equals(document.attributes.str("basebackend")) ? BASIC_SUBS : null, type, null);
            });
        }
        return text;
    }

    private String passMacro(MatchResult m) {
        String boundary = m.group(4);
        if (boundary == null) {
            if (m.group(6) != null && m.group(6).equals("\\")) {
                return m.group().substring(1);
            }
            return keep(
                    normalizeText(m.group(8), false, true),
                    m.group(7) == null ? null : resolvePassSubs(m.group(7), "passthrough macro"), null, null);
        }
        String attrlist = m.group(2);
        String escapes = m.group(3);
        String inner = m.group(5);
        if (document.compatMode && boundary.equals("++")) {
            return (attrlist == null ? orEmpty(m.group(1)) : m.group(1) + "[" + attrlist + "]") + escapes + "++"
                    + extractPassthroughs(inner) + "++";
        }
        String preceding = "";
        Attrs attrs = null;
        boolean old = false;
        if (attrlist != null) {
            if (!escapes.isEmpty()) {
                return m.group(1) + "[" + attrlist + "]" + escapes.substring(1) + boundary + inner + boundary;
            }
            if (m.group(1).equals("\\")) {
                preceding = "[" + attrlist + "]";
            } else if (boundary.equals("++") && (attrlist.equals("x-") || attrlist.endsWith(" x-"))) {
                old = true;
                attrs = oldAttributes(attrlist);
            } else {
                attrs = quotedTextAttributes(attrlist);
            }
        } else if (!escapes.isEmpty()) {
            return escapes.substring(1) + boundary + inner + boundary;
        }
        List<String> subs = boundary.equals("+++") ? List.of() : BASIC_SUBS;
        return preceding + (attrs == null
                ? keep(inner, subs, null, null)
                : old ? keep(inner, NORMAL_SUBS, "monospaced", attrs) : keep(inner, subs, "unquoted", attrs));
    }

    private Attrs oldAttributes(String attrlist) {
        return attrlist.equals("x-")
                ? new Attrs()
                : quotedTextAttributes(attrlist.substring(0, attrlist.length() - 3));
    }

    private String passInline(MatchResult m) {
        boolean compat = document.compatMode;
        String preceding = m.group(1);
        String attrlist = m.group(4) != null ? m.group(4) : m.group(3);
        String quotedText = m.group(5);
        boolean escaped = m.group(6) != null;
        String mark = m.group(7);
        String content = m.group(8);
        boolean oldForced = !compat && attrlist != null && (attrlist.equals("x-") || attrlist.endsWith(" x-"));
        boolean old = compat || oldForced;
        Attrs attrs = null;
        // In compat mode an empty attribute list stands for the end of the text.
        if (attrlist != null && !(compat && m.group(4) == null)) {
            if (escaped) {
                return preceding + "[" + attrlist + "]" + quotedText.substring(1);
            }
            if (preceding.equals("\\")) {
                if (oldForced && mark.equals("`")) {
                    return preceding + "[" + attrlist + "]" + quotedText;
                }
                preceding = "[" + attrlist + "]";
            } else {
                attrs = oldForced ? oldAttributes(attrlist) : quotedTextAttributes(attrlist);
            }
        } else if (escaped) {
            return preceding + quotedText.substring(1);
        } else if (compat && preceding.equals("\\")) {
            return quotedText;
        }
        if (compat) {
            return preceding + keep(content, BASIC_SUBS, "monospaced", attrs);
        }
        if (attrs == null) {
            return preceding + keep(content, BASIC_SUBS, null, null);
        }
        return preceding + (old
                ? keep(content, mark.equals("`") ? BASIC_SUBS : NORMAL_SUBS, "monospaced", attrs)
                : keep(content, BASIC_SUBS, "unquoted", attrs));
    }

    String restorePassthroughs(String source) {
        return Rx.gsub(PASS_SLOT, source, m -> {
            int key = Integer.parseInt(m.group(1));
            if (key >= passthroughs.size()) {
                document.log.error("unresolved passthrough detected: " + source);
                return "??pass??";
            }
            Pass pass = passthroughs.get(key);
            String text = applySubs(pass.text(), pass.subs());
            if (pass.type() != null) {
                Inline quoted = new Inline(this, "quoted", text, pass.type(), pass.attributes());
                quoted.id = pass.attributes() == null ? null : pass.attributes().str("id");
                text = quoted.convert();
            }
            return text.contains(PASS_START) ? restorePassthroughs(text) : text;
        });
    }

    // ------------------------------------------------------------------ which substitutions

    List<String> resolvePassSubs(String subs, String subject) {
        return resolveSubs(subs, true, null, subject);
    }

    /**
     * {@code null} when the list says nothing at all.
     *
     * @param subject what the substitutions are for, for the message about those that do not exist
     */
    List<String> resolveSubs(String source, boolean inline, List<String> defaults, String subject) {
        if (Str.empty(source)) {
            return null;
        }
        String subs = source.replace(" ", "");
        boolean modifiers = subs.contains("+") || subs.contains("-");
        List<String> candidates = null;
        for (String part : Str.split(subs, ",")) {
            String key = part;
            char operation = 0;
            if (modifiers) {
                if (key.startsWith("+") || key.startsWith("-")) {
                    operation = key.charAt(0);
                    key = key.substring(1);
                } else if (key.endsWith("+")) {
                    operation = '<';
                    key = Str.chop(key);
                }
            }
            List<String> resolved;
            if (inline && (key.equals("verbatim") || key.equals("v"))) {
                resolved = BASIC_SUBS;
            } else if (SUB_GROUPS.containsKey(key)) {
                resolved = SUB_GROUPS.get(key);
            } else if (inline && SUB_HINTS.containsKey(key)) {
                String hint = SUB_HINTS.get(key);
                resolved = SUB_GROUPS.getOrDefault(hint, List.of(hint));
            } else {
                resolved = List.of(key);
            }
            if (candidates == null) {
                candidates = operation != 0 && defaults != null ? new ArrayList<>(defaults) : new ArrayList<>();
            }
            switch (operation) {
                case '<' -> candidates.addAll(0, resolved);
                case '-' -> candidates.removeAll(resolved);
                default -> candidates.addAll(resolved);
            }
        }
        if (candidates == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        for (String candidate : candidates) {
            boolean known = SUB_GROUPS.containsKey(candidate) || NORMAL_SUBS.contains(candidate)
                    || !inline && candidate.equals("callouts");
            if (!known) {
                invalid.add(candidate);
            } else if (!out.contains(candidate)) {
                out.add(candidate);
            }
        }
        if (!invalid.isEmpty()) {
            document.log.warn("invalid substitution type" + (invalid.size() > 1 ? "s" : "") + " for " + subject + ": "
                    + String.join(", ", invalid));
        }
        return out;
    }

    /**
     * The substitutions that a {@code subs} attribute names.
     *
     * @param subject what they are for, for the message about those that do not exist
     */
    public List<String> resolveBlockSubs(String subs, String subject) {
        return resolveSubs(subs, false, null, subject);
    }

    /** Parses an attribute list, into {@code into} when that is given. */
    Attrs parseAttributes(String attrlist, List<String> positional, Attrs into, boolean subInput) {
        return parseAttributes(attrlist, positional, into, subInput, null);
    }

    Attrs parseAttributes(String attrlist, List<String> positional, Attrs into, boolean subInput, Node block) {
        Attrs out = into == null ? new Attrs() : into;
        if (Str.empty(attrlist)) {
            return out;
        }
        String list = subInput && attrlist.contains("{") ? document.subAttributes(attrlist, null) : attrlist;
        Attrs parsed = new AttributeList(list, block, document.v20).parse(positional);
        out.putAll(parsed);
        return out;
    }
}
