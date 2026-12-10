package com.calpano.adoc.parser;

import com.calpano.adoc.model.AttrList;

import com.calpano.adoc.model.Attachment;
import com.calpano.adoc.model.Author;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.TableStructure;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.DListItem;
import com.calpano.adoc.model.DelimiterKind;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.model.Inline;
import com.calpano.adoc.model.LineIndex;
import com.calpano.adoc.model.ListItem;
import com.calpano.adoc.model.SourceSpan;
import com.calpano.adoc.model.MetaLine;
import com.calpano.adoc.model.XrefTarget;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The processing phase: milestone M6.
 *
 * <p>The ASG is a <em>semantic</em> graph, which is to say the resolved state of a document. The
 * parser deliberately does not resolve anything — it records {@code include::} directives,
 * conditionals, attribute entries and attribute references as nodes, because the generator has to
 * be able to write them back. This pass turns that record into the resolved document the graph
 * describes:
 *
 * <ul>
 *   <li>attribute entries are applied in document order, and {@code {name}} references are
 *       substituted with the value in force at that point;
 *   <li>{@code ifdef} / {@code ifndef} / {@code ifeval} regions are kept or dropped, and the
 *       directives themselves disappear either way;
 *   <li>{@code include::} directives are replaced by the parsed content of their target;
 *   <li>comments, and the attribute entries outside the header, are removed — they are processing
 *       instructions, not content, and the graph has no shape for them;
 *   <li>the author and revision lines set their attributes, unless something else already did;
 *   <li>a cross reference with no link text takes it from the block it points at, and one to a
 *       file that was included points at the included content.
 * </ul>
 *
 * <p><strong>Non-destructive.</strong> The pass returns a new document and never touches the one
 * it was given, which is what keeps the round-trip guarantee intact: generate from the
 * <em>parsed</em> document, project or convert from the processed one. Generating from a processed
 * document is not a supported operation — half its nodes no longer correspond to source.
 *
 * <p>Nodes that came from an included file carry no span, because their offsets index a different
 * buffer than the one the document's locations are measured against. The schema's
 * {@code location.file} is the eventual answer; until then, no location is better than a wrong one.
 */
public final class Processor {

    /** Guards against an include cycle that a stack alone would not catch. */
    private static final int MAX_INCLUDE_DEPTH = 32;

    private static final Pattern IFEVAL =
            Pattern.compile("^\\s*(.+?)\\s*(==|!=|<=|>=|<|>)\\s*(.+?)\\s*$");

    private static final Set<String> CONDITIONALS = Set.of("ifdef", "ifndef", "ifeval");

    /**
     * @param attributes attributes set from outside the document — the API equivalent of
     *     {@code -a name=value}. A document's own header can override them, as in Asciidoctor,
     *     unless the name ends with {@code @}, which this pass does not implement.
     * @param includes where {@code include::} goes looking; {@link IncludeResolver#none()} to
     *     refuse every include
     */
    public record Options(Map<String, String> attributes, IncludeResolver includes) {

        public Options {
            attributes = Map.copyOf(attributes);
        }

        public static Options defaults() {
            return new Options(Map.of(), IncludeResolver.filesystem());
        }

        public Options with(String name, String value) {
            Map<String, String> merged = new LinkedHashMap<>(attributes);
            merged.put(name, value);
            return new Options(merged, includes);
        }

        public Options withIncludes(IncludeResolver resolver) {
            return new Options(attributes, resolver);
        }
    }

    /**
     * @param document the resolved document
     * @param attributes the attributes in force at the end of the document
     * @param warnings what could not be resolved — a missing include, an expression that does not
     *     parse. Never an exception: an unresolvable directive is a defect in the document, not in
     *     the processor, and the rest of the document still has to come out.
     */
    public record Result(Document document, Map<String, String> attributes, List<String> warnings) {

        public Result {
            attributes = Map.copyOf(attributes);
            warnings = List.copyOf(warnings);
        }
    }

    private Processor() {}

    /** The directive a block is, or {@code null} when it is ordinary content. */
    private static String directiveName(Block block) {
        if (!(block instanceof Block.Macro macro)) {
            return null;
        }
        String name = macro.name();
        return CONDITIONALS.contains(name) || "endif".equals(name) || "include".equals(name)
                ? name
                : null;
    }

    /** Resolves with the default options: filesystem includes, no externally set attributes. */
    public static Document process(Document document) {
        return run(document, Options.defaults()).document();
    }

    /** A document's path as Asciidoctor names it in messages: its file name, or {@code <stdin>}. */
    private static String displayPath(String origin) {
        if (origin == null || origin.isBlank() || origin.startsWith("<")) {
            return "<stdin>";
        }
        String name = origin.replace('\\', '/');
        return name.substring(name.lastIndexOf('/') + 1);
    }

    public static Result run(Document document, Options options) {
        Run run = new Run(options);
        run.text = document.source() == null ? null : document.source().text();
        run.path = displayPath(document.source() == null ? null : document.source().origin());
        List<Block> resolved = run.blocks(run.headerAware(document), document.source() == null
                ? null
                : document.source().origin());
        Document out =
                new Document(
                        run.xrefs(resolved),
                        document.trailingGap(),
                        document.finalNewline(),
                        document.source());
        return new Result(out, run.attributes, run.warnings);
    }

    /** The mutable state of one run: the attribute table, the include stack and the warnings. */
    private static final class Run {

        private final Options options;
        private final Map<String, String> attributes = new LinkedHashMap<>();
        private final List<String> warnings = new ArrayList<>();
        private final Deque<String> includeStack = new ArrayDeque<>();
        private Set<Block> headerEntries = Set.of();

        /**
         * How far every heading is shifted, from {@code :leveloffset:} or from an include's own
         * {@code leveloffset=}. Both forms are positional -- the attribute applies to what follows
         * it, and an include's applies to what it brings in -- which is why this is state and not
         * a parameter.
         */
        private int levelOffset;

        /** Whether nothing but header material has come out yet, so a title may still follow. */
        private boolean headerOpen = true;

        /** The directory the current include is in, relative to the outermost document. */
        private String includeDir = "";

        /** What was included whole, as a reference to it would spell it, without the extension. */
        private final Set<String> included = new java.util.HashSet<>();

        Run(Options options) {
            this.options = options;
            this.attributes.putAll(options.attributes());
        }

        /**
         * Remembers which attribute entries belong to the document header, because those are the
         * only ones that survive: the graph reports them as the document's {@code attributes} and
         * measures the header's location across them.
         */
        List<Block> headerAware(Document document) {
            headerEntries = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            headerEntries.addAll(document.headerAttributes());
            return document.blocks();
        }

        /**
         * Whether the last block out is a paragraph whose last line is directly followed, without
         * a blank line, by what comes next. Asciidoctor runs directives on lines before it reads
         * blocks, so a directive never ends a paragraph: what comes out of it, and the lines after
         * it, are lines of that paragraph until one that ends a paragraph.
         */
        private boolean joinable;

        /** The text the blocks being processed were parsed from: the document, or an included file. */
        private String text;

        /** The path of that text as Asciidoctor names it: relative to the document, which is its file name. */
        private String path;

        /** What an include that could not be opened leaves in its place, or {@code null}: set by {@link #enter}. */
        private String replacement;

        List<Block> blocks(List<Block> blocks, String origin) {
            boolean outer = joinable;
            joinable = false;
            try {
                List<Block> out = new ArrayList<>(blocks.size());
                append(blocks, origin, out, false);
                return out;
            } finally {
                joinable = outer;
            }
        }

        /**
         * Processes {@code blocks} onto {@code out}. With {@code continuing}, they come right after
         * a directive, so the first may continue the paragraph before it.
         */
        private void append(List<Block> blocks, String origin, List<Block> out, boolean continuing) {
            int regionEnd = blocks.isEmpty() || blocks.getLast().span() == null ? -1 : blocks.getLast().span().end();
            boolean afterDirective = continuing;
            int i = 0;
            while (i < blocks.size()) {
                Block block = blocks.get(i);
                String directive = directiveName(block);
                boolean adjacent = block.meta().gapBefore().isEmpty();
                if (joinable && adjacent && (directive != null || afterDirective)
                        && startOf(block) >= 0 && regionEnd >= 0 && text != null
                        && out.getLast() instanceof Block.Paragraph) {
                    continueParagraph(out, startOf(block), regionEnd, origin);
                    return;
                }
                if (directive != null && !adjacent) {
                    joinable = false;
                }
                afterDirective = directive != null;
                if (directive != null && CONDITIONALS.contains(directive)) {
                    i = conditional(blocks, i, out, origin);
                    continue;
                }
                if ("endif".equals(directive)) {
                    // An endif with no opener: the document is malformed, and dropping the line is
                    // what every processor does with it.
                    i++;
                    continue;
                }
                if ("include".equals(directive)) {
                    include((Block.Macro) block, out, origin);
                    i++;
                    continue;
                }
                Block resolved = block(block, origin);
                if (resolved == null) {
                    joinable = false;
                } else {
                    out.add(resolved);
                    joinable = resolved instanceof Block.Paragraph;
                }
                i++;
            }
        }

        /** Where a block's lines start, its attribute and title lines included; -1 without source. */
        private static int startOf(Block block) {
            List<MetaLine> meta = block.meta().lines();
            SourceSpan span = meta.isEmpty() ? block.span() : meta.getFirst().span();
            return span == null || span.included() != null ? -1 : span.start();
        }

        /**
         * Reads the lines of {@link #text} from {@code start} on, as Asciidoctor's preprocessor
         * gives them, into the paragraph that is last in {@code out}, up to a line that ends a
         * paragraph. What follows that line, in the included files still open and then in this
         * text up to {@code end}, is parsed again from there and processed as usual.
         */
        private void continueParagraph(List<Block> out, int start, int end, String origin) {
            Block.Paragraph first = (Block.Paragraph) out.removeLast();
            List<String> lines = new ArrayList<>(first.lines());
            Stream stream = new Stream(text, start, end, origin);
            String line;
            while ((line = stream.next()) != null) {
                if (BlockParser.endsParagraph(line)) {
                    stream.pushBack();
                    break;
                }
                lines.add(line);
            }
            Block.Paragraph joined = new Block.Paragraph(first.meta(), lines, List.of(), null);
            List<String> kept = List.of(joined.text().split("\n", -1));
            out.add(new Block.Paragraph(
                    first.meta(),
                    kept,
                    inlines(InlineParser.parseText(joined.rawText(), InlineParser.NO_SOURCE)),
                    null));
            joinable = line == null;
            // What is left of each open file, innermost first, then of this text.
            while (!stream.frames.isEmpty()) {
                Frame frame = stream.frames.pop();
                if (frame.inclusion == null) {
                    remainder(frame, origin, out);
                } else {
                    String outerText = text;
                    text = frame.text;
                    int from = out.size();
                    try {
                        remainder(frame, frame.inclusion.origin(), out);
                    } finally {
                        text = outerText;
                        exit(frame.inclusion);
                    }
                    List<Block> added = out.subList(from, out.size());
                    List<Block> rebased = foreign(new ArrayList<>(added), frame.inclusion.from());
                    added.clear();
                    added.addAll(rebased);
                    if (frame.inclusion.wrapped()) {
                        joinable = false; // the blank line and the :leveloffset: line after the file
                    }
                }
            }
        }

        /** Parses what is left of a frame from where the stream stopped, and processes it onto out. */
        private void remainder(Frame frame, String origin, List<Block> out) {
            if (frame.pos >= frame.end) {
                return;
            }
            int offset = frame.pos;
            Document rest = BlockParser.parseBody(frame.text.substring(offset, frame.end), origin);
            List<Block> shifted = new ArrayList<>();
            for (Block block : rest.blocks()) {
                shifted.add(Spans.map(block, span -> span == null || span.included() != null
                        ? span
                        : new SourceSpan(span.start() + offset, span.end() + offset)));
            }
            append(shifted, origin, out, true);
            if (!rest.trailingGap().isEmpty()) {
                joinable = false;
            }
        }

        /** A text the stream reads lines from: the one being processed, or an included file. */
        private static final class Frame {
            final Inclusion inclusion;
            final String text;
            final int end;
            int pos;
            /** The blank line Asciidoctor puts after {@code :leveloffset:}, still to come. */
            boolean pendingBlank;

            Frame(Inclusion inclusion, String text, int pos, int end) {
                this.inclusion = inclusion;
                this.text = text;
                this.pos = pos;
                this.end = end;
            }
        }

        /**
         * Lines as Asciidoctor's preprocessor gives them: conditionals kept or dropped, includes
         * replaced by their lines, so that no directive line comes out.
         */
        private final class Stream {
            final Deque<Frame> frames = new ArrayDeque<>();
            private int depth;
            private final String origin;
            private Frame lastFrame;
            private int lastStart;

            Stream(String text, int start, int end, String origin) {
                this.origin = origin;
                frames.push(new Frame(null, text, start, end));
            }

            /** The line {@link #next} gave goes back: it is read as a block of its own. */
            void pushBack() {
                lastFrame.pos = lastStart;
            }

            String next() {
                while (true) {
                    Frame frame = frames.peek();
                    if (frame.pendingBlank) {
                        frame.pendingBlank = false;
                        lastFrame = frame;
                        lastStart = frame.pos;
                        return "";
                    }
                    if (frame.pos >= frame.end) {
                        if (frame.inclusion == null) {
                            return null;
                        }
                        frames.pop();
                        exit(frame.inclusion);
                        continue;
                    }
                    int start = frame.pos;
                    String line = line(frame);
                    Matcher macro = Syntax.BLOCK_MACRO.matcher(line);
                    String name = macro.matches() ? macro.group(1) : null;
                    if (name != null && CONDITIONALS.contains(name)) {
                        Block.Macro directive = new Block.Macro(
                                BlockMeta.NONE, line, name, macro.group(2), AttrList.parse(macro.group(3)), null);
                        boolean keep = evaluate(directive);
                        String body = singleLineContent(directive);
                        if (body != null) {
                            if (keep) {
                                lastFrame = frame;
                                lastStart = start;
                                return substitute(body);
                            }
                        } else if (keep) {
                            depth++;
                        } else {
                            skip(frame);
                        }
                        continue;
                    }
                    if ("endif".equals(name)) {
                        depth = Math.max(0, depth - 1);
                        continue;
                    }
                    if ("include".equals(name)) {
                        Block.Macro directive = new Block.Macro(
                                BlockMeta.NONE, line, name, macro.group(2), AttrList.parse(macro.group(3)), null);
                        Inclusion inclusion =
                                enter(directive, frame.inclusion == null ? origin : frame.inclusion.origin(), true);
                        if (inclusion == null) {
                            if (replacement == null) {
                                continue;
                            }
                            lastFrame = frame;
                            lastStart = start;
                            return replacement;
                        }
                        Frame opened = new Frame(inclusion, inclusion.selected(), 0, inclusion.selected().length());
                        frames.push(opened);
                        if (inclusion.wrapped()) {
                            opened.pendingBlank = true;
                            lastFrame = frame;
                            lastStart = start;
                            return inclusion.levelOffsetLine();
                        }
                        continue;
                    }
                    lastFrame = frame;
                    lastStart = start;
                    return line;
                }
            }

            private static String line(Frame frame) {
                int newline = frame.text.indexOf('\n', frame.pos);
                int lineEnd = newline < 0 || newline >= frame.end ? frame.end : newline;
                String line = frame.text.substring(frame.pos, lineEnd);
                frame.pos = Math.min(lineEnd + 1, frame.end);
                return line;
            }

            /** Skips the lines of a dropped conditional, up to and with its endif. */
            private static void skip(Frame frame) {
                int nesting = 0;
                while (frame.pos < frame.end) {
                    Matcher macro = Syntax.BLOCK_MACRO.matcher(line(frame));
                    if (!macro.matches()) {
                        continue;
                    }
                    if (CONDITIONALS.contains(macro.group(1)) && macro.group(3).isEmpty()) {
                        nesting++;
                    } else if ("endif".equals(macro.group(1)) && nesting-- == 0) {
                        return;
                    }
                }
            }
        }

        /**
         * Handles one conditional at {@code start}, appending what survives, and returns the index
         * to continue from.
         */
        private int conditional(List<Block> blocks, int start, List<Block> out, String origin) {
            Block.Macro directive = (Block.Macro) blocks.get(start);
            boolean keep = evaluate(directive);
            String body = singleLineContent(directive);

            if (body != null) {
                // Single-line form: the content is inside the brackets and there is no endif.
                // What comes out of the brackets is ordinary content and has to be processed like
                // any other: `ifndef::imagesdir[:imagesdir: .]` declares an attribute, and passing
                // it straight to the output would leave an attribute entry in the graph that the
                // processing phase is supposed to have applied and removed.
                if (keep) {
                    // A line of text in the brackets is a line of the paragraph around it, too.
                    append(foreign(BlockParser.parseBody(substitute(body) + "\n", "<memory>").blocks()), origin, out, false);
                }
                return start + 1;
            }

            int end = matchingEndif(blocks, start);
            List<Block> enclosed = blocks.subList(start + 1, Math.min(end, blocks.size()));
            // A dropped region contributes nothing at all -- not even its attribute entries.
            // "The lines are skipped" is what the specification says, and it means the lines.
            if (keep) {
                append(enclosed, origin, out, false);
                if (end < blocks.size() && !blocks.get(end).meta().gapBefore().isEmpty()) {
                    joinable = false; // a blank line before the endif ends the paragraph
                }
            }
            return Math.min(end + 1, blocks.size());
        }

        /** The index of the {@code endif} closing the conditional at {@code start}. */
        private int matchingEndif(List<Block> blocks, int start) {
            int depth = 0;
            for (int i = start; i < blocks.size(); i++) {
                String name = directiveName(blocks.get(i));
                if (name == null) {
                    continue;
                }
                if (CONDITIONALS.contains(name) && isBlockForm(blocks.get(i))) {
                    depth++;
                } else if ("endif".equals(name)) {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
            }
            warnings.add("unterminated conditional: " + ((Block.Macro) blocks.get(start)).raw());
            return blocks.size();
        }

        private static boolean isBlockForm(Block block) {
            return singleLineContent(block) == null;
        }

        /**
         * The content of a single-line conditional, or {@code null} when the directive opens a
         * region that an {@code endif} has to close.
         *
         * <p>{@code ifeval} has no single-line form at all — its brackets hold the expression, not
         * content — which is stated in the specification and is easy to get wrong, because it
         * looks exactly like the form that does.
         */
        private static String singleLineContent(Block block) {
            if (!(block instanceof Block.Macro macro) || "ifeval".equals(macro.name())) {
                return null;
            }
            String body = macro.attrs() == null ? "" : macro.attrs().raw();
            return body.isEmpty() ? null : body;
        }

        private boolean evaluate(Block.Macro directive) {
            String condition = substitute(directive.target());
            return switch (directive.name()) {
                case "ifdef" -> attributesMatch(condition);
                case "ifndef" -> !attributesMatch(condition);
                case "ifeval" -> ifeval(directive);
                default -> true;
            };
        }

        /** {@code a,b} is "any of", {@code a+b} is "all of"; the two may not be mixed. */
        private boolean attributesMatch(String condition) {
            if (condition.isEmpty()) {
                return false;
            }
            if (condition.indexOf(',') >= 0) {
                for (String name : condition.split(",")) {
                    if (attributes.containsKey(name.strip())) {
                        return true;
                    }
                }
                return false;
            }
            for (String name : condition.split("\\+")) {
                if (!attributes.containsKey(name.strip())) {
                    return false;
                }
            }
            return true;
        }

        private boolean ifeval(Block.Macro directive) {
            String expression = substitute(directive.attrs() == null ? "" : directive.attrs().raw());
            Matcher matcher = IFEVAL.matcher(expression);
            if (!matcher.matches()) {
                warnings.add("cannot evaluate: ifeval::[" + expression + "]");
                return false;
            }
            String left = unquote(matcher.group(1));
            String right = unquote(matcher.group(3));
            String operator = matcher.group(2);
            Double leftNumber = number(left);
            Double rightNumber = number(right);
            if (leftNumber != null && rightNumber != null) {
                int order = Double.compare(leftNumber, rightNumber);
                return switch (operator) {
                    case "==" -> order == 0;
                    case "!=" -> order != 0;
                    case "<" -> order < 0;
                    case "<=" -> order <= 0;
                    case ">" -> order > 0;
                    default -> order >= 0;
                };
            }
            return switch (operator) {
                case "==" -> left.equals(right);
                case "!=" -> !left.equals(right);
                default -> {
                    warnings.add("cannot order non-numbers: ifeval::[" + expression + "]");
                    yield false;
                }
            };
        }

        private static String unquote(String value) {
            if (value.length() >= 2
                    && (value.startsWith("\"") && value.endsWith("\"")
                            || value.startsWith("'") && value.endsWith("'"))) {
                return value.substring(1, value.length() - 1);
            }
            return value;
        }

        private static Double number(String value) {
            try {
                return Double.valueOf(value);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        /** An include that is open: what it selected, and what to restore when it closes. */
        private record Inclusion(
                String selected,
                String origin,
                SourceSpan.Included from,
                String outerDir,
                String outerPath,
                String levelOffsetLine,
                String outerLevelOffset) {

            /**
             * Whether the include has {@code leveloffset=}: Asciidoctor then reads it as the line
             * {@code :leveloffset: value}, a blank line, its lines, a blank line, and a line that
             * restores the attribute.
             */
            boolean wrapped() {
                return levelOffsetLine != null;
            }
        }

        private void include(Block.Macro directive, List<Block> out, String origin) {
            Inclusion inclusion = enter(directive, origin, false);
            if (inclusion == null) {
                if (replacement != null) {
                    // Asciidoctor puts a line of text where the include was, and it is read as one.
                    out.add(new Block.Paragraph(
                            meta(directive.meta()),
                            List.of(replacement),
                            inlines(InlineParser.parseText(replacement, InlineParser.NO_SOURCE)),
                            null));
                    joinable = true;
                }
                return;
            }
            String outerText = text;
            text = inclusion.selected();
            try {
                // Only a file that starts the document can bring the document's header.
                Document included = headerOpen
                        ? BlockParser.parse(inclusion.selected(), inclusion.origin())
                        : BlockParser.parseBody(inclusion.selected(), inclusion.origin());
                // The offsets stay as parsed, because they are exact in the file they were parsed from.
                List<Block> processed = blocks(included.blocks(), inclusion.origin());
                out.addAll(foreign(processed, inclusion.from()));
                // A paragraph the file ends in goes on with the lines after the include.
                joinable = !inclusion.wrapped()
                        && !processed.isEmpty()
                        && processed.getLast() instanceof Block.Paragraph
                        && included.trailingGap().isEmpty();
            } finally {
                text = outerText;
                exit(inclusion);
            }
        }

        /**
         * Opens an include: resolves it, selects its lines and sets the state it runs in, its
         * level offset, directory and place on the include stack. {@code null} when it cannot be
         * opened, with a warning.
         */
        private Inclusion enter(Block.Macro directive, String origin, boolean asText) {
            replacement = null;
            String target = substitute(directive.target());
            if (includeStack.contains(target) || includeStack.size() >= MAX_INCLUDE_DEPTH) {
                warnings.add("include cycle or nesting limit reached at: " + target);
                return null;
            }
            Optional<IncludeResolver.Included> resolved = options.includes().resolve(target, origin);
            if (resolved.isEmpty()) {
                warnings.add("unresolved include: " + directive.raw());
                var attrs = directive.attrs();
                // Only opts=optional, as Asciidoctor reads it here: the %optional shorthand is not.
                boolean optional = attrs != null && attrs.parts().stream()
                        .anyMatch(part -> part.kind() == AttrList.PartKind.VALUE
                                && ("opts".equals(part.key()) || "options".equals(part.key()))
                                && List.of(substitute(attrs.raw().substring(part.start(), part.end()))
                                                .replace("\"", "").split("[,\\s]+"))
                                        .contains("optional"));
                if (!optional) {
                    replacement = "Unresolved directive in " + path + " - include::" + target + "["
                            + (attrs == null ? "" : attrs.raw()) + "]";
                }
                return null;
            }
            // tag=, tags= and lines= choose part of the file. Ignoring them did not fail -- it
            // included the whole file instead, which is the wrong content with no complaint.
            var attrs = directive.attrs();
            String selected = IncludeSelection.select(
                    resolved.get().text(),
                    attrs == null ? null : substitute(attrs.named().get("lines")),
                    attrs == null ? null : substitute(firstOf(attrs.named().get("tags"), attrs.named().get("tag"))),
                    warnings::add);

            // indent= re-indents before parsing, which is what makes it able to turn an indented
            // run into an ordinary paragraph -- the reason it exists.
            String indent = attrs == null ? null : substitute(attrs.named().get("indent"));
            if (indent != null && !indent.isBlank()) {
                selected = IncludeSelection.reindent(selected, indent, warnings::add);
            }

            // leveloffset= is, in Asciidoctor, an attribute entry line before the file's lines and
            // one after them. Inside a paragraph the first is a line of text and shifts nothing.
            String outerLevelOffset = attributes.get("leveloffset");
            String levelOffsetLine = null;
            if (attrs != null && attrs.named().containsKey("leveloffset") && !selected.isEmpty()) {
                String declared = substitute(attrs.named().get("leveloffset"));
                levelOffsetLine = ":leveloffset: " + declared;
                if (!asText) {
                    setLevelOffset(declared);
                }
            }
            String outerDir = includeDir;
            String outerPath = path;
            String path = relativePath(outerDir, target);
            boolean whole = attrs == null
                    || attrs.named().keySet().stream()
                            .noneMatch(Set.of("lines", "tag", "tags")::contains);
            if (path != null) {
                includeDir = path.substring(0, path.lastIndexOf('/') + 1);
                if (whole) {
                    included.add(XrefTarget.withoutExtension(path));
                }
            }
            this.path = path != null ? path : target;
            includeStack.push(target);
            // The stack is the file property of every location in here: outermost include first,
            // this one last.
            List<String> stack = new ArrayList<>(includeStack);
            java.util.Collections.reverse(stack);
            return new Inclusion(
                    selected,
                    resolved.get().origin(),
                    new SourceSpan.Included(stack, LineIndex.of(selected)),
                    outerDir,
                    outerPath,
                    levelOffsetLine,
                    outerLevelOffset);
        }

        /**
         * Closes an include that {@link #enter} opened. Only {@code leveloffset=} is undone, by the
         * line Asciidoctor adds after the file: a {@code :leveloffset:} entry in the file itself
         * stays in force after it, as it does in Asciidoctor.
         */
        private void exit(Inclusion inclusion) {
            includeStack.pop();
            includeDir = inclusion.outerDir();
            path = inclusion.outerPath();
            if (inclusion.wrapped()) {
                if (inclusion.outerLevelOffset() == null) {
                    attributes.remove("leveloffset");
                    levelOffset = 0;
                } else {
                    setLevelOffset(inclusion.outerLevelOffset());
                }
            }
        }

        /** Sets {@code leveloffset} as Asciidoctor does: relative values are stored resolved. */
        private void setLevelOffset(String value) {
            levelOffset = offset(value, levelOffset);
            attributes.put("leveloffset", String.valueOf(levelOffset));
        }

        /** An include target seen from the outermost document, or {@code null} if it is no path. */
        private static String relativePath(String dir, String target) {
            try {
                return Path.of(dir).resolve(target).normalize().toString().replace('\\', '/');
            } catch (InvalidPathException notAPath) {
                return null;
            }
        }

        /** {@code tags} if it was given, else {@code tag}; Asciidoctor accepts either spelling. */
        private static String firstOf(String first, String second) {
            return first != null ? first : second;
        }

        /**
         * Re-bases blocks that came from another buffer onto the file they came from.
         *
         * <p>Their offsets are meaningless in the including document and exact in the included
         * one, which is what {@code location[].file} is for: the boundary carries the include
         * stack, outermost first. With no origin to name -- a conditional's inlined body, say --
         * the spans are dropped instead, because a location measured against the wrong buffer is
         * worse than none.
         */
        private List<Block> foreign(List<Block> blocks) {
            return foreign(blocks, null);
        }

        private List<Block> foreign(List<Block> blocks, SourceSpan.Included origin) {
            List<Block> out = new ArrayList<>(blocks.size());
            for (Block block : blocks) {
                out.add(Spans.rebase(block, origin));
            }
            return out;
        }

        /** One ordinary block: {@code null} when the processing phase removes it. */
        private Block block(Block block, String origin) {
            switch (block) {
                case Block.AttributeEntry entry -> {
                    apply(entry);
                    return headerEntries.contains(entry) ? entry : null;
                }
                case Block.LineComment ignored -> {
                    return null;
                }
                case Block.Delimited delimited when delimited.kind() == DelimiterKind.COMMENT -> {
                    return null;
                }
                default -> headerOpen = false;
            }
            return switch (block) {
                case Block.Paragraph paragraph -> {
                    // Comment lines go, as LineComment blocks do; Asciidoctor never shows them.
                    List<String> lines = List.of(paragraph.text().split("\n", -1));
                    Block.Paragraph kept = lines.size() == paragraph.lines().size()
                            ? paragraph
                            : new Block.Paragraph(paragraph.meta(), lines, paragraph.inlines(), paragraph.span());
                    yield kept.withInlines(inlines(paragraph.inlines())).withMeta(meta(paragraph.meta()));
                }
                case Block.Heading heading -> {
                    Block.Heading resolved =
                            heading.withTitle(inlines(heading.title())).withMeta(meta(heading.meta()));
                    yield levelOffset == 0 || heading.isDiscrete()
                            ? resolved
                            : resolved.withLevel(heading.level() + levelOffset);
                }
                case Block.Delimited delimited ->
                        delimited
                                .withBlocks(blocks(delimited.blocks(), origin))
                                .withTable(table(delimited.table(), origin))
                                .withMeta(meta(delimited.meta()));
                case Block.ListBlock list ->
                        list.withItems(list.items().stream().map(item -> item(item, origin)).toList())
                                .withMeta(meta(list.meta()));
                case Block.DList list ->
                        list.withItems(list.items().stream().map(item -> item(item, origin)).toList())
                                .withMeta(meta(list.meta()));
                case Block.AuthorLine line -> {
                    List<Author> authors =
                            line.authors().stream().map(a -> a.map(this::substitute)).toList();
                    HeaderLines.attributes(authors).forEach(attributes::putIfAbsent);
                    yield line.withAuthors(authors);
                }
                case Block.RevisionLine line -> {
                    Block.RevisionLine resolved =
                            new Block.RevisionLine(
                                    line.meta(),
                                    line.raw(),
                                    substitute(line.number()),
                                    substitute(line.date()),
                                    substitute(line.remark()),
                                    line.span());
                    HeaderLines.attributes(resolved).forEach(attributes::putIfAbsent);
                    yield resolved;
                }
                case Block.Macro macro ->
                        new Block.Macro(
                                meta(macro.meta()),
                                macro.raw(),
                                macro.name(),
                                substitute(macro.target()),
                                macro.attrs(),
                                macro.span());
                default -> block;
            };
        }

        private ListItem item(ListItem item, String origin) {
            return item.withPrincipalInlines(inlines(item.principalInlines()))
                    .withAttachments(attachments(item.attachments(), origin));
        }

        private DListItem item(DListItem item, String origin) {
            return item.withInlines(
                            item.termInlines().stream().map(this::inlines).toList(),
                            inlines(item.principalInlines()))
                    .withAttachments(attachments(item.attachments(), origin));
        }

        private List<Attachment> attachments(List<Attachment> attachments, String origin) {
            List<Attachment> out = new ArrayList<>(attachments.size());
            for (Attachment attachment : attachments) {
                Block resolved = block(attachment.block(), origin);
                if (resolved != null) {
                    out.add(attachment.withBlock(resolved));
                }
            }
            return out;
        }

        private BlockMeta meta(BlockMeta meta) {
            List<MetaLine> lines = new ArrayList<>(meta.lines().size());
            for (MetaLine line : meta.lines()) {
                lines.add(
                        line instanceof MetaLine.TitleLine title
                                ? title.withInlines(inlines(title.inlines()))
                                : line);
            }
            return new BlockMeta(meta.gapBefore(), lines);
        }

        private void apply(Block.AttributeEntry entry) {
            if (entry.unset()) {
                attributes.remove(entry.name());
                if ("leveloffset".equals(entry.name())) {
                    levelOffset = 0;
                }
                return;
            }
            String value = substitute(entry.value());
            if ("leveloffset".equals(entry.name())) {
                setLevelOffset(value);
                return;
            }
            attributes.put(entry.name(), value);
        }

        /**
         * A {@code leveloffset} value against the offset in force: {@code +1} and {@code -1} are
         * relative, a bare number is absolute, and anything else leaves the offset alone.
         */
        private int offset(String value, int current) {
            if (value == null || value.isBlank()) {
                return 0;
            }
            String text = value.strip();
            boolean relative = text.startsWith("+") || text.startsWith("-");
            try {
                int number = Integer.parseInt(relative ? text.substring(1) : text);
                if (text.startsWith("-")) {
                    number = -number;
                }
                return relative ? current + number : number;
            } catch (NumberFormatException notANumber) {
                warnings.add("leveloffset is not a number: " + value);
                return current;
            }
        }

        /**
         * Substitutes attribute references in inline content.
         *
         * <p>The substituted text keeps the span of the reference it replaces, so a run of text
         * still reports the source range it was written in even though its value now differs from
         * what is there. An undefined reference is left exactly as written, which is
         * {@code attribute-missing=skip}, the default behaviour.
         */
        private List<Inline> inlines(List<Inline> inlines) {
            List<Inline> out = new ArrayList<>(inlines.size());
            for (Inline inline : inlines) {
                switch (inline) {
                    case Inline.AttributeRef ref -> {
                        String value = attributes.get(ref.name());
                        out.add(value == null ? ref : new Inline.Text(value, ref.span()));
                    }
                    case Inline.Span span ->
                            out.add(span.withInlines(inlines(span.inlines())));
                    case Inline.Ref ref ->
                            out.add(
                                    new Inline.Ref(
                                            substitute(ref.target()),
                                            ref.form(),
                                            inlines(ref.inlines()),
                                            ref.span()));
                    default -> out.add(inline);
                }
            }
            return out;
        }

        /** Substitutes {@code {name}} in a plain string: a target, a value, an expression. */
        /**
         * The processing phase reaches inside a table as well.
         *
         * <p>An {@code a|} cell holds a whole document, and everything the phase does to a
         * document it has to do there too: a comment, an attribute entry or an include inside such
         * a cell is a processing instruction like any other. Before this, four real documents
         * projected everywhere except inside a table cell, where an unresolved {@code include::}
         * reached the graph and was refused.
         *
         * <p>Inline text in every other kind of cell gets its attribute references resolved, so
         * {@code {product}} means the same in a cell as in a paragraph.
         */
        private TableStructure table(TableStructure structure, String origin) {
            if (structure == null) {
                return null;
            }
            List<TableStructure.TableRow> rows = new ArrayList<>(structure.rows().size());
            for (TableStructure.TableRow row : structure.rows()) {
                List<TableStructure.TableCell> cells = new ArrayList<>(row.cells().size());
                for (TableStructure.TableCell cell : row.cells()) {
                    cells.add(new TableStructure.TableCell(
                            cell.colspan(),
                            cell.rowspan(),
                            cell.halign(),
                            cell.valign(),
                            cell.style(),
                            cell.isAsciiDoc() ? cell.text() : substitute(cell.text()),
                            cell.isAsciiDoc() ? cell.inlines() : inlines(cell.inlines()),
                            cell.isAsciiDoc() ? blocks(cell.blocks(), origin) : cell.blocks(),
                            cell.span()));
                }
                rows.add(new TableStructure.TableRow(row.variant(), cells, row.span()));
            }
            return new TableStructure(
                    structure.format(), structure.separator(), structure.columns(), rows);
        }

        private String substitute(String text) {
            if (text == null || text.indexOf('{') < 0) {
                return text;
            }
            StringBuilder out = new StringBuilder(text.length());
            int i = 0;
            while (i < text.length()) {
                int open = text.indexOf('{', i);
                int close = open < 0 ? -1 : text.indexOf('}', open + 1);
                if (open < 0 || close < 0) {
                    out.append(text, i, text.length());
                    break;
                }
                out.append(text, i, open);
                String name = text.substring(open + 1, close);
                String value = attributes.get(name);
                out.append(value == null ? text.substring(open, close + 1) : value);
                i = close + 1;
            }
            return out.toString();
        }

        /** Fills in the link text of cross references that did not give one. */
        List<Block> xrefs(List<Block> blocks) {
            Map<String, List<Inline>> targets = new LinkedHashMap<>();
            Xrefs.collect(blocks, targets);
            return targets.isEmpty() && included.isEmpty()
                    ? blocks
                    : new Xrefs(targets, included).resolve(blocks);
        }
    }
}
