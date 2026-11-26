package com.calpano.adoc.features;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Each example of {@code docs/adoc-features.adoc} uses the feature it is the example of. */
class FeatureScanTest {

    private static final Pattern FEATURE = Pattern.compile(
            "\\[\\[([\\w-]+)]]\\n=== .*?\\n(?:.*\\n)*?\\[source,asciidoc]\\n------\\n((?:.*\\n)*?)------\\n");

    private static Map<String, String> examples() throws IOException {
        String text = Files.readString(Path.of("../docs/adoc-features.adoc"));
        Map<String, String> examples = new LinkedHashMap<>();
        for (String section : text.split("(?=\\[\\[[\\w-]+]]\\n===? )")) {
            Matcher matcher = FEATURE.matcher(section);
            if (matcher.lookingAt()) {
                // Directives are escaped in the list, so that they are shown rather than run.
                examples.put(matcher.group(1), matcher.group(2).replaceAll("(?m)^\\\\(include|ifdef|ifndef|ifeval|endif)::", "$1::"));
            }
        }
        return examples;
    }

    @Test
    void everyExampleShowsItsFeature() throws IOException {
        Map<String, String> examples = examples();
        assertThat(examples).hasSizeGreaterThan(60);
        List<String> missed = new ArrayList<>();
        examples.forEach((id, example) -> {
            Map<String, Integer> found = FeatureScan.scan(example, null);
            if (!found.containsKey(id)) {
                missed.add(id + " in " + found.keySet());
            }
        });
        assertThat(missed).isEmpty();
    }

    @Test
    void everyFeatureIsInTheList() throws IOException {
        String text = Files.readString(Path.of("../docs/adoc-features.adoc"));
        for (String id : FeatureScan.FEATURES) {
            assertThat(text).contains("[[" + id + "]]");
        }
    }

    @Test
    void whatIsInAListingIsNotCounted() {
        String document = """
                = Doc
                :toc:

                Plain *bold* text with a https://x.org[link] and https://bare.org.

                ----
                // not a comment
                {not-a-ref} &amp; (C) --> +pass+
                ----

                * item
                +
                attached
                """;
        assertThat(FeatureScan.scan(document, null)).containsOnlyKeys("document-title", "attribute-entries", "toc",
                "paragraphs", "listing-blocks", "unordered-lists", "list-continuation", "strong-emphasis-code", "links",
                "autolinks");
    }

    @Test
    void plainTextIsOnlyAParagraph() {
        assertThat(FeatureScan.scan("Just text.", null)).containsOnlyKeys("paragraphs");
    }
}
