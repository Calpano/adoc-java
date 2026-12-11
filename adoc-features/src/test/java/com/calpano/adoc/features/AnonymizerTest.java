package com.calpano.adoc.features;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AnonymizerTest {

    @Test
    void lettersCycleOverTheFileAndKeepTheirCase() {
        assertThat(Anonymizer.anonymize("Let's go to Paris")).isEqualTo("Max'm ax ma Xmaxm");
    }

    @Test
    void digitsAlternate() {
        assertThat(Anonymizer.anonymize("On 2026-12-10")).isEqualTo("Ma 0101-01-01");
    }

    @Test
    void nothingOutsideAsciiStays() {
        assertThat(Anonymizer.anonymize("Café 💳 → 🇩🇪 👨‍👩‍👦 ½ € § ©\u00A0x\n"))
                .isEqualTo("Maxm \u2B21 \u2B21 \u2B21\u2B21 \u2B21\u2B21\u2B21\u2B21\u2B21 0 \u2B21 \u2B21 \u2B21\u2B21a\n");
    }

    @Test
    void lettersOfOtherScriptsAreLetters() {
        assertThat(Anonymizer.anonymize("Привет\n")).isEqualTo("Maxmax\n");
    }

    @Test
    void bulletsThatMarkAListItemStay() {
        assertThat(Anonymizer.anonymize("• One •\n•• Two\n")).isEqualTo("• Max \u2B21\n•• Max\n");
    }

    @Test
    void aTagNamedLikeABuiltInAttributeIsReplaced() {
        String out = Anonymizer.anonymize("include::a.adoc[tag=plus]\n\n// tag::plus[]\nText.\n// end::plus[]\n");
        assertThat(out).doesNotContain("plus");
        String tag = out.substring(out.indexOf("tag=") + 4, out.indexOf(']'));
        assertThat(out).contains("// tag::" + tag + "[]").contains("// end::" + tag + "[]");
    }

    @Test
    void syntaxStays() {
        String source = """
                = Title
                :toc: left
                :my-attr: Secret

                [source,java]
                ----
                int answer = 42; // <1>
                ----
                <1> The answer

                NOTE: See <<intro,the intro>> and {my-attr}.

                [cols="1,2a",options="header"]
                |===
                2+| Spanned | x
                |===
                """;
        String out = Anonymizer.anonymize(source);
        assertThat(out).contains(":toc: left", "[source,java]", "// <1>", "<1> ", "NOTE: ",
                "[cols=\"1,2a\",options=\"header\"]", "2+|", "|===", "----");
        assertThat(out).doesNotContain("Title", "Secret", "answer", "intro", "Spanned", "42");
    }

    @Test
    void aNameIsReplacedTheSameEverywhere() {
        String out = Anonymizer.anonymize("[#install]\n== Install\n\nSee <<install>>.\n");
        String id = out.substring(2, out.indexOf(']'));
        assertThat(out).contains("<<" + id + ">>");
    }

    @Test
    void twoNamesNeverBecomeOne() {
        String out = Anonymizer.anonymize("[[abc]]\nOne.\n\n[[xyz]]\nTwo.\n");
        String[] lines = out.split("\n");
        assertThat(lines[0]).isNotEqualTo(lines[3]);
    }

    @Test
    void urlsKeepTheirScheme() {
        assertThat(Anonymizer.anonymize("https://example.org/a.png[Example]"))
                .startsWith("https://").contains(".png[").doesNotContain("example", "Example");
    }

    @Test
    void anIdIsReplacedEvenWhenItIsSpelledLikeABuiltInAttribute() {
        String out = Anonymizer.anonymize("[[doctype]]\n== Doctype\n\nSee <<doctype>> and {doctype}.\n");
        assertThat(out).doesNotContain("[[doctype]]", "<<doctype>>").contains("{doctype}");
    }

    @Test
    void aTagKeepsItsMarkerAndGetsOneNameThroughout() {
        String out = Anonymizer.anonymize("""
                include::part.adoc[tag=setup]

                ----
                // tag::setup[]
                run it
                // end::setup[]
                ----
                """);
        String tag = out.substring(out.indexOf("tag=") + 4, out.indexOf(']'));
        assertThat(tag).isNotEqualTo("setup");
        assertThat(out).contains("// tag::" + tag + "[]", "// end::" + tag + "[]");
    }
}
