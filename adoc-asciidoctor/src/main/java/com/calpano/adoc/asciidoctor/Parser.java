package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code parser.rb}. */
final class Parser {

    private static final Set<String> ADMONITIONS = Set.of("NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION");
    private static final Set<String> PARAGRAPH_STYLES = Set.of(
            "comment", "example", "literal", "listing", "normal", "open", "pass", "quote", "sidebar", "source",
            "verse", "abstract", "partintro");
    private static final Set<String> VERBATIM_STYLES = Set.of("literal", "listing", "source", "verse");
    private static final String SETEXT_CHARS = "=-~^+";
    private static final List<String> NESTABLE = List.of("ulist", "olist", "dlist");
    private static final List<String> ORDERED_STYLES =
            List.of("arabic", "loweralpha", "lowerroman", "upperalpha", "upperroman");
    private static final List<String> AUTHOR_KEYS =
            List.of("author", "authorinitials", "firstname", "middlename", "lastname", "email");
    private static final Map<String, String> HALIGN = Map.of("<", "left", ">", "right", "^", "center");
    private static final Map<String, String> VALIGN = Map.of("<", "top", ">", "bottom", "^", "middle");
    private static final Map<String, String> CELL_STYLES = Map.of(
            "d", "none", "s", "strong", "e", "emphasis", "m", "monospaced", "h", "header", "l", "literal", "a",
            "asciidoc");

    private record Delimited(String context, Set<String> masq, String tip, String terminator) {}

    private static final Map<String, Delimited> DELIMITED = Map.ofEntries(
            delimited("--", "open", "comment", "example", "literal", "listing", "pass", "quote", "sidebar", "source",
                    "verse", "admonition", "abstract", "partintro"),
            delimited("----", "listing", "literal", "source"),
            delimited("....", "literal", "listing", "source"),
            delimited("====", "example", "admonition"),
            delimited("****", "sidebar"),
            delimited("____", "quote", "verse"),
            delimited("++++", "pass", "stem", "latexmath", "asciimath"),
            delimited("|===", "table"),
            delimited(",===", "table"),
            delimited(":===", "table"),
            delimited("!===", "table"),
            delimited("~~~~", "open", "abstract", "partintro"),
            delimited("////", "comment"),
            delimited("```", "fenced_code"));

    /** Stands for a list continuation while the lines of an item are read, to tell it from a plus sign in a block. */
    private static final String CONTINUATION = Reader.PLACEHOLDER + "+";

    private Parser() {}

    private static Map.Entry<String, Delimited> delimited(String tip, String context, String... masq) {
        return Map.entry(tip, new Delimited(context, Set.of(masq), tip, null));
    }

    private record SectionResult(Section section, Attrs attributes) {}

    static void parse(Reader reader, Document document) {
        Attrs attributes = parseDocumentHeader(reader, document);
        while (reader.hasMoreLines()) {
            SectionResult result = nextSection(reader, document, attributes);
            attributes = result.attributes();
            if (result.section() != null) {
                document.assignNumeral(result.section());
                document.blocks.add(result.section());
            }
        }
        document.keepTrailing(attributes);
    }

    // ------------------------------------------------------------------ header

    private static Attrs parseDocumentHeader(Reader reader, Document document) {
        Attrs blockAttrs = new Attrs();
        if (reader.skipBlankLines() != null) {
            parseBlockMetadataLines(reader, document, blockAttrs, false);
        }
        Attrs docAttrs = document.attributes;
        boolean implicitTitle = nextLineIsDoctitle(reader, blockAttrs, docAttrs.get("leveloffset"));
        if (implicitTitle && (blockAttrs.get("title") != null || !document.v20 && blockAttrs.get("style") != null)) {
            docAttrs.put("authorcount", 0);
            return document.finalizeHeader(blockAttrs, false);
        }
        String titleValue = docAttrs.str("doctitle");
        if (!Str.empty(titleValue)) {
            document.setDocTitle(titleValue);
        } else {
            titleValue = null;
        }
        if (implicitTitle) {
            SectionTitle parsed = parseSectionTitle(reader, document, null);
            document.id = parsed.id();
            boolean own = false;
            if (titleValue == null) {
                own = true;
                document.setDocTitle(parsed.title());
                titleValue = Node.subSpecialchars(parsed.title());
                docAttrs.put("doctitle", titleValue);
                if (titleValue.contains("{")) {
                    titleValue = document.subAttributes(titleValue, "skip");
                    docAttrs.put("doctitle", titleValue);
                }
            }
            if (!parsed.atx()) {
                // 2.0 sets the attribute alone, and looks at it once the header is read.
                document.setAttribute("compat-mode", "");
            }
            String separator = blockAttrs.str("separator");
            if (separator != null && !document.attributeLocked("title-separator")) {
                docAttrs.put("title-separator", separator);
            }
            String docId = blockAttrs.str("id");
            if (docId != null) {
                document.id = docId;
            } else {
                docId = document.id;
            }
            for (String name : List.of("role", "reftext")) {
                if (blockAttrs.get(name) != null) {
                    docAttrs.put(name, blockAttrs.get(name));
                }
            }
            blockAttrs.clear();
            document.modified.remove("doctitle");
            parseHeaderMetadata(reader, document);
            if (document.modified.contains("doctitle")) {
                String val = docAttrs.str("doctitle");
                if (Str.empty(val) || val.equals(titleValue)) {
                    docAttrs.put("doctitle", titleValue);
                } else {
                    document.setDocTitle(val);
                }
            } else if (!own) {
                document.modified.add("doctitle");
            }
            if (docId != null) {
                document.register(docId, document);
            }
        } else if (docAttrs.get("author") != null) {
            Attrs authors = processAuthors(docAttrs.str("author"), true, false);
            if (docAttrs.get("authorinitials") != null) {
                authors.remove("authorinitials");
            }
            keepOverrides(authors, document, new Attrs());
            docAttrs.putAll(authors);
        } else if (docAttrs.get("authors") != null) {
            Attrs authors = processAuthors(docAttrs.str("authors"), true, true);
            keepOverrides(authors, document, new Attrs());
            docAttrs.putAll(authors);
        } else {
            docAttrs.put("authorcount", 0);
        }
        if (document.doctype.equals("manpage")) {
            parseManpageHeader(reader, document, blockAttrs);
        }
        return document.finalizeHeader(blockAttrs, true);
    }

    private static void parseManpageHeader(Reader reader, Document document, Attrs blockAttrs) {
        Attrs docAttrs = document.attributes;
        Matcher m = Rx.match(Rx.MANPAGE_TITLE_VOLNUM, docAttrs.str("doctitle"));
        if (m != null) {
            docAttrs.put("manvolnum", m.group(2));
            String title = m.group(1);
            docAttrs.put("mantitle", (title.contains("{") ? document.subAttributes(title, null) : title)
                    .toLowerCase(Locale.ROOT));
        } else {
            document.log.error(reader.cursorAtLine(1), "non-conforming manpage title");
            docAttrs.put("mantitle", docAttrs.str("doctitle", docAttrs.str("docname", "command")));
            docAttrs.put("manvolnum", "1");
        }
        if (docAttrs.get("manname") != null && docAttrs.get("manpurpose") != null) {
            docAttrs.orSet("manname-title", "Name");
            docAttrs.put("mannames", List.of(docAttrs.str("manname")));
            nameOutput(document);
            return;
        }
        reader.skipBlankLines();
        reader.save();
        parseBlockMetadataLines(reader, document, blockAttrs, false);
        Integer level = nextLineSectionLevel(reader, new Attrs());
        Matcher name = null;
        Section section = null;
        if (level != null && level == 1) {
            section = initializeSection(reader, document, new Attrs());
            List<String> lines = reader.readLinesUntil(Reader.Until.blank().skipComments(true), null);
            lines.replaceAll(Str::lstrip);
            name = Rx.match(Rx.MANPAGE_NAME_PURPOSE, String.join(" ", lines));
        }
        if (name == null) {
            reader.restoreSave();
            document.log.error(reader.cursor(), level == null
                    ? "name section expected"
                    : level == 1 ? "non-conforming name section body" : "name section must be at level 1");
            String fallback = docAttrs.str("docname", "command");
            docAttrs.put("manname", fallback);
            docAttrs.put("mannames", List.of(fallback));
            nameOutput(document);
            return;
        }
        reader.discardSave();
        String manname = name.group(1).contains("{") ? document.subAttributes(name.group(1), null) : name.group(1);
        List<String> mannames = new ArrayList<>();
        if (manname.contains(",")) {
            Str.split(manname, ",").forEach(n -> mannames.add(Str.lstrip(n)));
            manname = mannames.getFirst();
        } else {
            mannames.add(manname);
        }
        String purpose = name.group(2).contains("{") ? document.subAttributes(name.group(2), null) : name.group(2);
        docAttrs.orSet("manname-title", section.title());
        if (section.id != null) {
            docAttrs.put("manname-id", section.id);
        }
        docAttrs.put("manname", manname);
        docAttrs.put("mannames", mannames);
        docAttrs.put("manpurpose", purpose);
        nameOutput(document);
    }

    /** A man page is called after what it is about, and its volume. */
    private static void nameOutput(Document document) {
        if (document.backend.equals("manpage")) {
            document.attributes.put("docname", document.attributes.str("manname"));
            document.attributes.put("outfilesuffix", "." + document.attributes.str("manvolnum"));
        }
    }

    private static void parseHeaderMetadata(Reader reader, Document document) {
        Attrs docAttrs = document.attributes;
        processAttributeEntries(reader, document);
        Attrs implicit = new Attrs();
        Attrs derived = new Attrs();
        Integer authorCount = null;
        String implicitAuthor = null;
        String implicitInitials = null;
        String implicitAuthors = null;
        if (reader.hasMoreLines() && !reader.nextLineEmpty()) {
            String authorLine = reader.readLine();
            document.setAuthorLine(authorLine);
            implicit = processAuthors(authorLine, false, true);
            authorCount = (Integer) implicit.remove("authorcount");
            docAttrs.put("authorcount", authorCount);
            if (authorCount > 0) {
                for (Map.Entry<String, Object> entry : implicit.entrySet()) {
                    if (!docAttrs.has(entry.getKey())) {
                        String value = document.applySubs(entry.getValue().toString(), Node.HEADER_SUBS);
                        docAttrs.put(entry.getKey(), value);
                        derived.put(entry.getKey(), value);
                    }
                }
                implicitAuthor = docAttrs.str("author");
                implicitInitials = docAttrs.str("authorinitials");
                implicitAuthors = docAttrs.str("authors");
            }
            implicit.put("authorcount", authorCount);
            processAttributeEntries(reader, document);
            if (reader.hasMoreLines() && !reader.nextLineEmpty()) {
                String line = reader.readLine();
                Matcher m = Rx.match(Rx.REVISION_INFO, line);
                if (m != null) {
                    document.setRevisionLine(line);
                    Attrs revision = new Attrs();
                    if (m.group(1) != null) {
                        revision.put("revnumber", Str.rstrip(m.group(1)));
                    }
                    String component = Str.strip(m.group(2));
                    if (!component.isEmpty()) {
                        if (m.group(1) == null && component.startsWith("v")) {
                            revision.put("revnumber", component.substring(1));
                        } else {
                            revision.put("revdate", component);
                        }
                    }
                    if (m.group(3) != null) {
                        revision.put("revremark", Str.rstrip(m.group(3)));
                    }
                    revision.forEach((key, val) -> {
                        if (!docAttrs.has(key)) {
                            docAttrs.put(key, document.applySubs(val.toString(), Node.HEADER_SUBS));
                        }
                    });
                } else {
                    reader.unshift(line);
                }
            }
            processAttributeEntries(reader, document);
            reader.skipBlankLines();
        }
        Attrs authors;
        if (docAttrs.has("author") && !docAttrs.str("author", "").equals(implicitAuthor)) {
            authors = processAuthors(docAttrs.str("author", ""), true, false);
            if (!java.util.Objects.equals(docAttrs.str("authorinitials"), implicitInitials)) {
                authors.remove("authorinitials");
            }
        } else if (docAttrs.has("authors") && !docAttrs.str("authors", "").equals(implicitAuthors)) {
            authors = processAuthors(docAttrs.str("authors", ""), true, true);
        } else {
            List<String> names = new ArrayList<>();
            boolean explicit = false;
            for (int i = 1; docAttrs.has("author_" + i); i++) {
                String given = docAttrs.str("author_" + i, "");
                if (given.equals(implicit.str("author_" + i))) {
                    names.add(null);
                } else {
                    names.add(given);
                    explicit = true;
                }
            }
            if (explicit) {
                for (int i = 0; i < names.size(); i++) {
                    if (names.get(i) == null) {
                        List<String> parts = new ArrayList<>();
                        for (String key : List.of("firstname_", "middlename_", "lastname_")) {
                            if (implicit.str(key + (i + 1)) != null) {
                                parts.add(implicit.str(key + (i + 1)).replace(' ', '_'));
                            }
                        }
                        names.set(i, String.join(" ", parts));
                    }
                }
                authors = processAuthors(names, true);
            } else {
                authors = new Attrs();
                authors.put("authorcount", 0);
            }
        }
        if (Str.toInt(authors.get("authorcount")) == 0) {
            if (authorCount == null) {
                docAttrs.put("authorcount", 0);
            }
        } else {
            keepOverrides(authors, document, derived);
            docAttrs.putAll(authors);
            if (!docAttrs.has("email") && docAttrs.has("email_1")) {
                docAttrs.put("email", docAttrs.get("email_1"));
            }
        }
    }

    /**
     * Leaves alone what the document says about a part of an author's name.
     *
     * @param derived what it only says because of the author line
     */
    private static void keepOverrides(Attrs authors, Document document, Attrs derived) {
        if (document.next) {
            authors.keySet().removeIf(key -> Rx.matches(Rx.AUTHOR_PART, key)
                    && document.attributes.has(key)
                    && !document.attributes.str(key, "").equals(derived.str(key)));
        }
    }

    private static Attrs processAuthors(String line, boolean namesOnly, boolean multiple) {
        List<String> entries = new ArrayList<>();
        if (multiple && line.contains(";")) {
            entries.addAll(List.of(Rx.AUTHOR_DELIMITER.split(line)));
        } else {
            entries.add(line);
        }
        return processAuthors(entries, namesOnly);
    }

    private static Attrs processAuthors(List<String> entries, boolean namesOnly) {
        Attrs out = new Attrs();
        int index = 0;
        for (String given : entries) {
            if (given.isEmpty()) {
                continue;
            }
            index++;
            String entry = given;
            String suffix = index == 1 ? "" : "_" + index;
            String[] segments = null;
            if (namesOnly) {
                if (entry.contains("<")) {
                    out.put("author" + suffix, entry.replace('_', ' '));
                    entry = Rx.XML_SANITIZE.matcher(entry).replaceAll("");
                }
                String[] parts = Str.lstrip(entry).split("[ \\t\\n\\x0B\\f\\r]+", 3);
                segments = new String[4];
                for (int i = 0; i < parts.length; i++) {
                    segments[i] = parts[i].isEmpty() ? null : parts[i];
                }
                if (segments[2] != null) {
                    segments[2] = Str.squeeze(segments[2], ' ');
                }
                if (segments[0] == null) {
                    segments[0] = "";
                }
            } else {
                Matcher m = Rx.match(Rx.AUTHOR_INFO, entry);
                if (m != null) {
                    segments = new String[] {m.group(1), m.group(2), m.group(3), m.group(4)};
                }
            }
            if (segments != null) {
                String first = segments[0].replace('_', ' ');
                String author = first;
                String initials = Str.firstChar(first);
                out.put("firstname" + suffix, first);
                out.put("authorinitials" + suffix, initials);
                if (segments[1] != null) {
                    String second = segments[1].replace('_', ' ');
                    initials += Str.firstChar(second);
                    author += " " + second;
                    if (segments[2] != null) {
                        String third = segments[2].replace('_', ' ');
                        out.put("middlename" + suffix, second);
                        out.put("lastname" + suffix, third);
                        author += " " + third;
                        initials += Str.firstChar(third);
                    } else {
                        out.put("lastname" + suffix, second);
                    }
                    out.put("authorinitials" + suffix, initials);
                }
                out.orSet("author" + suffix, author);
                if (!namesOnly && segments[3] != null) {
                    out.put("email" + suffix, segments[3]);
                }
            } else {
                String name = Str.strip(Str.squeeze(entry, ' '));
                out.put("firstname" + suffix, name);
                out.put("author" + suffix, name);
                out.put("authorinitials" + suffix, Str.firstChar(name));
            }
            if (index == 1) {
                out.put("authors", out.get("author"));
            } else {
                if (index == 2) {
                    for (String key : AUTHOR_KEYS) {
                        if (out.has(key)) {
                            out.put(key + "_1", out.get(key));
                        }
                    }
                }
                out.put("authors", out.str("authors") + ", " + out.str("author" + suffix));
            }
        }
        out.put("authorcount", index);
        return out;
    }

    // ------------------------------------------------------------------ sections

    private static SectionResult nextSection(Reader reader, Block parent, Attrs given) {
        Attrs attributes = given;
        Document document = parent.document;
        Block preamble = null;
        Block intro = null;
        boolean part = false;
        boolean book = document.doctype.equals("book");
        Block section;
        int currentLevel;
        // The levels a subsection may have: none, when negative any.
        Integer expected;
        Integer alternative = null;
        boolean enterDocument = false;
        if (parent instanceof Document && parent.blocks.isEmpty()) {
            enterDocument = document.header != null
                    || attributes.remove("invalid-header") != null
                    || nextLineSectionLevel(reader, attributes) == null;
        }
        if (enterDocument) {
            boolean hasHeader = document.header != null;
            if (hasHeader || book && !"abstract".equals(attributes.str("1"))) {
                preamble = intro = new Block(parent, "preamble", "compound");
                if (book && parent.hasAttr("preface-title")) {
                    preamble.setTitle(parent.attr("preface-title"));
                }
                parent.blocks.add(preamble);
            }
            section = parent;
            currentLevel = 0;
            expected = parent.attributes.has("fragment") ? -1 : 1;
            alternative = book && expected > 0 ? 0 : null;
        } else {
            Section started = initializeSection(reader, parent, attributes);
            section = started;
            Object title = attributes.get("title");
            attributes = new Attrs();
            if (title != null) {
                attributes.put("title", title);
            }
            currentLevel = started.level;
            part = currentLevel == 0 && book;
            expected = currentLevel == 1 && started.special
                            && !List.of("appendix", "preface", "abstract").contains(started.sectname)
                    ? null
                    : currentLevel + 1;
        }
        reader.skipBlankLines();
        while (reader.hasMoreLines()) {
            parseBlockMetadataLines(reader, document, attributes, false);
            Integer nextLevel = nextLineSectionLevel(reader, attributes);
            if (nextLevel != null) {
                if (document.hasAttr("leveloffset")) {
                    nextLevel = Math.max(0, nextLevel + Str.toInt(document.attr("leveloffset")));
                }
                if (nextLevel > currentLevel || nextLevel == 0 && section == document) {
                    if (nextLevel <= currentLevel) {
                        if (!book) {
                            document.log.error(
                                    reader.cursor(), "level 0 sections can only be used when doctype is book");
                        }
                    } else if (expected == null) {
                        document.log.error(
                                reader.cursor(), ((Section) section).sectname + " sections do not support nested sections");
                    } else if (expected >= 0 && !nextLevel.equals(expected) && !nextLevel.equals(alternative)) {
                        document.log.warn(reader.cursor(), "section title out of sequence: expected "
                                + (alternative == null ? "level " : "levels " + alternative + " or ") + expected
                                + ", got level " + nextLevel);
                    }
                    SectionResult result = nextSection(reader, section, attributes);
                    attributes = result.attributes();
                    section.assignNumeral(result.section());
                    section.blocks.add(result.section());
                } else {
                    break;
                }
            } else {
                Reader.Cursor cursor = reader.cursor();
                Block block = nextBlock(reader, intro != null ? intro : section, attributes, false, false, null);
                if (block != null) {
                    if (part) {
                        if (section.blocks.isEmpty()) {
                            if (!"partintro".equals(block.style)) {
                                if ("open".equals(block.style) && block.context.equals("open")) {
                                    block.style = "partintro";
                                } else {
                                    intro = new Block(section, "open", "compound");
                                    block.parent = intro;
                                    intro.style = "partintro";
                                    section.blocks.add(intro);
                                }
                            } else if (block.contentModel.equals("simple")) {
                                block.contentModel = "compound";
                                block.add(new Block(block, "paragraph", "simple", block.lines, null).withSubs(block.subs));
                                block.lines = List.of();
                                block.subs = List.of();
                            }
                        } else if (section.blocks.size() == 1) {
                            Block first = section.blocks.getFirst();
                            if (first.contentModel.equals("compound")) {
                                if (intro == null) {
                                    document.log.error(cursor, "illegal block content outside of partintro block");
                                }
                            } else {
                                intro = new Block(section, "open", "compound");
                                intro.style = "partintro";
                                block.parent = intro;
                                if ("partintro".equals(first.style)) {
                                    first.context = "paragraph";
                                    first.style = null;
                                }
                                section.blocks.removeFirst();
                                intro.add(first);
                                section.blocks.add(intro);
                            }
                        }
                    }
                    (intro != null ? intro : section).blocks.add(block);
                    attributes.clear();
                }
            }
            if (reader.skipBlankLines() == null) {
                break;
            }
        }
        if (part && (section.blocks.isEmpty() || !section.blocks.getLast().context.equals("section"))) {
            document.log.error(reader.cursor(),
                    "invalid part, must have at least one section (e.g., chapter, appendix, etc.)");
        }
        if (!part && preamble != null) {
            if (preamble.blocks.isEmpty()) {
                document.blocks.removeFirst();
            } else if (!book && document.blocks.size() < 2) {
                document.blocks.removeFirst();
                for (Block child : preamble.blocks) {
                    document.add(child);
                }
                preamble.blocks.clear();
            }
        }
        return new SectionResult(section == parent ? null : (Section) section, new Attrs(attributes));
    }

    private static Section initializeSection(Reader reader, Block parent, Attrs attributes) {
        Document document = parent.document;
        boolean book = document.doctype.equals("book");
        String style = attributes.str("1");
        SectionTitle parsed = parseSectionTitle(reader, document, attributes.str("id"));
        int level = parsed.level();
        String name = "section";
        boolean special = false;
        boolean numbered = false;
        if (style != null) {
            if (style.equals("abstract")) {
                if (book) {
                    name = "chapter";
                    level = 1;
                } else {
                    name = style;
                    special = true;
                    level = level == 0 ? 1 : level;
                }
            } else if (!Rx.matches(Rx.SECTION_LEVEL_STYLE, style)) {
                name = style;
                special = true;
                level = level == 0 ? 1 : level;
                numbered = name.equals("appendix");
            }
        } else if (book) {
            name = level == 0 ? "part" : level > 1 ? "section" : "chapter";
        } else if (document.doctype.equals("manpage") && parsed.title().equalsIgnoreCase("synopsis")) {
            name = "synopsis";
            special = true;
        }
        if (parsed.reftext() != null) {
            attributes.put("reftext", parsed.reftext());
        }
        Section section = new Section(parent, level);
        section.givenLevel = parsed.level();
        section.id = parsed.id();
        section.setTitle(parsed.title());
        section.sectname = name;
        if (special) {
            section.special = true;
            if (numbered) {
                section.numbered = "true";
            } else if ("all".equals(document.attributes.str("sectnums"))) {
                section.numbered = book && level == 1 ? "chapter" : "true";
            }
        } else if (document.attributes.get("sectnums") != null && level > 0) {
            section.numbered = !section.special
                    || parent instanceof Section above && above.numbered != null ? "true" : null;
        } else if (book && level == 0 && document.attributes.get("partnums") != null) {
            section.numbered = "true";
        }
        if (section.id != null) {
            if (section.id.isEmpty() && !document.v20) {
                section.id = null;
            } else if (parsed.title().contains("{")) {
                section.title();
            }
        } else if (document.attributes.has("sectids")) {
            section.id = Section.generateId(section.title(), document);
            section.idGenerated = true;
        }
        if (section.id != null && !document.register(section.id, section)) {
            document.log.warn(reader.cursorAtLine(reader.lineno - (parsed.atx() ? 1 : 2)),
                    "id assigned to section already in use: " + section.id);
        }
        section.attributes.putAll(attributes);
        reader.skipBlankLines();
        return section;
    }

    private static Integer nextLineSectionLevel(Reader reader, Attrs attributes) {
        String style = attributes.str("1");
        if ("discrete".equals(style) || "float".equals(style)) {
            return null;
        }
        List<String> lines = reader.peekLines(2, "comment".equals(style));
        return sectionTitleLevel(lines.isEmpty() ? "" : lines.getFirst(), lines.size() > 1 ? lines.get(1) : null);
    }

    private static boolean nextLineIsDoctitle(Reader reader, Attrs attributes, Object leveloffset) {
        Integer level = nextLineSectionLevel(reader, attributes);
        return level != null && level + Str.toInt(leveloffset) == 0;
    }

    private static Integer sectionTitleLevel(String line1, String line2) {
        Matcher m = atx(line1);
        if (m != null) {
            return m.group(1).length() - 1;
        }
        return Str.empty(line2) ? null : setextLevel(line1, line2);
    }

    private static Matcher atx(String line) {
        return line.startsWith("=") || line.startsWith("#") ? Rx.match(Rx.ATX_TITLE, line) : null;
    }

    private static Integer setextLevel(String line1, String line2) {
        int level = SETEXT_CHARS.indexOf(line2.charAt(0));
        int length1 = line1.codePointCount(0, line1.length());
        return level >= 0 && Str.uniform(line2, line2.charAt(0)) && Rx.matches(Rx.SETEXT_TITLE, line1)
                        && Math.abs(length1 - line2.length()) < 2
                ? level
                : null;
    }

    private record SectionTitle(String id, String reftext, String title, int level, boolean atx) {}

    private static SectionTitle parseSectionTitle(Reader reader, Document document, String given) {
        String id = given;
        String reftext = null;
        String line = reader.readLine();
        Matcher m = atx(line);
        boolean atx = m != null;
        int level;
        String title;
        if (atx) {
            level = m.group(1).length() - 1;
            title = m.group(2);
        } else {
            level = setextLevel(line, reader.peekLine(true));
            title = Rx.match(Rx.SETEXT_TITLE, line).group(1);
        }
        if (id == null && title.endsWith("]]")) {
            Matcher anchor = Rx.match(Rx.INLINE_SECTION_ANCHOR, title);
            if (anchor != null && anchor.group(1) == null) {
                id = anchor.group(2);
                reftext = anchor.group(3);
                title = title.substring(0, title.length() - anchor.group().length());
            }
        }
        if (!atx) {
            reader.shift();
        }
        if (document.hasAttr("leveloffset")) {
            level = Math.max(0, level + Str.toInt(document.attr("leveloffset")));
        }
        return new SectionTitle(id, reftext, title, level, atx);
    }

    // ------------------------------------------------------------------ blocks

    private static boolean startsBlock(String line, boolean v20) {
        return line.startsWith("[") && Rx.matches(Rx.BLOCK_ATTRIBUTE_LINE, line) || delimitedBlock(line, v20) != null;
    }

    private static Delimited delimitedBlock(String line, boolean v20) {
        int length = line.length();
        if (length < 2 || v20 && line.startsWith("~")) {
            return null;
        }
        String tip;
        String body = line;
        if (length == 2) {
            tip = line;
        } else {
            tip = length < 5 ? line : line.substring(0, 4);
            if (tip.startsWith("`")) {
                if (tip.length() == 4) {
                    if (tip.equals("````") || !tip.startsWith("```")) {
                        return null;
                    }
                    tip = "```";
                    body = tip;
                } else if (!tip.equals("```")) {
                    return null;
                }
            } else if (tip.length() == 3) {
                return null;
            }
        }
        Delimited found = DELIMITED.get(tip);
        if (found == null || body.length() != tip.length()
                && !Str.uniform(body.substring(1), tip.charAt(tip.length() - 1))) {
            return null;
        }
        return new Delimited(found.context(), found.masq(), tip, body);
    }

    /**
     * @param parseMetadata whether the attribute lines above the block are still to be read
     * @param textOnly whether only text can follow, because it continues a list item's
     * @param listType the list whose item this is in
     */
    static Block nextBlock(
            Reader reader, Block parent, Attrs attributes, boolean parseMetadata, boolean textOnly, String listType) {
        Integer skipped = reader.skipBlankLines();
        if (skipped == null) {
            return null;
        }
        boolean onlyText = textOnly && skipped == 0;
        Document document = parent.document;
        Attrs docAttrs = document.attributes;
        Extensions extensions = document.extensions;
        if (parseMetadata) {
            while (parseBlockMetadataLine(reader, document, attributes, onlyText)) {
                reader.shift();
                if (reader.skipBlankLines() == null) {
                    return null;
                }
            }
        }
        reader.mark();
        String line = reader.readLine();
        String style = attributes.str("1");
        Block block = null;
        String blockContext = null;
        String cloaked = null;
        String terminator = null;
        Delimited delimited = delimitedBlock(line, document.v20);
        if (delimited != null) {
            blockContext = cloaked = delimited.context();
            terminator = delimited.terminator();
            if (style == null) {
                style = blockContext;
                attributes.put("style", style);
            } else if (!style.equals(blockContext)) {
                if (delimited.masq().contains(style)) {
                    blockContext = style;
                } else if (delimited.masq().contains("admonition") && ADMONITIONS.contains(style)) {
                    blockContext = "admonition";
                } else if (extensions != null && extensions.block(style, blockContext) != null) {
                    blockContext = style;
                } else {
                    document.log.debug(reader.cursorAtMark(), "unknown style for " + blockContext + " block: " + style);
                    style = blockContext;
                }
            }
        } else if (style != null && VERBATIM_STYLES.contains(style)) {
            blockContext = style;
            cloaked = "paragraph";
            reader.unshift(line);
        } else {
            boolean indented = line.startsWith(" ") || line.startsWith("\t");
            String ch0 = Str.firstChar(line);
            if (!onlyText) {
                if (line.startsWith(" ")) {
                    if (Rx.matches(Rx.MARKDOWN_THEMATIC_BREAK, line)) {
                        block = new Block(parent, "thematic_break", "empty");
                    }
                } else if (!indented) {
                    if ("'<-*_".contains(ch0) && Rx.matches(Rx.EXT_LAYOUT_BREAK, line)) {
                        block = new Block(parent, ch0.equals("<") ? "page_break" : "thematic_break", "empty");
                    } else if (line.endsWith("]") && line.contains("::")) {
                        Matcher m;
                        if ((ch0.equals("i") || line.startsWith("video:") || line.startsWith("audio:"))
                                && (m = Rx.match(Rx.BLOCK_MEDIA_MACRO, line)) != null) {
                            block = mediaBlock(m, parent, attributes, style);
                            if (block == null) {
                                attributes.clear();
                                return null;
                            }
                        } else if (line.startsWith("toc:") && (m = Rx.match(Rx.BLOCK_TOC_MACRO, line)) != null) {
                            block = new Block(parent, "toc", "empty");
                            block.parseAttributes(m.group(1), List.of(), attributes, true);
                        } else if ((m = Rx.match(Rx.CUSTOM_BLOCK_MACRO, line)) != null
                                && extensions != null && extensions.blockMacro(m.group(1)) != null) {
                            block = blockMacro(extensions.blockMacro(m.group(1)), m, parent, attributes);
                            if (block == null) {
                                attributes.clear();
                                return null;
                            }
                        } else if (m != null) {
                            document.log.debug(reader.cursorAtMark(), "unknown name for block macro: " + m.group(1));
                        }
                    }
                }
            }
            if (block == null) {
                Matcher m;
                if (!indented && ch0.equals("<") && (m = Rx.match(Rx.CALLOUT_LIST, line)) != null) {
                    reader.unshift(line);
                    block = parseCalloutList(reader, m, parent);
                    attributes.put("style", "arabic");
                } else if (Rx.matches(Rx.UNORDERED_LIST, line)) {
                    reader.unshift(line);
                    if (style == null && parent instanceof Section s && "bibliography".equals(s.sectname)) {
                        style = "bibliography";
                        attributes.put("style", style);
                    }
                    block = parseList(reader, "ulist", parent, style, null);
                } else if (Rx.matches(Rx.ORDERED_LIST, line)) {
                    reader.unshift(line);
                    block = parseList(reader, "olist", parent, style,
                            document.v20 ? null : attributes.remove("start"));
                    if (block.style != null) {
                        attributes.put("style", block.style);
                    }
                } else if ((line.contains("::") || line.contains(";;"))
                        && (m = Rx.match(Rx.DESCRIPTION_LIST, line)) != null) {
                    reader.unshift(line);
                    block = parseDescriptionList(reader, m, parent);
                } else if (("float".equals(style) || "discrete".equals(style))
                        && sectionTitleLevel(line, reader.peekLine()) != null) {
                    reader.unshift(line);
                    SectionTitle title = parseSectionTitle(reader, document, attributes.str("id"));
                    if (title.reftext() != null) {
                        attributes.put("reftext", title.reftext());
                    }
                    block = new Block(parent, "floating_title", "empty");
                    block.setTitle(title.title());
                    attributes.remove("title");
                    block.id = title.id() != null
                            ? title.id()
                            : docAttrs.has("sectids") ? Section.generateId(block.title(), document) : null;
                    block.idGenerated = title.id() == null;
                    block.level = title.level();
                } else if (style != null && !style.equals("normal") && PARAGRAPH_STYLES.contains(style)) {
                    blockContext = style;
                    cloaked = "paragraph";
                    reader.unshift(line);
                } else if (style != null && !style.equals("normal") && ADMONITIONS.contains(style)) {
                    blockContext = "admonition";
                    cloaked = "paragraph";
                    reader.unshift(line);
                } else if (style != null && !style.equals("normal")
                        && extensions != null && extensions.block(style, "paragraph") != null) {
                    blockContext = style;
                    cloaked = "paragraph";
                    reader.unshift(line);
                } else {
                    if (style != null && !style.equals("normal")) {
                        document.log.debug(reader.cursorAtMark(), "unknown style for paragraph: " + style);
                        style = null;
                    }
                    reader.unshift(line);
                    block = paragraph(reader, parent, attributes, style, line, indented, onlyText, skipped == 0 ? listType : null);
                }
            }
        }
        if (block == null) {
            Extensions.Syntax extension = extensions == null ? null : extensions.block(blockContext, cloaked);
            block = extension != null && !blockContext.equals(cloaked)
                    ? extensionBlock(extension, reader, parent, attributes, blockContext, cloaked, terminator)
                    : delimitedOrStyled(reader, parent, attributes, blockContext, cloaked, terminator, style, line);
            if (block == null) {
                attributes.clear();
                return null;
            }
        }
        String title = attributes.str("title");
        if (title != null) {
            attributes.remove("title");
            block.setTitle(title);
            if (Block.CAPTION_ATTRIBUTES.containsKey(block.context)) {
                Object caption = attributes.remove("caption");
                block.assignCaption(caption == null ? null : caption.toString(), block.context);
            }
        }
        block.style = attributes.str("style");
        if (block.id == null) {
            block.id = attributes.str("id");
        }
        if (block.id != null) {
            if (block.title != null && block.title.contains("{")) {
                block.title();
            }
            if (!document.register(block.id, block)) {
                document.log.warn(reader.cursorAtMark(), "id assigned to block already in use: " + block.id);
            }
        }
        block.attributes.putAll(attributes);
        block.commitSubs();
        if (block.subs.contains("callouts") && !catalogCallouts(block.source(), document)) {
            block.subs = new ArrayList<>(block.subs);
            block.subs.remove("callouts");
        }
        return block;
    }

    private static void takeAttributes(Block block, Attrs attributes) {
        Attrs own = new Attrs(block.attributes);
        attributes.clear();
        attributes.putAll(own);
        // A title or id that was set on the block is not to be taken away again.
        if (block.style != null) {
            attributes.orSet("style", block.style);
        }
    }

    private static Block blockMacro(Extensions.Syntax extension, Matcher m, Block parent, Attrs attributes) {
        Document document = parent.document;
        String target = m.group(2);
        if (target.contains("{")) {
            String expanded = parent.subAttributes(target, null);
            if (expanded.isEmpty() && "drop-line".equals(document.attributes.str("attribute-missing", "skip"))
                    && parent.subAttributes(target + " ", "drop-line", true).isEmpty()) {
                return null;
            }
            target = expanded;
        }
        if (extension.contentModel.equals("attributes")) {
            document.parseAttributes(m.group(3), extension.positional, attributes, true);
        } else {
            attributes.put("text", m.group(3) == null ? "" : m.group(3));
        }
        extension.defaults.forEach(attributes::putIfAbsent);
        Block block = ((Extensions.BlockMacroProcessor) extension.processor).process(parent, target, attributes);
        if (block == null || block == parent) {
            return null;
        }
        takeAttributes(block, attributes);
        return block;
    }

    private static Block extensionBlock(
            Extensions.Syntax extension, Reader reader, Block parent, Attrs attributes, String context, String cloaked,
            String terminator) {
        boolean skip = extension.contentModel.equals("skip");
        if (!skip) {
            String[] names = new String[extension.positional.size() + 1];
            for (int i = 1; i < names.length; i++) {
                names[i] = extension.positional.get(i - 1);
            }
            AttributeList.rekey(attributes, names);
            extension.defaults.forEach(attributes::orSet);
            attributes.put("cloaked-context", cloaked);
        }
        Content content = readContent(context, extension.contentModel, terminator, null, parent, reader, attributes);
        if (skip) {
            return null;
        }
        attributes.remove("style");
        Reader inner = content.reader() != null ? content.reader() : new Reader(content.lines(), null, reader.log);
        Block block = ((Extensions.BlockProcessor) extension.processor).process(parent, inner, new Attrs(attributes));
        if (block == null || block == parent) {
            return null;
        }
        takeAttributes(block, attributes);
        if (block.contentModel.equals("compound") && !block.lines.isEmpty()) {
            List<String> lines = new ArrayList<>(block.lines);
            parseBlocks(new Reader(lines, null, reader.log), block);
        } else if (content.model().equals("compound") && content.reader() != null) {
            parseBlocks(content.reader(), block);
        }
        return block;
    }

    private static Block mediaBlock(Matcher m, Block parent, Attrs attributes, String style) {
        Document document = parent.document;
        String context = m.group(1);
        String target = m.group(2);
        Block block = new Block(parent, context, "empty");
        block.parseAttributes(
                m.group(3),
                context.equals("video")
                        ? List.of("poster", "width", "height")
                        : context.equals("audio") ? List.of() : List.of("alt", "width", "height"),
                attributes, true);
        attributes.remove("style");
        if (target.contains("{")) {
            String expanded = block.subAttributes(target, null);
            if (expanded.isEmpty() && "drop-line".equals(document.attributes.str("attribute-missing", "skip"))
                    && block.subAttributes(target + " ", "drop-line", true).isEmpty()) {
                return null;
            }
            target = expanded;
        }
        if (context.equals("image")) {
            block.setImagesdir(attributes);
            if (attributes.get("alt") == null) {
                if (style != null) {
                    attributes.put("alt", style);
                } else {
                    String alt = Str.stem(target, document.v20).replace('_', ' ').replace('-', ' ');
                    attributes.put("default-alt", alt);
                    attributes.put("alt", alt);
                }
            }
            Object scaled = attributes.remove("scaledwidth");
            if (scaled != null && !scaled.toString().isEmpty()) {
                attributes.put("scaledwidth",
                        Rx.matches(Rx.TRAILING_DIGITS, scaled.toString()) ? scaled + "%" : scaled);
            }
            String title = attributes.str("title");
            if (title != null) {
                attributes.remove("title");
                block.setTitle(title);
                Object caption = attributes.remove("caption");
                block.assignCaption(caption == null ? null : caption.toString(), "figure");
            }
        }
        attributes.put("target", target);
        return block;
    }

    private static Block paragraph(
            Reader reader, Block parent, Attrs attributes, String style, String line, boolean indented,
            boolean textOnly, String adjacentList) {
        Document document = parent.document;
        if (indented && style == null) {
            List<String> lines = readParagraphLines(reader, document.v20, adjacentList != null, textOnly);
            adjustIndentation(lines, 0, document.next ? Str.toInt(document.attributes.get("tabsize")) : 0);
            return textOnly || "dlist".equals(adjacentList)
                    ? new Block(parent, "paragraph", "simple", lines, attributes)
                    : new Block(parent, "literal", "verbatim", lines, attributes);
        }
        List<String> lines = readParagraphLines(reader, document.v20, adjacentList != null, true);
        Block block;
        if (textOnly) {
            if (indented && "normal".equals(style)) {
                adjustIndentation(lines, 0, 0);
            }
            block = new Block(parent, "paragraph", "simple", lines, attributes);
            catalogInlineAnchors(String.join("\n", lines), block, document, reader);
            return block;
        }
        Matcher m = line.contains(":") ? Rx.match(Rx.ADMONITION_PARAGRAPH, line) : null;
        if (m != null) {
            lines.set(0, line.substring(m.end()));
            String label = m.group(1).toLowerCase(Locale.ROOT);
            attributes.put("style", m.group(1));
            attributes.put("name", label);
            Object caption = attributes.remove("caption");
            attributes.put("textlabel", caption != null ? caption : document.attributes.get(label + "-caption"));
            block = new Block(parent, "admonition", "simple", lines, attributes);
        } else if (line.startsWith("> ")) {
            lines.replaceAll(l -> l.equals(">") ? "" : l.startsWith("> ") ? l.substring(2) : l);
            String credit = credit(lines);
            attributes.put("style", "quote");
            block = buildBlock("quote", "compound", null, new Reader(lines, null, document.log), parent, reader, attributes);
            attribute(block, credit, attributes);
        } else if (line.startsWith("\"") && lines.size() > 1 && lines.getLast().startsWith("-- ")
                && lines.get(lines.size() - 2).endsWith("\"")) {
            lines.set(0, line.substring(1));
            String credit = credit(lines);
            lines.add(Str.chop(lines.removeLast()));
            attributes.put("style", "quote");
            block = new Block(parent, "quote", "simple", lines, attributes);
            attribute(block, credit, attributes);
        } else {
            if (indented && "normal".equals(style)) {
                adjustIndentation(lines, 0, 0);
            }
            block = new Block(parent, "paragraph", "simple", lines, attributes);
        }
        catalogInlineAnchors(String.join("\n", lines), block, document, reader);
        return block;
    }

    /** Takes the attribution line off a quote. */
    private static String credit(List<String> lines) {
        if (!lines.getLast().startsWith("-- ")) {
            return null;
        }
        String credit = lines.removeLast().substring(3);
        while (!lines.isEmpty() && lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        return credit;
    }

    private static void attribute(Block block, String credit, Attrs attributes) {
        if (credit == null) {
            return;
        }
        String[] parts = block.applySubs(credit).split(", ", 2);
        attributes.put("attribution", parts[0]);
        if (parts.length > 1) {
            attributes.put("citetitle", parts[1]);
        }
    }

    private static void sourceOptions(Attrs attributes, Attrs docAttrs, boolean v20) {
        if (v20 && !attributes.has("linenums")
                && (attributes.get("linenums-option") != null || docAttrs.get("source-linenums-option") != null)) {
            attributes.put("linenums", "");
        }
        if (!v20 && !attributes.has("linenums-option")
                && (attributes.has("linenums") || docAttrs.has("source-linenums-option"))) {
            attributes.put("linenums-option", "");
        }
        if (!attributes.has("indent") && docAttrs.has("source-indent")) {
            attributes.put("indent", docAttrs.get("source-indent"));
        }
    }

    private static Block delimitedOrStyled(
            Reader reader, Block parent, Attrs attributes, String context, String cloaked, String terminator,
            String style, String line) {
        Attrs docAttrs = parent.document.attributes;
        switch (context) {
            case "listing", "source" -> {
                String language = null;
                if (!context.equals("source") && attributes.get("1") == null) {
                    language = attributes.str("2", docAttrs.str("source-language"));
                }
                if (context.equals("source") || language != null) {
                    if (language != null) {
                        attributes.put("style", "source");
                        attributes.put("language", language);
                        AttributeList.rekey(attributes, null, null, "linenums");
                    } else {
                        AttributeList.rekey(attributes, null, "language", "linenums");
                        if (!attributes.has("language") && docAttrs.has("source-language")) {
                            attributes.put("language", docAttrs.get("source-language"));
                        }
                        if (!"listing".equals(cloaked)) {
                            attributes.put("cloaked-context", cloaked);
                        }
                    }
                    sourceOptions(attributes, docAttrs, parent.document.v20);
                }
                return buildBlock("listing", "verbatim", terminator, null, parent, reader, attributes);
            }
            case "fenced_code" -> {
                attributes.put("style", "source");
                String language = null;
                if (line.length() > 3) {
                    language = line.substring(3);
                    int comma = language.indexOf(',');
                    if (comma > 0) {
                        if (comma < line.length() - 4) {
                            attributes.put("linenums", "");
                        }
                        language = Str.strip(language.substring(0, comma));
                    } else if (comma == 0) {
                        if (line.length() > 4) {
                            attributes.put("linenums", "");
                        }
                        language = null;
                    } else {
                        language = Str.lstrip(language);
                    }
                }
                if (!Str.empty(language)) {
                    attributes.put("language", language);
                } else if (docAttrs.has("source-language")) {
                    attributes.put("language", docAttrs.get("source-language"));
                }
                attributes.put("cloaked-context", cloaked);
                sourceOptions(attributes, docAttrs, parent.document.v20);
                return buildBlock("listing", "verbatim", terminator.substring(0, 3), null, parent, reader, attributes);
            }
            case "table" -> {
                Reader.Cursor cursor = reader.cursor();
                Reader tableReader = new Reader(
                        reader.readLinesUntil(
                                Reader.Until.terminator(terminator).skipComments(true).block("table", true), null),
                        cursor,
                        reader.log);
                if (!terminator.startsWith("|") && !terminator.startsWith("!")) {
                    attributes.orSet("format", terminator.startsWith(",") ? "csv" : "dsv");
                }
                return parseTable(tableReader, parent, attributes);
            }
            case "admonition" -> {
                String name = style.toLowerCase(Locale.ROOT);
                attributes.put("name", name);
                Object caption = attributes.remove("caption");
                attributes.put("textlabel", caption != null ? caption : docAttrs.get(name + "-caption"));
                return buildBlock(context, "compound", terminator, null, parent, reader, attributes);
            }
            case "open", "abstract", "partintro" -> {
                return buildBlock("open", "compound", terminator, null, parent, reader, attributes);
            }
            case "literal" -> {
                return buildBlock(context, "verbatim", terminator, null, parent, reader, attributes);
            }
            case "example" -> {
                if (attributes.get("collapsible-option") != null) {
                    attributes.put("caption", "");
                }
                return buildBlock(context, "compound", terminator, null, parent, reader, attributes);
            }
            case "quote", "verse" -> {
                AttributeList.rekey(attributes, null, "attribution", "citetitle");
                return buildBlock(context, context.equals("verse") ? "verbatim" : "compound", terminator, null, parent,
                        reader, attributes);
            }
            case "stem", "latexmath", "asciimath" -> {
                if (context.equals("stem")) {
                    attributes.put("style", Document.stemType(attributes.str("2", docAttrs.str("stem"))));
                }
                return buildBlock("stem", "raw", terminator, null, parent, reader, attributes);
            }
            case "pass" -> {
                return buildBlock(context, "raw", terminator, null, parent, reader, attributes);
            }
            case "comment" -> {
                buildBlock(context, "skip", terminator, null, parent, reader, attributes);
                return null;
            }
            default -> { // sidebar
                return buildBlock(context, "compound", terminator, null, parent, reader, attributes);
            }
        }
    }

    private static List<String> readParagraphLines(
            Reader reader, boolean v20, boolean breakAtList, boolean skipComments) {
        Predicate<String> breakOn = breakAtList
                ? l -> startsBlock(l, v20) || Rx.matches(Rx.ANY_LIST, l)
                : l -> startsBlock(l, v20);
        return reader.readLinesUntil(
                Reader.Until.blank().continuation().preserveLast().skipComments(skipComments), breakOn);
    }

    /** @param inner the reader to take the content from, when it is not in {@code reader} */
    private static Block buildBlock(
            String context, String contentModel, String terminator, Reader inner, Block parent, Reader reader,
            Attrs attributes) {
        Content content = readContent(context, contentModel, terminator, inner, parent, reader, attributes);
        if (contentModel.equals("skip")) {
            return null;
        }
        Block block = new Block(parent, context, content.model(), content.lines(), attributes);
        if (content.model().equals("compound")) {
            parseBlocks(content.reader(), block);
        }
        return block;
    }

    /** The content of a block: its lines, or a reader for those of a compound one. */
    private record Content(String model, List<String> lines, Reader reader) {}

    private static Content readContent(
            String context, String contentModel, String terminator, Reader inner, Block parent, Reader reader,
            Attrs attributes) {
        String model = contentModel;
        boolean skip = model.equals("skip");
        String parseAs = skip || model.equals("raw") ? "simple" : model;
        List<String> lines = null;
        Reader blockReader = inner;
        if (inner == null) {
            if (terminator == null) {
                if (parseAs.equals("verbatim")) {
                    lines = reader.readLinesUntil(Reader.Until.blank().continuation(), null);
                } else {
                    model = model.equals("compound") ? "simple" : model;
                    Reader.Until until = Reader.Until.blank().continuation().preserveLast().skipComments(true)
                            .skipProcessing(skip);
                    boolean v20 = parent.document.v20;
                    lines = reader.readLinesUntil(until, l -> startsBlock(l, v20));
                }
            } else {
                Reader.Cursor cursor = reader.cursor();
                lines = reader.readLinesUntil(
                        Reader.Until.terminator(terminator).skipProcessing(skip).block(context, true), null);
                if (parseAs.equals("compound")) {
                    blockReader = new Reader(lines, cursor, reader.log);
                    lines = null;
                }
            }
        }
        if (model.equals("verbatim")) {
            int tabSize = Str.toInt(attributes.get("tabsize") != null
                    ? attributes.get("tabsize") : parent.document.attributes.get("tabsize"));
            if (attributes.get("indent") != null) {
                adjustIndentation(lines, Str.toInt(attributes.get("indent")), tabSize);
            } else if (tabSize > 0) {
                adjustIndentation(lines, -1, tabSize);
            }
        }
        return new Content(model, lines, blockReader);
    }

    static void parseBlocks(Reader reader, Block parent) {
        while (true) {
            Attrs attributes = new Attrs();
            Block block = nextBlock(reader, parent, attributes, true, false, null);
            if (block != null) {
                parent.blocks.add(block);
                continue;
            }
            parent.keepTrailing(attributes);
            if (!reader.hasMoreLines()) {
                return;
            }
        }
    }

    // ------------------------------------------------------------------ anchors and callouts

    private static boolean catalogCallouts(String text, Document document) {
        if (!text.contains("<")) {
            return false;
        }
        boolean found = false;
        int autonum = 0;
        Matcher m = Rx.CALLOUT_SCAN.matcher(text);
        while (m.find()) {
            if (!m.group().startsWith("\\")) {
                document.catalog.callouts.register(m.group(2).equals(".") ? String.valueOf(++autonum) : m.group(2));
            }
            found = true;
        }
        return found;
    }

    private static Inline anchor(Node node, String id, String reftext, String type) {
        Inline inline = new Inline(node, "anchor", reftext, type);
        inline.id = id;
        return inline;
    }

    static void catalogInlineAnchor(String id, String given, Node node, Reader.Cursor at) {
        String reftext = given != null && node.document.next ? given.replace("\\]", "]") : given;
        reftext = reftext != null && reftext.contains("{") ? node.document.subAttributes(reftext, null) : reftext;
        if (!node.document.register(id, anchor(node, id, reftext, "ref"))) {
            node.document.log.warn(at, "id assigned to anchor already in use: " + id);
        }
    }

    private static void catalogInlineAnchors(String text, Block block, Document document, Reader reader) {
        if (!text.contains("[[") && !text.contains("or:")) {
            return;
        }
        Matcher m = (document.next ? Rx.INLINE_ANCHOR_SCAN_NEXT : Rx.INLINE_ANCHOR_SCAN).matcher(text);
        while (m.find()) {
            String id = m.group(1);
            String reftext;
            boolean bracket = false;
            if (id != null) {
                reftext = m.group(2);
                if (reftext != null && document.next) {
                    reftext = reftext.replace("\\]", "]");
                }
                // Their code tests the substituted text here and keeps the original.
                if (reftext != null && reftext.contains("{")) {
                    reftext = document.subAttributes(reftext, null);
                    if (reftext.isEmpty()) {
                        continue;
                    }
                }
            } else {
                id = m.group(3);
                reftext = m.group(4);
                if (reftext != null) {
                    bracket = reftext.contains("]");
                    reftext = reftext.replace("\\]", "]");
                    if (reftext.contains("{")) {
                        reftext = document.subAttributes(reftext, null);
                        reftext = !bracket && reftext.isEmpty() ? null : reftext;
                    }
                }
            }
            if (!document.register(id, anchor(block, id, reftext, "ref"))) {
                // Unescaping a bracket makes Ruby forget where the anchor was.
                int offset = bracket && !document.next ? 0 : Str.count(text.substring(0, m.start()), '\n') + (m.group().startsWith("\n") ? 1 : 0);
                document.log.warn(
                        reader.cursorAtMark().advance(offset), "id assigned to anchor already in use: " + id);
            }
        }
    }

    // ------------------------------------------------------------------ lists

    private static ListBlock parseList(Reader reader, String type, Block parent, String style, Object start) {
        ListBlock list = new ListBlock(parent, type);
        if (start != null && Str.toInt(start) != 1) {
            list.attributes.put("start", Str.toInt(start));
        }
        while (reader.hasMoreLines()) {
            Matcher m = Rx.match(Rx.LISTS.get(type), reader.peekLine());
            if (m == null) {
                break;
            }
            list.items.add(parseListItem(reader, list, m, m.group(1), null, style).item());
            if (reader.skipBlankLines() == null) {
                break;
            }
        }
        return list;
    }

    private static ListBlock parseDescriptionList(Reader reader, Matcher first, Block parent) {
        ListBlock list = new ListBlock(parent, "dlist");
        Pattern sibling = Rx.DESCRIPTION_LIST_SIBLING.get(first.group(2));
        ListBlock.Pair current = null;
        Matcher m = first;
        while (m != null) {
            ItemResult result = parseListItem(reader, list, m, null, sibling, null);
            if (current == null || current.description != null) {
                current = new ListBlock.Pair();
                list.pairs.add(current);
            }
            current.terms.add(result.term());
            current.description = result.item();
            m = reader.hasMoreLines() ? Rx.match(sibling, reader.peekLine()) : null;
        }
        return list;
    }

    private static ListBlock parseCalloutList(Reader reader, Matcher first, Block parent) {
        ListBlock list = new ListBlock(parent, "colist");
        Log log = parent.document.log;
        Reader.Cursor mark = reader.mark();
        int autonum = 0;
        int next = 1;
        Matcher m = first;
        while (m != null) {
            String num = m.group(1).equals(".") ? String.valueOf(++autonum) : m.group(1);
            if (!num.equals(String.valueOf(next))) {
                log.warn(reader.cursorAtMark(), "callout list item index: expected " + next + ", got " + num);
            }
            next++;
            list.items.add(parseListItem(reader, list, m, "<1>", null, null).item());
            String coids = parent.document.catalog.callouts.ids(list.items.size());
            if (coids.isEmpty()) {
                log.warn(reader.cursorAtMark(), "no callout found for <" + list.items.size() + ">");
            } else {
                list.items.getLast().attributes.put("coids", coids);
            }
            m = Rx.match(Rx.CALLOUT_LIST, reader.peekLine());
            if (m != null) {
                reader.mark();
            }
        }
        if (!parent.document.v20) {
            reader.restoreMark(mark);
        }
        parent.document.catalog.callouts.nextList();
        return list;
    }

    private record ItemResult(ListBlock.Item term, ListBlock.Item item) {}

    private static ItemResult parseListItem(
            Reader reader, ListBlock list, Matcher m, String givenMarker, Pattern sibling, String style) {
        String type = list.context;
        boolean dlist = type.equals("dlist");
        boolean hasText;
        ListBlock.Item term = null;
        ListBlock.Item item;
        String marker = givenMarker;
        if (dlist) {
            String text = m.group(1);
            term = new ListBlock.Item(list, text);
            Matcher anchor = Rx.leadingAnchor(text, list.document);
            if (anchor != null) {
                catalogInlineAnchor(anchor.group(1),
                        anchor.group(2) != null ? anchor.group(2) : Str.lstrip(text.substring(anchor.end())), term,
                        reader.cursor());
            }
            hasText = m.group(3) != null;
            item = new ListBlock.Item(list, m.group(3));
        } else {
            hasText = true;
            String text = m.group(2);
            item = new ListBlock.Item(list, text);
            if (type.equals("ulist")) {
                item.marker = marker;
                if (text.startsWith("[")) {
                    Matcher anchor;
                    if ("bibliography".equals(style)) {
                        if ((anchor = Rx.match(Rx.INLINE_BIBLIO_ANCHOR, text)) != null) {
                            String reftext = anchor.group(2) == null ? null : "[" + anchor.group(2) + "]";
                            if (!item.document.register(
                                    anchor.group(1), anchor(item, anchor.group(1), reftext, "bibref"))) {
                                item.document.log.warn(reader.cursor(),
                                        "id assigned to bibliography anchor already in use: " + anchor.group(1));
                            }
                        }
                    } else if (text.startsWith("[[")) {
                        if ((anchor = Rx.leadingAnchor(text, list.document)) != null) {
                            catalogInlineAnchor(anchor.group(1), anchor.group(2), item, reader.cursor());
                        }
                    } else if (text.startsWith("[ ] ") || text.startsWith("[x] ") || text.startsWith("[*] ")) {
                        list.attributes.put("checklist-option", "");
                        item.attributes.put("checkbox", "");
                        if (!text.startsWith("[ ")) {
                            item.attributes.put("checked", "");
                        }
                        item.setText(text.substring(4));
                    }
                }
            } else {
                if (type.equals("olist")) {
                    boolean first = list.items.isEmpty();
                    boolean validate = true;
                    int ordinal = list.items.size() + 1;
                    if (!list.document.v20) {
                        if (list.attributes.get("start") != null) {
                            ordinal += Str.toInt(list.attributes.get("start")) - 1;
                        } else if (first && orderedStart(marker) != 1) {
                            list.attributes.put("start", orderedStart(marker));
                            validate = false;
                        }
                    }
                    if (validate) {
                        checkOrdinal(marker, ordinal, reader);
                    }
                    String implicit = orderedStyle(marker);
                    marker = orderedMarker(marker);
                    if (first && style == null) {
                        list.styleFromMarker = implicit != null;
                        list.style = implicit != null
                                ? implicit
                                : marker.length() <= ORDERED_STYLES.size()
                                        ? ORDERED_STYLES.get(marker.length() - 1) : "arabic";
                    }
                }
                item.marker = marker;
                Matcher anchor = Rx.leadingAnchor(text, list.document);
                if (anchor != null) {
                    catalogInlineAnchor(anchor.group(1), anchor.group(2), item, reader.cursor());
                }
            }
        }
        reader.shift();
        Reader.Cursor cursor = reader.cursor();
        Reader itemReader = new Reader(
                readLinesForListItem(reader, list.document.v20, type, marker, sibling, hasText), cursor, reader.log);
        if (itemReader.hasMoreLines()) {
            boolean adjacent = false;
            List<String> comments = itemReader.skipLineComments();
            String next = itemReader.peekLine();
            if (next != null) {
                if (!comments.isEmpty()) {
                    itemReader.unshiftAll(comments);
                }
                if (!next.isEmpty()) {
                    adjacent = true;
                    hasText = dlist && hasText;
                }
            }
            Block block = nextBlock(itemReader, item, new Attrs(), true, !hasText, type);
            if (block != null) {
                item.blocks.add(block);
            }
            while (itemReader.hasMoreLines()) {
                block = nextBlock(itemReader, item, new Attrs(), true, false, type);
                if (block != null) {
                    item.blocks.add(block);
                }
            }
            if (adjacent && !item.blocks.isEmpty() && item.blocks.getFirst().context.equals("paragraph")) {
                item.foldFirst();
            }
        }
        return dlist
                ? new ItemResult(term, item.hasText() || !item.blocks.isEmpty() ? item : null)
                : new ItemResult(null, item);
    }

    private static boolean marked(String line) {
        return Reader.PLACEHOLDER.equals(line) || CONTINUATION.equals(line);
    }

    private static boolean blank(String line) {
        return line.isEmpty() || line.equals(Reader.PLACEHOLDER);
    }

    /** Whether the line starts a list that can be nested here; {@code empty[0]} if it is a term without text. */
    private static boolean startsNested(String line, boolean within, boolean[] emptyTerm) {
        for (String type : within ? List.of("dlist") : NESTABLE) {
            Matcher m = Rx.match(Rx.LISTS.get(type), line);
            if (m != null) {
                emptyTerm[0] = type.equals("dlist") && Str.empty(m.group(3));
                return true;
            }
        }
        return false;
    }

    private static List<String> readLinesForListItem(
            Reader reader, boolean v20, String type, String marker, Pattern siblingPattern, boolean givenHasText) {
        List<String> buffer = new ArrayList<>();
        boolean hasText = givenHasText;
        char continuation = 'i'; // inactive, active, frozen
        boolean withinNested = false;
        int detached = -1;
        boolean dlist = type.equals("dlist");
        boolean[] emptyTerm = new boolean[1];
        Predicate<String> sibling = l -> isSibling(l, type, marker, siblingPattern);
        String line = null;
        while (reader.hasMoreLines()) {
            line = reader.readLine();
            if (sibling.test(line)) {
                break;
            }
            if (line.equals("+")) {
                line = CONTINUATION;
            } else if (reader.tookPlaceholder()) {
                line = Reader.PLACEHOLDER;
            }
            String previous = buffer.isEmpty() ? null : buffer.getLast();
            if (marked(previous)) {
                if (continuation == 'i') {
                    continuation = 'a';
                    hasText = true;
                    if (!withinNested) {
                        buffer.set(buffer.size() - 1, Reader.PLACEHOLDER);
                    }
                }
                if (marked(line)) {
                    if (continuation != 'f') {
                        continuation = 'f';
                        buffer.add(line);
                    }
                    line = null;
                    continue;
                }
            }
            Delimited delimited = delimitedBlock(line, v20);
            if (delimited != null) {
                if (continuation != 'a') {
                    break;
                }
                buffer.add(line);
                buffer.addAll(reader.readLinesUntil(Reader.Until.terminator(delimited.terminator()).readLast(), null));
                continuation = 'i';
            } else if (dlist && continuation != 'a' && line.startsWith("[")
                    && Rx.matches(Rx.BLOCK_ATTRIBUTE_LINE, line)) {
                List<String> attributeLines = new ArrayList<>(List.of(line));
                boolean interrupt = false;
                String next;
                while ((next = reader.peekLine()) != null) {
                    if (delimitedBlock(next, v20) != null) {
                        interrupt = true;
                    } else if (next.isEmpty() || next.startsWith("[") && Rx.matches(Rx.BLOCK_ATTRIBUTE_LINE, next)) {
                        attributeLines.add(reader.readLine());
                        continue;
                    } else if (Rx.matches(Rx.ANY_LIST, next) && !sibling.test(next)) {
                        buffer.addAll(attributeLines);
                    } else {
                        interrupt = true;
                    }
                    break;
                }
                if (interrupt) {
                    line = null;
                    reader.unshiftAll(attributeLines);
                    break;
                }
            } else if (continuation == 'a' && !blank(line)) {
                if (Rx.matches(Rx.LITERAL_PARAGRAPH, line)) {
                    reader.unshift(line);
                    buffer.addAll(reader.readLinesUntil(
                            Reader.Until.blank().continuation().preserveLast(), dlist ? sibling : null));
                    continuation = 'i';
                } else if (line.startsWith(".") && Rx.matches(Rx.BLOCK_TITLE, line)
                        || line.startsWith("[") && Rx.matches(Rx.BLOCK_ATTRIBUTE_LINE, line)
                        || line.startsWith(":") && Rx.matches(Rx.ATTRIBUTE_ENTRY, line)) {
                    buffer.add(line);
                } else {
                    if (startsNested(line, withinNested, emptyTerm)) {
                        withinNested = true;
                        hasText = hasText && !emptyTerm[0];
                    }
                    buffer.add(line);
                    continuation = 'i';
                }
            } else if (previous != null && blank(previous)) {
                if (blank(line)) {
                    line = reader.skipBlankLines() == null ? null : reader.readLine();
                    if (line == null || sibling.test(line)) {
                        break;
                    }
                }
                if (line.equals("+") || line.equals(CONTINUATION)) {
                    detached = buffer.size();
                    buffer.add(CONTINUATION);
                } else if (hasText) {
                    if (sibling.test(line)) {
                        break;
                    }
                    if (startsNested(line, false, emptyTerm)) {
                        buffer.add(line);
                        withinNested = true;
                        hasText = !emptyTerm[0];
                    } else if (Rx.matches(Rx.LITERAL_PARAGRAPH, line)) {
                        reader.unshift(line);
                        buffer.addAll(reader.readLinesUntil(
                                Reader.Until.blank().continuation().preserveLast(), dlist ? sibling : null));
                    } else {
                        break;
                    }
                } else {
                    if (!withinNested) {
                        buffer.removeLast();
                    }
                    buffer.add(line);
                    hasText = true;
                }
            } else if (marked(line)) {
                hasText = true;
                buffer.add(line);
            } else {
                if (!blank(line)) {
                    hasText = true;
                    if (startsNested(line, withinNested, emptyTerm)) {
                        withinNested = true;
                        hasText = !emptyTerm[0];
                    }
                }
                buffer.add(line);
            }
            line = null;
        }
        if (line != null) {
            reader.unshift(line);
        }
        if (detached >= 0) {
            buffer.set(detached, Reader.PLACEHOLDER);
        }
        while (!buffer.isEmpty()) {
            String last = buffer.getLast();
            if (marked(last)) {
                buffer.removeLast();
                break;
            }
            if (!last.isEmpty()) {
                break;
            }
            buffer.removeLast();
        }
        buffer.replaceAll(it -> it.equals(CONTINUATION) ? "+" : it);
        return buffer;
    }

    private static boolean isSibling(String line, String type, String marker, Pattern pattern) {
        if (pattern != null) {
            return Rx.matches(pattern, line);
        }
        Matcher m = Rx.match(Rx.LISTS.get(type), line);
        return m != null && marker.equals(switch (type) {
            case "ulist" -> m.group(1);
            case "olist" -> orderedMarker(m.group(1));
            default -> "<1>";
        });
    }

    private static String orderedStyle(String marker) {
        if (marker.startsWith(".")) {
            return null;
        }
        for (Map.Entry<String, Pattern> entry : Rx.ORDERED_MARKERS.entrySet()) {
            if (Rx.matches(entry.getValue(), marker)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static String orderedMarker(String marker) {
        String style = orderedStyle(marker);
        return style == null ? marker : switch (style) {
            case "arabic" -> "1.";
            case "loweralpha" -> "a.";
            case "upperalpha" -> "A.";
            case "lowerroman" -> "i)";
            default -> "I)";
        };
    }

    private static void checkOrdinal(String marker, int ordinal, Reader reader) {
        String style = orderedStyle(marker);
        if (style == null) {
            return;
        }
        String expected = switch (style) {
            case "arabic" -> String.valueOf(ordinal);
            case "loweralpha" -> String.valueOf((char) (96 + ordinal));
            case "upperalpha" -> String.valueOf((char) (64 + ordinal));
            case "lowerroman" -> Str.toRoman(ordinal).toLowerCase(Locale.ROOT);
            default -> Str.toRoman(ordinal);
        };
        String actual = style.equals("arabic") ? String.valueOf(Str.toInt(marker)) : Str.chop(marker);
        if (!expected.equals(actual)) {
            reader.log.warn(reader.cursor(), "list item index: expected " + expected + ", got " + actual);
        }
    }

    private static int orderedStart(String marker) {
        String style = orderedStyle(marker);
        String body = Str.chop(marker);
        return style == null ? 1 : switch (style) {
            case "arabic" -> Str.toInt(marker);
            case "loweralpha" -> body.charAt(0) - 96;
            case "upperalpha" -> body.charAt(0) - 64;
            default -> Str.fromRoman(body.toUpperCase(Locale.ROOT));
        };
    }

    // ------------------------------------------------------------------ metadata

    private static void parseBlockMetadataLines(Reader reader, Document document, Attrs attributes, boolean textOnly) {
        while (parseBlockMetadataLine(reader, document, attributes, textOnly)) {
            reader.shift();
            if (reader.skipBlankLines() == null) {
                break;
            }
        }
    }

    private static boolean parseBlockMetadataLine(Reader reader, Document document, Attrs attributes, boolean textOnly) {
        String line = reader.peekLine();
        if (Str.empty(line)) {
            return false;
        }
        char c = line.charAt(0);
        boolean normal = !textOnly;
        if (c != '[' && c != '/' && (textOnly || c != '.' && c != ':')) {
            return false;
        }
        Matcher m;
        if (c == '[') {
            if (line.startsWith("[[")) {
                if (line.endsWith("]]") && (m = Rx.match(Rx.BLOCK_ANCHOR, line)) != null) {
                    attributes.put("id", m.group(1));
                    String reftext = m.group(2);
                    if (reftext != null) {
                        attributes.put("reftext",
                                reftext.contains("{") ? document.subAttributes(reftext, null) : reftext);
                    }
                    return true;
                }
            } else if (line.endsWith("]") && (m = Rx.match(Rx.BLOCK_ATTRIBUTE_LIST, line)) != null) {
                Object current = attributes.get("1");
                document.parseAttributes(m.group(1), List.of(), attributes, true, document);
                if (attributes.get("1") != null) {
                    String style = parseStyle(attributes, reader);
                    attributes.put("1", style != null ? style : current);
                }
                return true;
            }
        } else if (c == '.') {
            if ((m = Rx.match(Rx.BLOCK_TITLE, line)) != null) {
                attributes.put("title", m.group(1));
                return true;
            }
        } else if (c == '/') {
            if (!line.startsWith("//")) {
                return false;
            }
            if (line.equals("//")) {
                return true;
            }
            if (normal && Str.uniform(line, '/')) {
                if (line.length() != 3) {
                    reader.readLinesUntil(
                            Reader.Until.terminator(line).skipFirst().preserveLast().skipProcessing(true)
                                    .block("comment", false),
                            null);
                    return true;
                }
            } else if (!line.startsWith("///")) {
                return true;
            }
        } else if ((m = Rx.match(Rx.ATTRIBUTE_ENTRY, line)) != null) {
            processAttributeEntry(reader, document, attributes, m);
            return true;
        }
        return false;
    }

    private static void processAttributeEntries(Reader reader, Document document) {
        reader.skipCommentLines();
        while (true) {
            Matcher m = reader.hasMoreLines() ? Rx.match(Rx.ATTRIBUTE_ENTRY, reader.peekLine()) : null;
            if (m == null) {
                return;
            }
            processAttributeEntry(reader, document, null, m);
            reader.shift();
            reader.skipCommentLines();
        }
    }

    private static void processAttributeEntry(Reader reader, Document document, Attrs attributes, Matcher m) {
        String value = m.group(2);
        if (Str.empty(value)) {
            value = "";
        } else if (value.endsWith(" \\") || value.endsWith(" +")) {
            String con = value.substring(value.length() - 2);
            value = Str.rstrip(value.substring(0, value.length() - 2));
            while (reader.advance()) {
                String next = reader.peekLine();
                if (Str.empty(next)) {
                    break;
                }
                next = Str.lstrip(next);
                boolean open = next.endsWith(con);
                if (open) {
                    next = Str.rstrip(next.substring(0, next.length() - 2));
                }
                value = value + (value.endsWith(" +") ? "\n" : " ") + next;
                if (!open) {
                    break;
                }
            }
        }
        document.keepEntry(m.group(1), value, attributes);
        storeAttribute(m.group(1), value, document, attributes);
    }

    /** Whether the attribute has a value afterwards, rather than being unset. */
    static boolean storeAttribute(String givenName, String givenValue, Document document, Attrs attrs) {
        String name = givenName;
        String value = givenValue;
        if (name.endsWith("!")) {
            name = Str.chop(name);
            value = null;
        } else if (name.startsWith("!")) {
            name = name.substring(1);
            value = null;
        }
        name = Rx.INVALID_ATTRIBUTE_NAME_CHARS.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
        switch (name) {
            case "numbered" -> name = "sectnums";
            case "leveloffset" -> {
                if (value != null && (value.startsWith("+") || value.startsWith("-"))) {
                    value = String.valueOf(Str.toInt(document.attr("leveloffset", "0"))
                            + (value.startsWith("+") ? 1 : -1) * Str.toInt(value.substring(1)));
                }
            }
            case "hardbreaks" -> name = "hardbreaks-option";
            case "showtitle" -> storeAttribute("notitle", value == null ? "" : null, document, attrs);
            default -> {}
        }
        if (value != null) {
            String resolved = document.setAttribute(name, value);
            if (resolved != null && attrs != null) {
                Document.saveTo(attrs, name, resolved);
            }
            return true;
        }
        if (document.deleteAttribute(name) && attrs != null) {
            Document.saveTo(attrs, name, null);
        }
        return false;
    }

    /** Takes {@code style#id.role%option} apart and returns the style in it, if any. */
    private static String parseStyle(Attrs attributes, Reader reader) {
        String raw = attributes.str("1");
        if (raw.contains(" ") || raw.indexOf('.') < 0 && raw.indexOf('#') < 0 && raw.indexOf('%') < 0) {
            attributes.put("style", raw);
            return raw;
        }
        String style = null;
        List<String> roles = new ArrayList<>();
        boolean hasId = false;
        char kind = 0;
        StringBuilder accum = new StringBuilder();
        for (int i = 0; i <= raw.length(); i++) {
            char c = i < raw.length() ? raw.charAt(i) : '.';
            if (c != '.' && c != '#' && c != '%') {
                accum.append(c);
                continue;
            }
            String value = accum.toString();
            accum.setLength(0);
            if (value.isEmpty()) {
                if (kind != 0) {
                    reader.log.warn(reader.cursorAtPrevLine(), "invalid empty "
                            + (kind == '.' ? "role" : kind == '#' ? "id" : "option") + " detected in style attribute");
                }
            } else {
                switch (kind) {
                    case '.' -> roles.add(value);
                    case '#' -> {
                        if (hasId) {
                            reader.log.warn(
                                    reader.cursorAtPrevLine(), "multiple ids detected in style attribute");
                        }
                        hasId = true;
                        attributes.put("id", value);
                    }
                    case '%' -> attributes.put(value + "-option", "");
                    default -> style = value;
                }
            }
            kind = c;
        }
        if (style != null) {
            attributes.put("style", style);
        }
        if (!roles.isEmpty()) {
            String existing = attributes.str("role");
            attributes.put("role", (Str.empty(existing) ? "" : existing + " ") + String.join(" ", roles));
        }
        return style;
    }

    // ------------------------------------------------------------------ tables

    private static Table parseTable(Reader reader, Block parent, Attrs attributes) {
        Table table = new Table(parent, attributes);
        boolean explicit = false;
        if (attributes.has("cols")) {
            List<Attrs> specs = parseColspecs(attributes.str("cols", ""));
            if (!specs.isEmpty()) {
                table.createColumns(specs);
                explicit = true;
            }
        }
        Integer skippedLines = reader.skipBlankLines();
        boolean implicit = false;
        if (attributes.get("header-option") != null) {
            table.header = Table.Header.YES;
        } else if ((skippedLines == null ? 0 : skippedLines) == 0 && attributes.get("noheader-option") == null) {
            table.header = Table.Header.IMPLICIT;
            implicit = true;
        }
        Table.Context ctx = new Table.Context(reader, table, attributes);
        int loop = -1;
        int boundary = 0; // none
        String line;
        while ((line = reader.readLine()) != null) {
            loop++;
            boolean beyondFirst = loop > 0;
            if (beyondFirst && line.isEmpty()) {
                line = null;
                if (boundary > 0) {
                    boundary++;
                }
            } else if (ctx.format.equals("psv")) {
                if (line.startsWith(ctx.delimiter)) {
                    line = line.substring(ctx.delimiter.length() > 1 ? 1 : ctx.delimiter.length());
                    ctx.closeOpenCell(new Attrs());
                    boundary = 0;
                } else {
                    Cellspec spec = parseCellspec(line, true, ctx.delimiter);
                    line = spec.rest();
                    if (spec.spec() != null) {
                        ctx.closeOpenCell(spec.spec());
                        boundary = 0;
                    } else if (boundary > 0 && boundary == loop) {
                        table.header = Table.Header.REVOKED;
                        implicit = false;
                        boundary = 0;
                    }
                }
            }
            if (!beyondFirst) {
                reader.mark();
                if (implicit) {
                    if (reader.hasMoreLines() && reader.peekLine().isEmpty()) {
                        boundary = 1;
                    } else {
                        table.header = Table.Header.REVOKED;
                        implicit = false;
                    }
                }
            }
            while (true) {
                Matcher m = line == null ? null : ctx.matchDelimiter(line);
                if (m == null) {
                    ctx.buffer = ctx.buffer + (line == null ? "" : line) + "\n";
                    if (ctx.format.equals("csv")) {
                        if (ctx.bufferHasUnclosedQuotes(null)) {
                            if (boundary > 0 && loop == 0) {
                                table.header = Table.Header.REVOKED;
                                implicit = false;
                                boundary = 0;
                            }
                            ctx.keepCellOpen();
                        } else {
                            ctx.closeCell(true);
                        }
                    } else if (ctx.format.equals("dsv")) {
                        ctx.closeCell(true);
                    } else {
                        ctx.keepCellOpen();
                    }
                    break;
                }
                String pre = line.substring(0, m.start());
                String post = line.substring(m.end());
                if (ctx.format.equals("csv")) {
                    if (ctx.bufferHasUnclosedQuotes(pre)) {
                        ctx.skipPastDelimiter(pre);
                        line = post;
                        if (line.isEmpty()) {
                            break;
                        }
                        continue;
                    }
                    ctx.buffer = ctx.buffer + pre;
                } else if (pre.endsWith("\\")) {
                    ctx.skipPastEscapedDelimiter(pre);
                    line = post;
                    if (line.isEmpty()) {
                        ctx.buffer = ctx.buffer + "\n";
                        ctx.keepCellOpen();
                        break;
                    }
                    continue;
                } else if (ctx.format.equals("dsv")) {
                    ctx.buffer = ctx.buffer + pre;
                } else {
                    Cellspec spec = parseCellspec(pre, false, null);
                    ctx.pushCellspec(spec.spec());
                    ctx.buffer = ctx.buffer + spec.rest();
                }
                line = post.isEmpty() ? null : post;
                ctx.closeCell(false);
            }
            if (ctx.cellOpen()) {
                if (!reader.hasMoreLines()) {
                    ctx.closeCell(true);
                }
            } else if (reader.skipBlankLines() == null) {
                break;
            }
        }
        ctx.closeTable();
        table.attributes.orSet("colcount", table.columns.size());
        if (Str.toInt(table.attributes.get("colcount")) != 0 && !explicit) {
            table.assignColumnWidths(null, List.of());
        }
        if (implicit) {
            table.header = Table.Header.YES;
        }
        table.partitionHeaderFooter(attributes);
        return table;
    }

    private static List<Attrs> parseColspecs(String given) {
        String records = given.replace(" ", "");
        List<Attrs> specs = new ArrayList<>();
        if (records.equals(String.valueOf(Str.toInt(records)))) {
            for (int i = 0; i < Str.toInt(records); i++) {
                Attrs spec = new Attrs();
                spec.put("width", 1);
                specs.add(spec);
            }
            return specs;
        }
        for (String record : Str.splitAll(records, records.contains(",") ? "," : ";")) {
            Attrs spec = new Attrs();
            if (record.isEmpty()) {
                spec.put("width", 1);
                specs.add(spec);
                continue;
            }
            Matcher m = Rx.match(Rx.COLUMN_SPEC, record);
            if (m == null) {
                continue;
            }
            if (m.group(2) != null) {
                align(m.group(2), spec);
            }
            String width = m.group(3);
            spec.put("width", width == null ? 1 : width.equals("~") ? -1 : Str.toInt(width));
            if (m.group(4) != null && CELL_STYLES.containsKey(m.group(4))) {
                spec.put("style", CELL_STYLES.get(m.group(4)));
            }
            int repeat = m.group(1) == null ? 1 : Str.toInt(m.group(1));
            for (int i = 0; i < repeat; i++) {
                specs.add(new Attrs(spec));
            }
        }
        return specs;
    }

    private static void align(String given, Attrs spec) {
        List<String> parts = Str.split(given, ".");
        if (!parts.isEmpty() && HALIGN.containsKey(parts.get(0))) {
            spec.put("halign", HALIGN.get(parts.get(0)));
        }
        if (parts.size() > 1 && VALIGN.containsKey(parts.get(1))) {
            spec.put("valign", VALIGN.get(parts.get(1)));
        }
    }

    private record Cellspec(Attrs spec, String rest) {}

    private static Cellspec parseCellspec(String line, boolean start, String delimiter) {
        String rest;
        Matcher m;
        if (start) {
            int at = line.indexOf(delimiter);
            if (at < 0) {
                return new Cellspec(null, line);
            }
            rest = line.substring(at + delimiter.length());
            m = Rx.match(Rx.CELL_SPEC_START, line.substring(0, at));
            if (m == null) {
                return new Cellspec(null, line);
            }
            if (m.group().isEmpty()) {
                return new Cellspec(new Attrs(), rest);
            }
        } else {
            m = Rx.match(Rx.CELL_SPEC_END, line);
            if (m == null) {
                return new Cellspec(new Attrs(), line);
            }
            if (Str.lstrip(m.group()).isEmpty()) {
                return new Cellspec(new Attrs(), Str.rstrip(line));
            }
            rest = line.substring(0, m.start());
        }
        Attrs spec = new Attrs();
        if (m.group(1) != null) {
            List<String> parts = Str.split(m.group(1), ".");
            int cols = parts.isEmpty() || parts.get(0).isEmpty() ? 1 : Str.toInt(parts.get(0));
            int rows = parts.size() < 2 || parts.get(1).isEmpty() ? 1 : Str.toInt(parts.get(1));
            if (m.group(2).equals("+")) {
                if (cols != 1) {
                    spec.put("colspan", cols);
                }
                if (rows != 1) {
                    spec.put("rowspan", rows);
                }
            } else if (cols != 1) {
                spec.put("repeatcol", cols);
            }
        }
        if (m.group(3) != null) {
            align(m.group(3), spec);
        }
        if (m.group(4) != null && CELL_STYLES.containsKey(m.group(4))) {
            spec.put("style", CELL_STYLES.get(m.group(4)));
        }
        return new Cellspec(spec, rest);
    }

    // ------------------------------------------------------------------ indentation

    static void adjustIndentation(List<String> lines, int indentSize, int tabSize) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        if (tabSize > 0) {
            lines.replaceAll(line -> expandTabs(line, tabSize));
        }
        if (indentSize < 0) {
            return;
        }
        int indent = -1;
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            int own = line.length() - Str.lstrip(line).length();
            if (own == 0) {
                indent = -1;
                break;
            }
            indent = indent < 0 ? own : Math.min(indent, own);
        }
        int strip = Math.max(indent, 0);
        String pad = " ".repeat(indentSize);
        if (strip > 0 || indentSize > 0) {
            lines.replaceAll(line -> line.isEmpty() ? line : pad + line.substring(strip));
        }
    }

    private static String expandTabs(String line, int tabSize) {
        if (!line.contains("\t")) {
            return line;
        }
        StringBuilder out = new StringBuilder();
        for (char c : line.toCharArray()) {
            if (c == '\t') {
                out.append(" ".repeat(tabSize - out.length() % tabSize));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
