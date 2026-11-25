package com.calpano.adoc.asciidoctor;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Asciidoctor's regular expressions, from {@code rx.rb} and {@code asciidoctor.rb}. */
final class Rx {

    static final String ALPHA = "\\p{IsAlphabetic}";
    static final String ALNUM = "\\p{IsAlphabetic}\\p{Nd}";
    static final String WORD = "\\p{IsAlphabetic}\\p{M}\\p{Nd}\\p{Pc}\\u200C\\u200D";
    static final String W = "[" + WORD + "]";
    private static final String QUOTE_ATTRS = "\\[([^\\[\\]]+)\\]";
    /** In Asciidoctor 2.0, what is in the brackets may have an opening one in it. */
    private static final String QUOTE_ATTRS_20 = "\\[([^\\]]+)\\]";

    private Rx() {}

    /** A pattern as Ruby reads it: {@code ^} and {@code $} are about lines, and only LF ends one. */
    static Pattern rx(String regex) {
        return Pattern.compile(regex, Pattern.MULTILINE | Pattern.UNIX_LINES);
    }

    /** The same with Ruby's {@code /m}, where a dot matches a line feed. */
    static Pattern rxm(String regex) {
        return Pattern.compile(regex, Pattern.MULTILINE | Pattern.UNIX_LINES | Pattern.DOTALL);
    }

    static final Pattern AUTHOR_INFO =
            rx("^(" + W + "[" + WORD + "\\-'.]*)(?: +(" + W + "[" + WORD + "\\-'.]*))?(?: +(" + W + "[" + WORD
                    + "\\-'.]*))?(?: +<([^>]+)>)?$");
    static final Pattern AUTHOR_DELIMITER = rx(";(?: |$)");
    static final Pattern AUTHOR_PART = rx("^(?:firstname|middlename|lastname|authorinitials)(?:_\\d+)?$");
    static final Pattern REVISION_INFO = rx("^(?:[^\\d{]*(.*?),)? *(?!:)(.*?)(?: *(?!^),?: *(.*))?$");
    static final Pattern MANPAGE_TITLE_VOLNUM = rx("^(.+?) *\\( *(.+?) *\\)$");
    static final Pattern MANPAGE_NAME_PURPOSE = rx("^(.+?) +- +(.+)$");
    static final Pattern CONDITIONAL =
            rx("^(\\\\)?(ifdef|ifndef|ifeval|endif)::(\\S*?(?:([,+])\\S*?)?)\\[(.+)?\\]$");
    static final Pattern EVAL_EXPRESSION = rx("^(.+?) *([=!><]=|[><]) *(.+)$");
    static final Pattern INCLUDE = rx("^(\\\\)?include::([^\\s\\[](?:[^\\[]*[^\\s\\[])?)\\[(.+)?\\]$");
    static final Pattern TAG_DIRECTIVE = rxm("\\b(?:tag|(e)nd)::(\\S+?)\\[\\](?=$|[ \\r])");
    static final Pattern ATTRIBUTE_ENTRY = rx("^:(!?" + W + "[^:]*):(?:[ \\t]+(.*))?$");
    static final Pattern INVALID_ATTRIBUTE_NAME_CHARS = rx("[^" + WORD + "\\-]");
    static final Pattern ATTRIBUTE_ENTRY_PASS =
            rxm("\\Apass:([a-z]+(?:,[a-z-]+)*)?\\[(.*)\\]\\Z");
    static final Pattern ATTRIBUTE_REFERENCE =
            rx("(\\\\)?\\{(" + W + "[" + WORD + "\\-]*|(set|counter2?):.+?)(\\\\)?\\}");
    static final Pattern BLOCK_ANCHOR =
            rx("^\\[\\[(?:|([" + ALPHA + "_:][" + WORD + "\\-:.]*)(?:, *(.+))?)\\]\\]$");
    static final Pattern BLOCK_ATTRIBUTE_LIST = rx("^\\[(|[" + WORD + ".#%{,\"'].*)\\]$");
    static final Pattern BLOCK_ATTRIBUTE_LINE =
            rx("^\\[(?:|[" + WORD + ".#%{,\"'].*|\\[(?:|[" + ALPHA + "_:][" + WORD + "\\-:.]*(?:, *.+)?)\\])\\]$");
    static final Pattern BLOCK_TITLE = rx("^\\.(\\.?[^ \\t.].*)$");
    static final Pattern ADMONITION_PARAGRAPH = rx("^(NOTE|TIP|IMPORTANT|WARNING|CAUTION):[ \\t]+");
    static final Pattern LITERAL_PARAGRAPH = rx("^([ \\t]+.*)$");
    static final Pattern ATX_TITLE = rx("^(=={0,5}|##{0,5})[ \\t]+(.+?)(?:[ \\t]+\\1)?$");
    static final Pattern SETEXT_TITLE = rx("^((?!\\.).*?[" + ALNUM + "].*)$");
    static final Pattern INLINE_SECTION_ANCHOR =
            rx(" (\\\\)?\\[\\[([" + ALPHA + "_:][" + WORD + "\\-:.]*)(?:, *(.+))?\\]\\]$");
    static final Pattern INVALID_SECTION_ID_CHARS =
            rx("<[^>]+>|&(?:[a-z][a-z]+\\d{0,2}|#\\d\\d\\d{0,4}|#x[\\da-f][\\da-f][\\da-f]{0,3});|[^ " + WORD
                    + "\\-.]+?");
    static final Pattern SECTION_LEVEL_STYLE = rx("^sect\\d$");
    static final Pattern ANY_LIST =
            rx("^(?:[ \\t]*(?:-|\\*\\**|\\.\\.*|\\u2022|\\d+\\.|[a-zA-Z]\\.|[IVXivx]+\\))[ \\t]|(?!//[^/])[ \\t]*[^ \\t].*?(?::::{0,2}|;;)(?:$|[ \\t])|<(?:\\d+|\\.)>[ \\t])");
    static final Pattern UNORDERED_LIST = rx("^[ \\t]*(-|\\*\\**|\\u2022)[ \\t]+(.*)$");
    static final Pattern ORDERED_LIST =
            rx("^[ \\t]*(\\.\\.*|\\d+\\.|[a-zA-Z]\\.|[IVXivx]+\\))[ \\t]+(.*)$");
    static final Map<String, Pattern> ORDERED_MARKERS =
            orderedMap(
                    "arabic", rx("\\d+\\."),
                    "loweralpha", rx("[a-z]\\."),
                    "lowerroman", rx("[ivx]+\\)"),
                    "upperalpha", rx("[A-Z]\\."),
                    "upperroman", rx("[IVX]+\\)"));
    static final Pattern DESCRIPTION_LIST =
            rx("^(?!//[^/])[ \\t]*([^ \\t].*?)(:::{0,2}|;;)(?:$|[ \\t]+(.*)$)");
    static final Map<String, Pattern> DESCRIPTION_LIST_SIBLING =
            Map.of(
                    "::", rx("^(?!//[^/])[ \\t]*([^ \\t].*?[^:]|[^ \\t:])(::)(?:$|[ \\t]+(.*)$)"),
                    ":::", rx("^(?!//[^/])[ \\t]*([^ \\t].*?[^:]|[^ \\t:])(:::)(?:$|[ \\t]+(.*)$)"),
                    "::::", rx("^(?!//[^/])[ \\t]*([^ \\t].*?[^:]|[^ \\t:])(::::)(?:$|[ \\t]+(.*)$)"),
                    ";;", rx("^(?!//[^/])[ \\t]*([^ \\t].*?)(;;)(?:$|[ \\t]+(.*)$)"));
    static final Pattern CALLOUT_LIST = rx("^<(\\d+|\\.)>[ \\t]+(.*)$");
    static final Pattern CALLOUT_SCAN =
            rx("\\\\?<!?(|--)(\\d+|\\.)\\1>(?=(?: ?\\\\?<!?\\1(?:\\d+|\\.)\\1>)*$)");
    static final Pattern CALLOUT_SOURCE =
            rx("((?://|#|--|;;) ?)?(\\\\)?&lt;!?(|--)(\\d+|\\.)\\3&gt;(?=(?: ?\\\\?&lt;!?\\3(?:\\d+|\\.)\\3&gt;)*$)");

    static final Pattern CALLOUT_EXTRACT =
            rx("((?://|#|--|;;) ?)?(\\\\)?<!?(|--)(\\d+|\\.)\\3>(?=(?: ?\\\\?<!?\\3(?:\\d+|\\.)\\3>)*$)");

    static Pattern calloutExtract(String comment) {
        return rx("(" + (comment.isEmpty() ? "" : Pattern.quote(comment) + " ?") + ")?"
                + "(\\\\)?<()(\\d+|\\.)>(?=(?: ?\\\\?<(?:\\d+|\\.)>)*$)");
    }

    static Pattern calloutSource(String comment) {
        return rx("(" + (comment.isEmpty() ? "" : Pattern.quote(comment) + " ?") + ")?"
                + "(\\\\)?&lt;()(\\d+|\\.)&gt;(?=(?: ?\\\\?&lt;(?:\\d+|\\.)&gt;)*$)");
    }

    static final Map<String, Pattern> LISTS =
            Map.of("ulist", UNORDERED_LIST, "olist", ORDERED_LIST, "dlist", DESCRIPTION_LIST, "colist", CALLOUT_LIST);
    static final Pattern COLUMN_SPEC =
            rx("^(?:(\\d+)\\*)?([<^>](?:\\.[<^>]?)?|(?:[<^>]?\\.)?[<^>])?(\\d+%?|~)?([a-z])?$");
    static final Pattern CELL_SPEC_START =
            rx("^[ \\t]*(?:(\\d+(?:\\.\\d*)?|(?:\\d*\\.)?\\d+)([*+]))?([<^>](?:\\.[<^>]?)?|(?:[<^>]?\\.)?[<^>])?([a-z])?$");
    static final Pattern CELL_SPEC_END =
            rx("[ \\t]+(?:(\\d+(?:\\.\\d*)?|(?:\\d*\\.)?\\d+)([*+]))?([<^>](?:\\.[<^>]?)?|(?:[<^>]?\\.)?[<^>])?([a-z])?$");
    static final Pattern BLOCK_MEDIA_MACRO = rx("^(image|video|audio)::(\\S|\\S.*?\\S)\\[(.+)?\\]$");
    static final Pattern CUSTOM_BLOCK_MACRO = rx("^(" + W + "[" + WORD + "\\-]*)::(|\\S|\\S.*?\\S)\\[(.+)?\\]$");
    static final Pattern MACRO_NAME = rx("\\A" + W + "[" + WORD + "\\-]*\\z");
    static final Pattern BLOCK_TOC_MACRO = rx("^toc::\\[(.+)?\\]$");
    private static final String ID = "[" + ALPHA + "_:][" + WORD + "\\-:.]*";
    static final Pattern INLINE_ANCHOR =
            rx("(\\\\)?(?:\\[\\[(" + ID + ")(?:, *(.+?))? ?\\]\\]|anchor:(" + ID + ")\\[(?:\\]|(.*?[^\\\\])\\]))");
    static final Pattern INLINE_ANCHOR_SCAN =
            rx("(?:^|[^\\\\\\[])\\[\\[(" + ID + ")(?:, *(.+?))? ?\\]\\]|(?:^|[^\\\\])anchor:(" + ID
                    + ")\\[(?:\\]|(.*?[^\\\\])\\])");
    static final Pattern LEADING_INLINE_ANCHOR = rx("^\\[\\[(" + ID + ")(?:, *(.+?))?\\]\\]");
    static final Pattern INLINE_BIBLIO_ANCHOR = rx("^\\[\\[\\[(" + ID + ")(?:, *(.+?))?\\]\\]\\]");
    /** The anchors whose reference text may have an escaped bracket at its end. */
    static final Pattern INLINE_ANCHOR_NEXT =
            rx("(\\\\)?(?:\\[\\[(" + ID + ")(?:, *(.*?[^\\\\]))? ?\\]\\]|anchor:(" + ID + ")\\[(?:\\]|(.*?[^\\\\])\\]))");
    static final Pattern INLINE_ANCHOR_SCAN_NEXT =
            rx("(?:^|[^\\\\\\[])\\[\\[(" + ID + ")(?:, *(.*?[^\\\\]))? ?\\]\\]|(?:^|[^\\\\])anchor:(" + ID
                    + ")\\[(?:\\]|(.*?[^\\\\])\\])");
    static final Pattern LEADING_INLINE_ANCHOR_NEXT = rx("^\\[\\[(" + ID + ")(?:, *(.*?[^\\\\]))?\\]\\]");

    /** The anchor a text starts with, or {@code null}. */
    static Matcher leadingAnchor(String text, Document document) {
        return text.startsWith("[[")
                ? match(document.next ? LEADING_INLINE_ANCHOR_NEXT : LEADING_INLINE_ANCHOR, text)
                : null;
    }

    static final Pattern INLINE_EMAIL =
            rx("([\\\\>:/])?" + W + "(?:&amp;|[" + WORD + "\\-.%+])*@[" + ALNUM + "][" + ALNUM
                    + "_\\-.]*\\.[a-zA-Z]{2,5}\\b");
    static final Pattern INLINE_FOOTNOTE =
            rxm("\\\\?footnote(?:(ref):|:([" + WORD + "\\-]+)?)\\[(?:|(.*?[^\\\\]))\\](?!</a>)");
    static final Pattern INLINE_IMAGE =
            rxm("\\\\?i(?:mage|con):([^:\\s\\[](?:[^\\n\\[]*[^\\s\\[])?)\\[(|.*?[^\\\\])\\]");
    static final Pattern INLINE_INDEXTERM =
            rxm("\\\\?(?:(indexterm2?):\\[(.*?[^\\\\])\\]|\\(\\((.+?)\\)\\)(?!\\)))");
    static final Pattern INLINE_KBD_BTN = rxm("(\\\\)?(kbd|btn):\\[(.*?[^\\\\])\\]");
    static final Pattern INLINE_LINK =
            rxm("(^|link:|[\\p{Zs}\\t]|\\\\?&lt;()|[>\\(\\)\\[\\];\"'])(\\\\?(?:https?|file|ftp|irc)://)(?:([^\\s\\[\\]]+)\\[(|.*?[^\\\\])\\]|\\2([^\\s]+?)&gt;|([^\\s\\[\\]<]*([^\\s,.?!\\[\\]<\\)])))");
    static final Pattern INLINE_LINK_MACRO =
            rxm("\\\\?(?:link|(mailto)):(|[^:\\s\\[][^\\s\\[]*)\\[(|.*?[^\\\\])\\]");
    static final Pattern INLINE_STEM =
            rxm("\\\\?(stem|(?:latex|ascii)math):([a-z]+(?:,[a-z-]+)*)?\\[(.*?[^\\\\])\\]");
    static final Pattern INLINE_MENU_MACRO =
            rxm("\\\\?menu:(" + W + "|[" + WORD + "&][^\\n\\[]*[^\\s\\[])\\[ *(?:|(.*?[^\\\\]))\\]");
    static final Pattern INLINE_MENU = rx("\\\\?\"([" + WORD + "&][^\"]*?[ \\n]+&gt;[ \\n]+[^\"]*)\"");
    static final Pattern INLINE_XREF =
            rxm("\\\\?(?:&lt;&lt;([" + WORD + "#/.:{].*?)&gt;&gt;|xref:([" + WORD
                    + "#/.:{].*?)\\[(?:\\]|(.*?[^\\\\])\\]))");
    static final Pattern HARD_LINE_BREAK = rx("^(.*) \\+$");
    static final Pattern MARKDOWN_THEMATIC_BREAK = rx("^ {0,3}([-*_])( *)\\1\\2\\1$");
    static final Pattern EXT_LAYOUT_BREAK = rx("^(?:'{3,}|<{3,}|([-*_])( *)\\1\\2\\1)$");
    static final Pattern BLANK_LINE = rx("\\n{2,}");
    static final Pattern IMAGE_DATA_URI =
            rx("\\Adata:image/(?:png|jpe?g|gif|bmp|tiff|svg\\+xml|webp);base64,");
    static final Pattern REPLACEABLE_TEXT = rx("[&']|--|\\.\\.\\.|\\([CRT]M?\\)");
    static final Pattern TRAILING_DIGITS = rx("\\d+$");
    static final Pattern URI_SNIFF =
            rx("\\A(?:https://|http://|file://|data:|[" + ALPHA + "][" + ALNUM + ".+\\-]+:/{0,2})");
    static final Pattern XML_SANITIZE = rx("<[^>]+>");

    /** @param mark what a text has to have for the pattern to be found in it */
    record Quote(String type, boolean constrained, Pattern pattern, String mark) {}

    /** The patterns that start with an attribute list. */
    record Quoting(
            List<Quote> quotes, List<Quote> compatQuotes, Pattern pass, Pattern compatPass, Pattern passMacro) {

        private static final Quoting MAIN = of(QUOTE_ATTRS, "[^\\[\\]]");
        private static final Quoting V2_0 = of(QUOTE_ATTRS_20, "[^\\]]");

        static Quoting of(Document document) {
            return document.v20 ? V2_0 : MAIN;
        }

        private static Quoting of(String attrs, String inside) {
            String no = "(?!" + W + ")";
            List<Quote> quotes = List.of(
                    unconstrained("strong", "\\*\\*", attrs),
                    constrained("strong", ";:}", "\\*", "\\*", no, attrs),
                    constrained("double", ";:}", "\"`", "`\"", no, attrs),
                    constrained("single", ";:`}", "'`", "`'", no, attrs),
                    unconstrained("monospaced", "``", attrs),
                    constrained("monospaced", ";:\"'`}", "`", "`", "(?![" + WORD + "\"'`])", attrs),
                    unconstrained("emphasis", "__", attrs),
                    constrained("emphasis", ";:}", "_", "_", no, attrs),
                    unconstrained("mark", "##", attrs),
                    constrained("mark", "\\&;:}", "#", "#", no, attrs),
                    new Quote("superscript", false, rx("\\\\?(?:" + attrs + ")?\\^(\\S+?)\\^"), "^"),
                    new Quote("subscript", false, rx("\\\\?(?:" + attrs + ")?~(\\S+?)~"), "~"));
            List<Quote> compat = new java.util.ArrayList<>(List.of(
                    quotes.get(0),
                    quotes.get(1),
                    constrained("double", ";:}", "``", "''", no, attrs),
                    constrained("emphasis", ";:}", "'", "'", no, attrs),
                    constrained("single", ";:}", "`", "'", no, attrs),
                    unconstrained("monospaced", "\\+\\+", attrs),
                    constrained("monospaced", ";:}", "\\+", "\\+", no, attrs)));
            compat.addAll(quotes.subList(6, 12));
            return new Quoting(
                    quotes,
                    compat,
                    rxm("((?:^|[^" + WORD + ";:\\\\])(?=\\[|\\+)|\\\\(?=\\[)|(?=\\\\\\+))(?:(?<!\\\\)()\\[(x-|" + inside
                            + "+ x-)\\](?=[+`])|(?:" + attrs + ")?(?=\\\\?\\+))((\\\\)?(\\+|`)(\\S|\\S.*?\\S)\\7)(?!" + W + ")"),
                    // Ruby's version captures inside lookaheads, where Java keeps what an earlier attempt found.
                    // The old-style alternative [x-]`text` needs a backtick after the attributes.
                    rxm("(^|[^`" + WORD + "])(?:(\\Z)()|" + attrs
                            + "|(?!\\\\))((\\\\)?(`)([^`\\s]|[^`\\s].*?\\S)\\7)(?![`" + WORD + "])"),
                    rxm("(?:(?:(\\\\?)" + attrs + ")?(\\\\{0,2})(\\+\\+\\+?|\\$\\$)(.*?)\\4"
                            + "|(\\\\?)pass:([a-z]+(?:,[a-z-]+)*)?\\[(|.*?[^\\\\])\\])"));
        }

        private static Quote constrained(
                String type, String before, String open, String close, String after, String attrs) {
            return new Quote(type, true, rxm("(^|[^" + WORD + before + "])(?:" + attrs + ")?" + open
                    + "(\\S|\\S.*?\\S)" + close + after), open.replace("\\", ""));
        }

        private static Quote unconstrained(String type, String mark, String attrs) {
            return new Quote(type, false, rxm("\\\\?(?:" + attrs + ")?" + mark + "(.+?)" + mark), mark.replace("\\", ""));
        }
    }

    /**
     * {@code restore} is 'n'one, 'l'eading or 'b'ounding.
     *
     * @param mark what a text has to have for the pattern to be found in it
     */
    record Replacement(Pattern pattern, String text, char restore, String mark) {}

    static final List<Replacement> REPLACEMENTS = List.of(
            new Replacement(rx("\\\\?\\(C\\)"), "&#169;", 'n', "(C)"),
            new Replacement(rx("\\\\?\\(R\\)"), "&#174;", 'n', "(R)"),
            new Replacement(rx("\\\\?\\(TM\\)"), "&#8482;", 'n', "(TM)"),
            new Replacement(rx("(?: |\\n|^|\\\\)--(?: |\\n|$)"), "&#8201;&#8212;&#8201;", 'n', "--"),
            new Replacement(rx("(" + W + ")\\\\?--(?=" + W + ")"), "&#8212;&#8203;", 'l', "--"),
            new Replacement(rx("\\\\?\\.\\.\\."), "&#8230;&#8203;", 'n', "..."),
            new Replacement(rx("\\\\?`'"), "&#8217;", 'n', "`'"),
            new Replacement(rx("([" + ALNUM + "])\\\\?'(?=[" + ALPHA + "])"), "&#8217;", 'l', "'"),
            new Replacement(rx("\\\\?-&gt;"), "&#8594;", 'n', "-&gt;"),
            new Replacement(rx("\\\\?=&gt;"), "&#8658;", 'n', "=&gt;"),
            new Replacement(rx("\\\\?&lt;-"), "&#8592;", 'n', "&lt;-"),
            new Replacement(rx("\\\\?&lt;="), "&#8656;", 'n', "&lt;="),
            new Replacement(
                    rx("\\\\?(&)amp;((?:[a-zA-Z][a-zA-Z]+\\d{0,2}|#\\d\\d\\d{0,4}|#x[\\da-fA-F][\\da-fA-F][\\da-fA-F]{0,3});)"),
                    "",
                    'b', "&amp;"));

    /** Ruby's {@code gsub} with a block. */
    static String gsub(Pattern pattern, String text, Function<MatchResult, String> block) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        int at = 0;
        do {
            out.append(text, at, matcher.start());
            String replacement = block.apply(matcher.toMatchResult());
            if (replacement != null) {
                out.append(replacement);
            }
            at = matcher.end();
        } while (matcher.find());
        return out.append(text, at, text.length()).toString();
    }

    /** The first match, or {@code null}. */
    static Matcher match(Pattern pattern, String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher : null;
    }

    static boolean matches(Pattern pattern, String text) {
        return text != null && pattern.matcher(text).find();
    }

    private static Map<String, Pattern> orderedMap(Object... entries) {
        Map<String, Pattern> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], (Pattern) entries[i + 1]);
        }
        return map;
    }
}
