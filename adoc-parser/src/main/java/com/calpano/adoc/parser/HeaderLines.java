package com.calpano.adoc.parser;

import com.calpano.adoc.model.Author;
import com.calpano.adoc.model.Block;
import com.calpano.adoc.model.BlockMeta;
import com.calpano.adoc.model.SourceSpan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the author line and the revision line of a document header.
 *
 * <p>The rules are Asciidoctor's, recorded in {@code spec/header.adoc}.
 */
final class HeaderLines {

    private static final String NAME = "(\\w[\\w\\-'.]*)";

    /** Up to three names and an address. */
    private static final Pattern AUTHOR =
            Pattern.compile(
                    "^" + NAME + "(?: +" + NAME + ")?(?: +" + NAME + ")?(?: +<([^>]+)>)?$",
                    Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern AUTHOR_DELIMITER = Pattern.compile(";(?: |$)");

    private static final Pattern REVISION =
            Pattern.compile("^(?:[^\\d{]*(.*?),)? *(?!:)(.*?)(?: *(?!^),?: *(.*))?$");

    private HeaderLines() {}

    /**
     * Whether a line is an author line although it resembles something else: {@code J. Doe} could
     * be an item of an ordered list.
     */
    static boolean looksLikeAuthor(String line) {
        String first = AUTHOR_DELIMITER.split(line.stripTrailing(), 2)[0];
        return !first.isEmpty()
                && Character.isUpperCase(first.codePointAt(0))
                && AUTHOR.matcher(first).matches();
    }

    static List<Author> authors(String line) {
        List<Author> authors = new ArrayList<>();
        for (String entry : AUTHOR_DELIMITER.split(line.stripTrailing())) {
            if (!entry.isEmpty()) {
                authors.add(author(entry));
            }
        }
        return authors;
    }

    private static Author author(String entry) {
        Matcher matcher = AUTHOR.matcher(entry);
        if (!matcher.matches()) {
            // Not made of names: the whole entry is the name, as it stands.
            String name = entry.replaceAll(" +", " ").strip();
            return new Author(name, initial(name), name, null, null, null);
        }
        String first = name(matcher.group(1));
        String second = name(matcher.group(2));
        String third = name(matcher.group(3));
        String middle = third == null ? null : second;
        String last = third == null ? second : third;
        StringBuilder full = new StringBuilder(first);
        StringBuilder initials = new StringBuilder(initial(first));
        for (String part : new String[] {middle, last}) {
            if (part != null) {
                full.append(' ').append(part);
                initials.append(initial(part));
            }
        }
        return new Author(
                full.toString(), initials.toString(), first, middle, last, matcher.group(4));
    }

    /** An underscore stands for a space inside one name: {@code Mary_Sue}. */
    private static String name(String text) {
        return text == null ? null : text.replace('_', ' ');
    }

    private static String initial(String name) {
        return name.isEmpty() ? "" : name.substring(0, name.offsetByCodePoints(0, 1));
    }

    /** The revision line {@code text} is, or {@code null}. */
    static Block.RevisionLine revision(BlockMeta meta, String text, SourceSpan span) {
        Matcher matcher = REVISION.matcher(text.stripTrailing());
        if (!matcher.matches()) {
            return null;
        }
        String number = matcher.group(1) == null ? null : matcher.group(1).stripTrailing();
        String date = matcher.group(2).strip();
        if (number == null && date.startsWith("v")) {
            // Without a date, the v is what says that this is a number.
            number = date.substring(1);
            date = "";
        }
        String remark = matcher.group(3) == null ? null : matcher.group(3).stripTrailing();
        return new Block.RevisionLine(
                meta, text, number, date.isEmpty() ? null : date, remark, span);
    }

    /** The document attributes an author line sets. */
    static Map<String, String> attributes(List<Author> authors) {
        Map<String, String> out = new LinkedHashMap<>();
        if (authors.isEmpty()) {
            return out;
        }
        put(out, "", authors.get(0));
        if (authors.size() > 1) {
            for (int i = 0; i < authors.size(); i++) {
                put(out, "_" + (i + 1), authors.get(i));
            }
        }
        out.put("authors", String.join(", ", authors.stream().map(Author::fullname).toList()));
        out.put("authorcount", String.valueOf(authors.size()));
        return out;
    }

    private static void put(Map<String, String> out, String suffix, Author author) {
        put(out, "author" + suffix, author.fullname());
        put(out, "authorinitials" + suffix, author.initials());
        put(out, "firstname" + suffix, author.firstname());
        put(out, "middlename" + suffix, author.middlename());
        put(out, "lastname" + suffix, author.lastname());
        put(out, "email" + suffix, author.address());
    }

    /** The document attributes a revision line sets. */
    static Map<String, String> attributes(Block.RevisionLine line) {
        Map<String, String> out = new LinkedHashMap<>();
        put(out, "revnumber", line.number());
        put(out, "revdate", line.date());
        put(out, "revremark", line.remark());
        return out;
    }

    private static void put(Map<String, String> out, String name, String value) {
        if (value != null) {
            out.put(name, value);
        }
    }
}
