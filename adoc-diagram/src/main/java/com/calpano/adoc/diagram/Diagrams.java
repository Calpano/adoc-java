package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Attrs;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Document;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.asciidoctor.Inline;
import com.calpano.adoc.asciidoctor.Node;
import com.calpano.adoc.asciidoctor.Nodes;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Diagrams in documents, as asciidoctor-diagram has them: the blocks and macros {@code plantuml},
 * {@code salt}, {@code graphviz} and {@code mermaid}.
 *
 * <p>The images go where asciidoctor-diagram puts them, and so does the cache, which knows the same
 * file names. A document that is not trusted, at {@code SECURE}, gets no drawings: PlantUML and
 * Graphviz read files, and the images are files too.
 */
public final class Diagrams implements Extensions.Provider {

    /** The format of Mermaid that leaves the drawing to the page. */
    private static final String CLIENT = "client";

    private static final String CLIENT_CODE = "<pre class=\"mermaid\">";
    private static final Pattern NUMBER = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)");

    @Override
    public String name() {
        return "asciidoctor-diagram";
    }

    @Override
    public void register(Extensions extensions) {
        register(extensions, "plantuml", new PlantUml("uml"));
        register(extensions, "salt", new PlantUml("salt"));
        register(extensions, "graphviz", new Graphviz());
        register(extensions, "mermaid", new Mermaid());
        extensions.postprocessor(Diagrams::withScript);
    }

    static void register(Extensions extensions, String type, Drawer drawer) {
        extensions.block(type, (parent, reader, attributes) ->
                        block(type, drawer, parent, reader.readLines(), null, attributes, 2))
                .contexts("listing", "literal", "open")
                .contentModel("simple")
                .positional("target", "format");
        extensions.blockMacro(type, (parent, target, attributes) ->
                        block(type, drawer, parent, null, file(parent, target), attributes, 1))
                .positional("format");
        extensions.inlineMacro(type, (parent, target, attributes) -> inline(type, drawer, parent, target, attributes))
                .positional("format");
    }

    private static String file(Node parent, String target) {
        return parent.normalizeSystemPath(parent.subAttributes(target, "warn"), null, "path");
    }

    private static Inline inline(String type, Drawer drawer, Node parent, String target, Attrs attributes) {
        Block within = parent instanceof Block block ? block : parent.document();
        Block block = block(type, drawer, within, null, file(parent, target), attributes, 1);
        Attrs attrs = new Attrs(block.attributes());
        Object image = attrs.remove("target");
        attrs.remove("subs");
        return block.context().equals("image")
                ? Nodes.inlineImage(parent, image.toString(), attrs)
                : Nodes.quoted(parent, "monospaced", block.source(), attrs);
    }

    /** @param positional how many attributes by position there are, of those that have a name */
    private static Block block(
            String type, Drawer drawer, Block parent, List<String> lines, String file, Attrs given, int positional) {
        Attrs attributes = new Attrs();
        given.forEach((name, value) -> attributes.put(name.toLowerCase(Locale.ROOT), value));
        for (int i = positional + 1; given.get(String.valueOf(i)) != null; i++) {
            attributes.put(given.str(String.valueOf(i)), "true");
        }
        Document document = parent.document();
        Source source = new Source(type, parent, attributes, file);
        String code = "";
        try {
            code = source.parent().applySubs(file == null ? String.join("\n", lines) : text(file), subs(source));
            String format = (String) attributes.remove("format");
            format = format != null ? format : source.globalAttr("format");
            if (type.equals("mermaid") && CLIENT.equals(format == null && !Disk.present() ? CLIENT : format)) {
                return client(source, code);
            }
            String server = source.documentAttr("kroki-server-url");
            if (server != null) {
                return titled(served(source, server, code, format == null ? "svg" : format), attributes);
            }
            if (!Source.trusted(parent)) {
                throw new IOException("the document is not trusted to draw");
            }
            format = format != null ? format : drawer.formats().getFirst();
            if (!drawer.formats().contains(format)) {
                throw new IOException(type + " does not support output format " + format);
            }
            Object title = attributes.remove("title");
            Object caption = attributes.remove("caption");
            String prepared = drawer.prepare(source, code);
            Block block = format.endsWith("txt")
                    ? literal(drawer, source, prepared, format)
                    : image(drawer, source, code, prepared, format);
            attributes.put("title", title);
            attributes.put("caption", caption);
            return titled(block, attributes);
        } catch (IOException | RuntimeException failed) {
            if ("abort".equals(source.globalAttr("on-error"))) {
                throw new IllegalStateException(failed.getMessage(), failed);
            }
            String message = "Failed to generate image: " + failed.getMessage();
            document.log(Asciidoctor.Severity.ERROR, document.location(), message);
            return Nodes.block(parent, "listing", lines(message + "\n" + code), given);
        }
    }

    private static Block titled(Block block, Attrs attributes) {
        String title = attributes.str("title");
        if (title != null) {
            block.setTitle(title);
            block.assignCaption(attributes.str("caption"), "figure");
        }
        return block;
    }

    /** The code, for Mermaid to draw in the page. */
    private static Block client(Source source, String code) {
        String escaped = code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String title = source.attributes().str("title");
        String html = "<div" + (source.attr("id") == null ? "" : " id=\"" + source.attr("id") + "\"")
                + " class=\"imageblock mermaid-diagram" + (source.attributes().str("role") == null
                        ? "" : " " + source.attributes().str("role")) + "\">\n<div class=\"content\">\n"
                + CLIENT_CODE + "\n" + escaped + "\n</pre>\n</div>"
                + (title == null ? "" : "\n<div class=\"title\">" + source.parent().applySubs(title) + "</div>")
                + "\n</div>";
        return Nodes.block(source.parent(), "pass", List.of(html.split("\n", -1)), new Attrs());
    }

    /** The page with what draws, when it has something to draw. */
    private static String withScript(Document document, String output) {
        int body = output.lastIndexOf("\n</body>");
        if (body < 0 || !output.contains(CLIENT_CODE)) {
            return output;
        }
        return output.substring(0, body) + "\n<script type=\"module\">\nimport mermaid from '"
                + document.attr("mermaid-url", "https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.esm.min.mjs")
                + "'\nmermaid.initialize({ startOnLoad: true })\n</script>" + output.substring(body);
    }

    /** An image that a Kroki server draws, when somebody looks at the page. */
    private static Block served(Source source, String server, String code, String format) {
        String encoded = Disk.base64(Disk.deflate(Disk.utf8(code))).replace('+', '-').replace('/', '_');
        Attrs attributes = new Attrs(source.attributes());
        attributes.remove("title");
        attributes.remove("caption");
        attributes.put("target", (server.endsWith("/") ? server : server + "/")
                + (source.type().equals("salt") ? "plantuml" : source.type()) + "/" + format + "/" + encoded);
        if (attributes.str("alt") == null) {
            attributes.put("alt", "Diagram");
        }
        return Nodes.block(source.parent(), "image", List.of(), attributes);
    }

    private static String text(String file) throws IOException {
        if (!Disk.isFile(file)) {
            throw new IOException("No such file or directory - " + file);
        }
        return String.join("\n", lines(Disk.text(file)));
    }

    private static List<String> lines(String text) {
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n")));
        lines.replaceAll(String::stripTrailing);
        return lines;
    }

    private static List<String> subs(Source source) {
        String given = source.attributes().str("subs");
        List<String> subs = given == null ? null : source.parent().resolveBlockSubs(given, "diagram");
        return subs == null ? List.of() : subs;
    }

    private static Block literal(Drawer drawer, Source source, String code, String format) throws IOException {
        source.attributes().remove("target");
        String text = Disk.fromUtf8(drawer.draw(source, code, format));
        return Nodes.block(source.parent(), "literal", lines(text), source.attributes());
    }

    /**
     * @param code the code as it is in the document, which names the image
     * @param prepared the code that is drawn
     */
    private static Block image(Drawer drawer, Source source, String code, String prepared, String format)
            throws IOException {
        Block parent = source.parent();
        Document document = parent.document();
        String checksum = source.checksum(code);
        String content = source.checksum(prepared);
        String name = source.imageName(checksum) + "." + format;
        if (!Disk.present()) {
            return embedded(drawer, source, prepared, format);
        }

        String outDir = document.resolvePath(source.inherited("outdir"), null);
        String given = source.inherited("imagesoutdir");
        String imagesDir = given != null
                ? document.resolvePath(given, null)
                : document.resolvePath(source.inherited("imagesdir"), outDir);
        String cacheDir = source.globalAttr("cachedir") != null
                ? document.resolvePath(source.globalAttr("cachedir"), null)
                : document.resolvePath(".asciidoctor/diagram", outDir);
        String file = parent.normalizeSystemPath(name, imagesDir, "path");
        String record = parent.normalizeSystemPath(name + ".cache", cacheDir, "path");
        boolean caches = !source.globalOption("nocache");
        String drawn = caches && source.globalOption("cache-images")
                ? parent.normalizeSystemPath(name, cacheDir, "path") : file;

        Cache cache = caches && Disk.isFile(record) ? Cache.parse(Disk.text(record)) : null;
        boolean current = cache != null
                && Disk.isFile(drawn)
                && checksum.equals(cache.checksum())
                && content.equals(cache.content())
                && Cache.json(drawer.options(source)).equals(cache.options())
                && (source.file() == null || Disk.modified(source.file()) <= Disk.modified(drawn));
        if (!current) {
            Image image = Image.of(drawer.draw(source, prepared, format), format, !source.globalOption("nooptimise"));
            Disk.write(drawn, image.bytes());
            cache = new Cache(
                    checksum, Cache.json(drawer.options(source)), image.width(), image.height(), content);
            if (caches) {
                Disk.write(record, Disk.utf8(cache.toString()));
            } else {
                Disk.delete(record);
            }
        }
        if (!drawn.equals(file) && (!current || !Disk.isFile(file))) {
            Disk.copy(drawn, file);
        }
        Block block = block(drawer, source, format, cache.width(), cache.height());
        Attrs own = block.attributes();
        boolean absolute = source.documentAttr("data-uri") != null;
        if (format.equals("svg")) {
            String kind = block.option("inline")
                    ? "inline" : block.option("interactive") ? "interactive" : source.globalAttr("svg-type");
            if (kind != null && !kind.equals("static")) {
                if (!kind.equals("inline") && !kind.equals("interactive")) {
                    throw new IOException("Unsupported SVG type: " + kind);
                }
                own.put(kind + "-option", "");
                absolute |= kind.equals("inline");
            }
        }
        own.put("target", absolute ? file : name);
        if (!absolute && source.globalAttr("autoimagesdir") != null) {
            String dir = Disk.relative(file.substring(0, file.lastIndexOf('/')), outDir);
            own.put("imagesdir", dir.isEmpty() ? "." : dir);
        }
        return block;
    }

    /** The drawing within the page, where there are no files. */
    private static Block embedded(Drawer drawer, Source source, String prepared, String format) throws IOException {
        Image image = Image.of(drawer.draw(source, prepared, format), format, !source.globalOption("nooptimise"));
        Block block = block(drawer, source, format, image.width(), image.height());
        block.attributes().put("target", "data:image/" + (format.equals("svg") ? "svg+xml" : format) + ";base64,"
                + Disk.base64(image.bytes()));
        return block;
    }

    /** The block, without where the image is. */
    private static Block block(Drawer drawer, Source source, String format, Double width, Double height) {
        Attrs attributes = source.attributes();
        Matcher scale = attributes.str("scale") == null ? null : NUMBER.matcher(attributes.str("scale"));
        double factor = !drawer.scales() && scale != null && scale.find() ? Double.parseDouble(scale.group(1)) : 1;
        if (source.parent().document().backend().contains("html")) {
            attributes.remove("scale");
            size(attributes, "width", width, factor);
            size(attributes, "height", height, factor);
        }
        Block block = Nodes.block(source.parent(), "image", List.of(), attributes);
        Attrs own = block.attributes();
        if (own.str("alt") == null) {
            String target = own.str("target");
            own.put("alt", target == null ? "Diagram" : stem(target).replace('_', ' ').replace('-', ' '));
        }
        own.put("alt", own.str("alt").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
        String scaled = own.str("scaledwidth");
        if (scaled != null && !scaled.isEmpty() && Character.isDigit(scaled.charAt(scaled.length() - 1))) {
            own.put("scaledwidth", scaled + "%");
        }
        return block;
    }

    private static void size(Attrs attributes, String name, Double pixels, double factor) {
        if (pixels != null && attributes.get(name) == null) {
            attributes.put(name, (int) (pixels * factor));
        }
    }

    private static String stem(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * What is remembered about a drawing, in the JSON that asciidoctor-diagram writes.
     *
     * @param content the checksum of all that is drawn, includes and all, which asciidoctor-diagram does not have
     */
    record Cache(String checksum, String options, Double width, Double height, String content) {

        private static final Pattern FORM = Pattern.compile("\\{\"checksum\":\"([^\"]*)\",\"options\":(\\{[^}]*\\})"
                + "(?:,\"width\":([\\d.]+|null))?(?:,\"height\":([\\d.]+|null))?(?:,\"content\":\"([^\"]*)\")?.*");

        static Cache parse(String json) {
            Matcher m = FORM.matcher(json.strip());
            return m.matches() ? new Cache(m.group(1), m.group(2), number(m.group(3)), number(m.group(4)), m.group(5)) : null;
        }

        private static Double number(String text) {
            return text == null || text.equals("null") ? null : Double.valueOf(text);
        }

        static String json(Map<String, String> options) {
            StringBuilder out = new StringBuilder("{");
            options.forEach((name, value) -> out.append(out.length() > 1 ? "," : "").append('"').append(name)
                    .append("\":").append(value == null || value.equals("true")
                            ? value : '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"'));
            return out.append('}').toString();
        }

        private static String plain(Double number) {
            return number == null ? "null" : number == Math.rint(number) ? String.valueOf(number.longValue()) : number.toString();
        }

        @Override
        public String toString() {
            return "{\"checksum\":\"" + checksum + "\",\"options\":" + options + ",\"width\":" + plain(width)
                    + ",\"height\":" + plain(height) + ",\"content\":\"" + content + "\"}";
        }
    }
}
