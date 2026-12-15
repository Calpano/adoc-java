package com.calpano.adoc.cli;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.asciidoctor.Asciidoctor.Severity;
import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.asg.UnsupportedAsgNodeException;
import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.highlight.TextMateExtension;
import com.calpano.adoc.html.HtmlConverter;
import com.calpano.adoc.html.HtmlSanitizer;
import com.calpano.adoc.html.PassthroughHtml;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.calpano.adoc.parser.IncludeResolver;
import com.calpano.adoc.parser.Processor;
import com.calpano.adoc.portabletext.AdocEdit;
import com.calpano.adoc.portabletext.AdocToPortableText;
import com.calpano.adoc.portabletext.PortableTextToAdoc;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.PortableText;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * The command line.
 *
 * <p>Everything this project does was reachable only from Java or from the TCK harness, which made
 * it hard to look at and impossible to use in a pipeline. What it does are the commands:
 *
 * <pre>
 *   adoc adoc  FILE   re-emit the source            (byte for byte, unless --process)
 *   adoc json  FILE   project to the ASG as JSON
 *   adoc html  FILE   render to HTML
 *   adoc docbook FILE convert to DocBook 5
 *   adoc man   FILE   convert to a man page
 *   adoc portable-text      FILE   convert to Portable Text, as JSON
 *   adoc from-portable-text FILE   convert Portable Text to AsciiDoc
 * </pre>
 *
 * <p>Reading from {@code -} is reading standard input, so it composes. Exit status is 0 when the
 * document came out, 1 when it did not, and 2 when the command line itself was wrong -- the
 * ordinary convention, so a script can tell "this document has no graph" from "you typed it wrong".
 */
public final class Main {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** Separated from {@link #main} so it can be tested without ending the JVM. */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0 || isHelp(args[0])) {
            usage(out);
            return args.length == 0 ? 2 : 0;
        }
        String command = args[0];
        if (!List.of("adoc", "json", "html", "docbook", "man", "portable-text", "from-portable-text").contains(command)) {
            err.println("unknown command: " + command);
            usage(err);
            return 2;
        }

        Options options;
        try {
            options = Options.of(args);
        } catch (IllegalArgumentException wrong) {
            err.println(wrong.getMessage());
            return 2;
        }
        if (options.file == null) {
            err.println("nothing to read: give a file, or - for standard input");
            return 2;
        }

        boolean portableText = command.endsWith("portable-text");
        boolean other = portableText || List.of("docbook", "man").contains(command);
        if (options.stored != null && !command.equals("portable-text")) {
            err.println("--stored goes with portable-text");
            return 2;
        }
        if ("-".equals(options.file) && "-".equals(options.stored)) {
            err.println("only one of the files can be standard input");
            return 2;
        }
        if (other) {
            if (options.eclipse || options.sanitize) {
                err.println(command + " does not go with --profile eclipse or --sanitize");
                return 2;
            }
            options.backend = portableText ? null : command.equals("man") ? "manpage" : "docbook5";
        }
        boolean asciidoctor = other || "html".equals(command) && !options.eclipse;
        String source;
        try {
            byte[] bytes = "-".equals(options.file)
                    ? System.in.readAllBytes() : Files.readAllBytes(Path.of(options.file));
            source = asciidoctor
                    ? Asciidoctor.decode(bytes)
                    : StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notText) {
            err.println("cannot read " + options.file + ": it is either binary or contains invalid Unicode data");
            return 1;
        } catch (IOException unreadable) {
            err.println("cannot read " + options.file + ": " + unreadable.getMessage());
            return 1;
        }

        if (asciidoctor) {
            return written(options, out, err, switch (command) {
                case "portable-text" -> () -> portableText(source, options, err);
                case "from-portable-text" -> () -> fromPortableText(source, options, err);
                default -> () -> asciidoctor(source, options, err);
            });
        }
        Document parsed = Asciidoc.parse(source, "-".equals(options.file) ? "<stdin>" : options.file);
        // `adoc` writes the document as parsed, because that is the one that round-trips; the
        // others want the resolved one, because a graph and a page are about what it means.
        // With --process it writes the resolved one too, which flattens includes -- the visible
        // part of resolving, since the generator still emits each node's own source text.
        boolean resolve = !"adoc".equals(command) || options.process;
        Document document = parsed;
        Map<String, String> attributes = Map.of();
        if (resolve) {
            Processor.Result result = Processor.run(parsed, processorOptions(options));
            document = result.document();
            attributes = result.attributes();
            result.warnings().forEach(warning -> report(options, Severity.WARN, "warning: " + warning, err));
        }

        try {
            switch (command) {
                case "adoc" -> out.print(AdocWriter.render(document));
                case "json" -> out.println(json(document, options));
                case "html" -> out.print(options.standalone
                        ? HtmlConverter.page(document, htmlOptions(options, attributes))
                        : HtmlConverter.convert(document, htmlOptions(options, attributes)));
                default -> throw new IllegalStateException(command);
            }
        } catch (UnsupportedAsgNodeException refused) {
            // The projection refuses what the schema has no shape for. That is a fact about the
            // document, not a crash, and it deserves a plain sentence rather than a stack trace.
            err.println("cannot project this document: " + refused.getMessage());
            return 1;
        } catch (RuntimeException failed) {
            err.println("failed: " + failed);
            return 1;
        }
        return options.failed ? 1 : 0;
    }

    /** Prints what there is to say about the document, and notes whether it is as bad as that. */
    private static void report(Options options, Severity severity, String message, PrintStream err) {
        if (options.shown != null && severity.compareTo(options.shown) >= 0) {
            err.println(message);
        }
        options.failed |= options.failureLevel != null && severity.compareTo(options.failureLevel) >= 0;
    }

    private static String json(Document document, Options options) {
        var graph = AsgProjection.document(document, options.locations);
        try {
            return options.compact
                    ? JSON.writeValueAsString(graph)
                    : JSON.writerWithDefaultPrettyPrinter().writeValueAsString(graph);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    private static Processor.Options processorOptions(Options options) {
        IncludeResolver resolver =
                options.noIncludes ? IncludeResolver.none() : IncludeResolver.filesystem();
        return new Processor.Options(options.attributes, resolver);
    }

    @FunctionalInterface
    private interface Conversion {
        String convert() throws IOException;
    }

    /** Writes what a conversion gives to where it belongs. */
    private static int written(Options options, PrintStream out, PrintStream err, Conversion conversion) {
        try {
            String text = conversion.convert();
            if (options.output == null) {
                out.print(text.endsWith("\n") ? text : text + "\n");
            } else {
                Files.createDirectories(options.output.toAbsolutePath().getParent());
                Files.writeString(options.output, text);
            }
        } catch (IOException | RuntimeException failed) {
            err.println("failed: " + failed);
            return 1;
        }
        return options.failed ? 1 : 0;
    }

    private static String portableText(String source, Options options, PrintStream err) throws IOException {
        AdocToPortableText.Options reading = AdocToPortableText.Options.defaults()
                .withAsciidoctor(asciidoctorOptions(options, new Extensions(), err))
                .withDegradations(report -> report(options, Severity.WARN, report.message(), err));
        List<Node> nodes;
        if (options.stored == null) {
            nodes = AdocToPortableText.convert(source, reading);
        } else {
            String stored = new String("-".equals(options.stored)
                    ? System.in.readAllBytes() : Files.readAllBytes(Path.of(options.stored)), StandardCharsets.UTF_8);
            nodes = AdocEdit.apply(PortableText.parse(stored), source, AdocEdit.Options.defaults()
                    .withReading(reading)
                    .withReconciliation(report -> {
                        if (!report.matched()) {
                            report(options, Severity.WARN, "all keys are new: what is stored is not read back as it is", err);
                        }
                        report.hiddenLosses().forEach(it ->
                                report(options, Severity.WARN, "gone from what is stored: " + it.message(), err));
                    }));
        }
        return options.compact ? PortableText.write(nodes) : PortableText.writePretty(nodes);
    }

    private static String fromPortableText(String source, Options options, PrintStream err) {
        return PortableTextToAdoc.convert(PortableText.parse(source), PortableTextToAdoc.Options.defaults()
                .withDegradations(report -> report(options, Severity.WARN, report.message(), err)));
    }

    /** What Asciidoctor would print. */
    private static String asciidoctor(String source, Options options, PrintStream err) throws IOException {
        Extensions extensions = new Extensions();
        new TextMateExtension().register(extensions);
        String html = Asciidoctor.convert(source, asciidoctorOptions(options, extensions, err));
        if (options.sanitize) {
            html = options.standalone ? sanitizedPage(html) : HtmlSanitizer.sanitize(html);
        }
        return html;
    }

    /** Asciidoctor's command line trusts the document, and so does this one. */
    private static Asciidoctor.Options asciidoctorOptions(Options options, Extensions extensions, PrintStream err)
            throws IOException {
        Map<String, Object> attributes = new LinkedHashMap<>(options.attributes);
        Path dir = null;
        Instant modified = null;
        if (!"-".equals(options.file)) {
            Path file = Path.of(options.file).toAbsolutePath().normalize();
            String name = file.getFileName().toString();
            int dot = name.lastIndexOf('.');
            dir = file.getParent();
            modified = Files.getLastModifiedTime(file).toInstant();
            attributes.put("docfile", file.toString());
            attributes.put("docdir", dir.toString());
            attributes.put("docname", dot > 0 ? name.substring(0, dot) : name);
            attributes.put("docfilesuffix", dot > 0 ? name.substring(dot) : "");
        }
        if (options.output != null) {
            Path output = options.output.toAbsolutePath().normalize();
            attributes.put("outfile", output.toString());
            attributes.put("outdir", output.getParent().toString());
        }
        for (String name : options.required) {
            ServiceLoader.load(Extensions.Provider.class).stream()
                    .map(ServiceLoader.Provider::get)
                    .filter(provider -> provider.name().equals(name))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("there is no extension called " + name))
                    .register(extensions);
        }
        return Asciidoctor.Options.defaults()
                .withAttributes(attributes)
                .withBaseDir(dir)
                .withModified(modified)
                .withVersion(options.version)
                .withExtensions(extensions)
                .withLog(message -> report(options, message.severity(), "asciidoctor: " + message, err))
                .withStandalone(options.standalone)
                .withBackend(options.backend)
                .withSafe(options.noIncludes || options.sanitize
                        ? Asciidoctor.SafeMode.SECURE
                        : Asciidoctor.SafeMode.UNSAFE);
    }

    /** The page's title and the sanitized inside of its body; nothing else of its head is kept. */
    private static String sanitizedPage(String page) {
        int title = page.indexOf("<title>");
        int titleEnd = page.indexOf("</title>", title);
        int body = page.indexOf('>', page.indexOf("\n<body", titleEnd)) + 1;
        int bodyEnd = page.lastIndexOf("</body>");
        return "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"UTF-8\">\n<title>"
                + HtmlSanitizer.sanitize(page.substring(title + 7, titleEnd)).replaceAll("<[^>]*>", "")
                + "</title>\n</head>\n<body>"
                + HtmlSanitizer.sanitize(page.substring(body, bodyEnd))
                + "</body>\n</html>";
    }

    private static HtmlConverter.Options htmlOptions(
            Options options, Map<String, String> attributes) {
        return new HtmlConverter.Options(
                options.sanitize ? PassthroughHtml.SANITIZED : PassthroughHtml.RAW, attributes);
    }

    private static boolean isHelp(String arg) {
        return List.of("-h", "--help", "help").contains(arg);
    }

    private static void usage(PrintStream to) {
        to.println("""
                adoc — AsciiDoc in, AsciiDoc, JSON, HTML or other formats out

                  adoc adoc FILE    re-emit the source, byte for byte
                  adoc json FILE    project to the ASG as JSON
                  adoc html FILE    render to HTML
                  adoc docbook FILE convert to DocBook 5, as Asciidoctor does
                  adoc man FILE     convert to a man page; with --standalone, to be read by man
                  adoc portable-text FILE
                                    convert to Portable Text, as JSON
                  adoc from-portable-text FILE
                                    convert Portable Text to AsciiDoc

                FILE may be - to read standard input.

                  -a NAME=VALUE   set a document attribute, as -a does in Asciidoctor
                  --process       resolve includes and conditionals before re-emitting, so the
                                  output is one flat document. Attribute references are still
                                  written as they were: the generator emits the source it was
                                  given, and only the graph and the HTML resolve them.
                  --no-includes   refuse every include:: instead of reading it
                  --locations     include source locations in the JSON
                  --compact       JSON on one line
                  --stored FILE   for portable-text: the Portable Text that the AsciiDoc was written
                                  from before it was edited. What is still there keeps its keys.
                  --standalone    a whole HTML page rather than a fragment
                  --profile NAME  for html: asciidoctor, the default, writes what Asciidoctor's main
                                  branch writes, and asciidoctor-2.0 what its latest release does;
                                  asciidoctor-next adds what is agreed on in its issue tracker;
                                  eclipse renders the document the Eclipse specification describes.
                                  The JSON is always the latter's.
                  --sanitize      no scripts in the HTML, whatever the document says: for input you
                                  do not trust. With --profile eclipse, add --no-includes to keep it
                                  from reading files; otherwise that is included.
                  -o FILE         write there instead of to standard output
                  -r NAME         for html: use an extension. asciidoctor-diagram draws plantuml,
                                  salt, graphviz and mermaid blocks and macros; others are found on the
                                  classpath. Not with --sanitize.
                  -q, --quiet     no messages about the document
                  -v, --verbose   all of them, rather than warnings and errors
                  --failure-level LEVEL
                                  exit with status 1 if there is a message this bad, shown or not:
                                  INFO, WARN, ERROR or FATAL, the default

                Exit status: 0 written, 1 the document could not be, 2 the command line was wrong.
                """);
    }

    /** The parsed command line. */
    private static final class Options {
        private String file;
        private boolean process;
        private boolean noIncludes;
        private boolean locations;
        private boolean compact;
        private boolean standalone;
        private boolean sanitize;
        private boolean eclipse;
        private Path output;
        private String stored;
        private String backend;
        private final List<String> required = new ArrayList<>();
        /** The least severe message to show, or {@code null} for none. */
        private Severity shown = Severity.WARN;
        /** The least severe message that makes for a failure, or {@code null} for none. */
        private Severity failureLevel;
        private boolean failed;
        private Asciidoctor.Version version = Asciidoctor.Version.MAIN;
        private final Map<String, String> attributes = new LinkedHashMap<>();

        static Options of(String[] args) {
            Options options = new Options();
            List<String> rest = new ArrayList<>();
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--process" -> options.process = true;
                    case "--no-includes" -> options.noIncludes = true;
                    case "--locations" -> options.locations = true;
                    case "--compact" -> options.compact = true;
                    case "--standalone" -> options.standalone = true;
                    case "--sanitize" -> options.sanitize = true;
                    case "--stored" -> {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("--stored needs a file");
                        }
                        options.stored = args[++i];
                    }
                    case "-o" -> {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-o needs a file");
                        }
                        options.output = Path.of(args[++i]);
                    }
                    case "-r" -> {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-r needs the name of an extension");
                        }
                        options.required.add(args[++i]);
                    }
                    case "-q", "--quiet" -> options.shown = null;
                    case "-v", "--verbose" -> options.shown = Severity.DEBUG;
                    case "--failure-level" -> {
                        String level = i + 1 < args.length ? args[++i].toUpperCase(Locale.ROOT) : "";
                        options.failureLevel = switch (level) {
                            case "INFO" -> Severity.INFO;
                            case "WARN", "WARNING" -> Severity.WARN;
                            case "ERROR" -> Severity.ERROR;
                            case "FATAL" -> null;
                            default -> throw new IllegalArgumentException(
                                    "--failure-level needs INFO, WARN, ERROR or FATAL");
                        };
                    }
                    case "--profile" -> {
                        String name = i + 1 < args.length ? args[++i] : "";
                        if (!List.of("asciidoctor", "asciidoctor-2.0", "asciidoctor-next", "eclipse").contains(name)) {
                            throw new IllegalArgumentException(
                                    "--profile needs asciidoctor, asciidoctor-2.0, asciidoctor-next or eclipse");
                        }
                        options.eclipse = name.equals("eclipse");
                        options.version = switch (name) {
                            case "asciidoctor-2.0" -> Asciidoctor.Version.V2_0;
                            case "asciidoctor-next" -> Asciidoctor.Version.NEXT;
                            default -> Asciidoctor.Version.MAIN;
                        };
                    }
                    case "-a" -> {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("-a needs NAME=VALUE");
                        }
                        options.attribute(args[++i]);
                    }
                    default -> {
                        if (arg.startsWith("-a") && arg.length() > 2) {
                            options.attribute(arg.substring(2));
                        } else if (arg.startsWith("-") && !arg.equals("-")) {
                            throw new IllegalArgumentException("unknown option: " + arg);
                        } else {
                            rest.add(arg);
                        }
                    }
                }
            }
            if (options.sanitize && !options.required.isEmpty()) {
                throw new IllegalArgumentException("-r does not go with --sanitize: an extension may do anything");
            }
            if (rest.size() > 1) {
                throw new IllegalArgumentException("one file at a time, not " + rest.size());
            }
            options.file = rest.isEmpty() ? null : rest.get(0);
            return options;
        }

        /** {@code name=value}, or a bare {@code name} for an attribute that is merely set. */
        private void attribute(String spec) {
            int equals = spec.indexOf('=');
            if (equals < 0) {
                attributes.put(spec, "");
            } else {
                attributes.put(spec.substring(0, equals), spec.substring(equals + 1));
            }
        }
    }
}
