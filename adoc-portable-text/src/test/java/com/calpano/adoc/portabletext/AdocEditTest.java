package com.calpano.adoc.portabletext;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.Span;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AdocEditTest {

    private static final String DOCUMENT = """
            = Title

            First paragraph with a https://x.org[link] in it.

            * one
            * two

            == Section

            Another one here.

            |===
            |a |b
            |===

            NOTE: Hello there.""";

    private final List<Node> stored =
            AdocToPortableText.convert(DOCUMENT, AdocToPortableText.Options.defaults().withKeys(Keys.counting()));
    private AdocEdit.Report report;

    private List<Node> edit(List<Node> nodes, UnaryOperator<String> edit) {
        String adoc = PortableTextToAdoc.convert(nodes);
        String edited = edit.apply(adoc);
        return AdocEdit.apply(nodes, edited, AdocEdit.Options.defaults().withReconciliation(it -> report = it));
    }

    private static List<String> keys(List<Node> nodes) {
        return nodes.stream().map(Node::key).toList();
    }

    @Test
    @DisplayName("without an edit everything stays as it is stored, to the byte")
    void noEdit() {
        assertThat(PortableText.write(edit(stored, it -> it))).isEqualTo(PortableText.write(stored));
        assertThat(report.matched()).isTrue();
        assertThat(report.renamed()).isEmpty();
    }

    @Test
    @DisplayName("a typo is a change of the text of a span")
    void typo() {
        List<Node> edited = edit(stored, it -> it.replace("First paragraph", "First paragraf"));
        assertThat(PortableText.write(edited)).isEqualTo(PortableText.write(stored).replace("First paragraph", "First paragraf"));
    }

    @Test
    void link() {
        List<Node> edited = edit(stored, it -> it.replace("x.org", "y.org"));
        assertThat(PortableText.write(edited)).isEqualTo(PortableText.write(stored).replace("x.org", "y.org"));
    }

    @Test
    void cell() {
        List<Node> edited = edit(stored, it -> it.replace("|a |b", "|a |changed"));
        assertThat(PortableText.write(edited)).isEqualTo(PortableText.write(stored).replace("\"b\"", "\"changed\""));
    }

    @Test
    @DisplayName("a block that is new has a new key, and others keep theirs")
    void insertAndDelete() {
        List<Node> inserted = edit(stored, it -> it.replace("First", "New.\n\nFirst"));
        List<String> before = new ArrayList<>(keys(stored));
        List<String> after = new ArrayList<>(keys(inserted));
        assertThat(after.remove(1)).isNotIn(before);
        assertThat(after).isEqualTo(before);
        before.remove(3);
        assertThat(keys(edit(stored, it -> it.replace("\n* two", "")))).isEqualTo(before);
    }

    @Test
    void move() {
        List<Node> moved = edit(stored, it -> it.replace("* one\n* two", "* two\n* one"));
        List<String> before = new ArrayList<>(keys(stored));
        before.add(2, before.remove(3));
        assertThat(keys(moved)).isEqualTo(before);
        assertThat(report.preserved()).extracting(AdocEdit.Preserved::basis).contains(AdocEdit.Basis.MOVED);
    }

    @Test
    @DisplayName("the first part of what is split keeps the key, and so does what is merged")
    void splitAndMerge() {
        List<Node> split = edit(stored, it -> it.replace(" with a", ".\n\nWith a"));
        assertThat(split.get(1).key()).isEqualTo(stored.get(1).key());
        assertThat(keys(split)).hasSize(stored.size() + 1).containsAll(keys(stored));
        List<Node> merged = edit(split, it -> it.replace(".\n\nWith a", " with a"));
        assertThat(merged.get(1).key()).isEqualTo(stored.get(1).key());
    }

    @Test
    @DisplayName("what AsciiDoc does not show stays")
    void hidden() {
        Block block = Block.of("normal", new Span("s1", "a ", List.of()), new Span("s2", "commented", List.of("c")),
                        new Span("s3", " text", List.of(), Map.of("x", 1)))
                .withKey("b").with("alignment", "center")
                .withMarkDefs(List.of(new ObjectNode("comment", "c", Map.of("text", "?"))));
        Block other = Block.of("normal", new Span("s4", "Other", List.of())).withKey("o");
        List<Node> nodes = List.of(block, other);
        assertThat(edit(nodes, it -> it.replace("Other", "Else"))).first().isEqualTo(block);
        assertThat(report.hiddenLosses()).isEmpty();
        Block changed = (Block) edit(nodes, it -> it.replace(" text", " words")).getFirst();
        assertThat(changed.key()).isEqualTo("b");
        assertThat(changed.more()).isEqualTo(Map.of("alignment", "center"));
        assertThat(edit(nodes, it -> it.substring(it.indexOf("\n\n") + 2))).containsExactly(other);
    }

    @Test
    void losses() {
        AdocEdit.apply(stored, PortableTextToAdoc.convert(stored) + "\n\n[.x]\nMore", AdocEdit.Options.defaults()
                .withReading(AdocToPortableText.Options.defaults().withSchema(AdocSchema.DEFAULT.without("attributes")))
                .withReconciliation(it -> report = it));
        assertThat(report.adocLosses()).extracting(Degradation::type).containsExactly(Degradation.Type.ROLE_DROPPED);
    }

    @Test
    @DisplayName("edits at random: the content is what reading gives, and keys are distinct")
    void random() {
        for (long seed = 0; seed < Integer.getInteger("fuzz.count", 300); seed++) {
            Random random = new Random(seed);
            List<Node> nodes = withKeys(new RandomText(seed).nodes(0));
            List<String> blocks = new ArrayList<>(List.of(PortableTextToAdoc.convert(nodes).split("\n\n")));
            for (int i = random.nextInt(3); i >= 0 && !blocks.isEmpty(); i--) {
                int at = random.nextInt(blocks.size());
                switch (random.nextInt(4)) {
                    case 0 -> blocks.remove(at);
                    case 1 -> blocks.add(at, "New words " + seed);
                    case 2 -> blocks.add(random.nextInt(blocks.size()), blocks.remove(at));
                    default -> blocks.set(at, blocks.get(at).replaceFirst("plain", "fancy"));
                }
            }
            String adoc = String.join("\n\n", blocks);
            AdocEdit.Options options = AdocEdit.Options.defaults()
                    .withReading(FuzzTest.BACK).withReconciliation(it -> report = it);
            List<Node> edited = AdocEdit.apply(nodes, adoc, options);
            if (report.matched() && PortableTextToAdoc.convert(nodes).equals(PortableTextToAdoc.convert(Canonical.of(nodes)))) {
                String difference = FuzzTest.diff(shown(AdocToPortableText.convert(adoc, FuzzTest.BACK)), shown(edited));
                assertThat(difference).as("seed " + seed + "\n" + adoc).isEmpty();
            }
            Set<String> keys = new HashSet<>();
            for (Node node : edited) {
                assertThat(node.key() == null || keys.add(node.key())).as("seed " + seed).isTrue();
            }
        }
    }

    /** What AsciiDoc shows of it: as it is written and read again. */
    private static List<Node> shown(List<Node> nodes) {
        return AdocToPortableText.convert(PortableTextToAdoc.convert(Canonical.of(nodes)), FuzzTest.BACK);
    }

    private static List<Node> withKeys(List<Node> nodes) {
        List<Node> keyed = new ArrayList<>();
        nodes.forEach(node -> keyed.add(node.withKey("n" + keyed.size())));
        return keyed;
    }
}
