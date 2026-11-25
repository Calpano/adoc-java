package com.calpano.adoc.portabletext;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.portabletext.Node;
import com.calpano.portabletext.PortableText;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Portable Text that is made up, there and back. {@code -Dfuzz.seed=1 -Dfuzz.count=10000} for more. */
class FuzzTest {

    private static final long SEED = Long.getLong("fuzz.seed", 1);
    private static final int COUNT = Integer.getInteger("fuzz.count", 400);

    static final AdocToPortableText.Options BACK = AdocToPortableText.Options.defaults().withSchema(
            AdocSchema.DEFAULT.withStyles("normal", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "lead")
                    .withDecorators("strong", "em", "code", "strike-through", "underline", "highlight", "subscript",
                            "superscript", "custom-mark"));

    @Test
    @DisplayName("what is written is read back as it was, and written again the same")
    void thereAndBack() {
        List<String> bad = new ArrayList<>();
        int altered = 0;
        for (long seed = SEED; seed < SEED + COUNT; seed++) {
            List<Node> nodes = new RandomText(seed).nodes(0);
            List<String> lost = new ArrayList<>();
            String adoc = PortableTextToAdoc.convert(nodes, PortableTextToAdoc.Options.defaults()
                    .withDegradations(report -> lost.add(report.message())));
            altered += lost.isEmpty() ? 0 : 1;
            List<Node> back = AdocToPortableText.convert(adoc, BACK);
            boolean same = lost.isEmpty() ? Canonical.same(nodes, back) : true;
            // What is altered is written as well as it can be, which is not the best way to write what is read then.
            // Nor is it where a note has to say what the text is.
            boolean fixpoint = !lost.isEmpty() || adoc.contains("<!--pt:") || withoutKeys(PortableTextToAdoc.convert(back)).equals(withoutKeys(adoc));
            if (!same || !fixpoint) {
                bad.add("seed " + seed + (same ? " (second time)" : "") + "\n" + adoc + "\n--- second\n"
                        + PortableTextToAdoc.convert(back) + "\n--- nodes\n" + diff(nodes, back));
            }
        }
        System.out.println("fuzz: " + COUNT + " documents, " + altered + " with losses, " + bad.size() + " bad");
        assertThat(bad.stream().limit(Integer.getInteger("fuzz.show", 3)).toList()).isEmpty();
    }

    /** Objects that are written as JSON get a key when they are read. */
    private static String withoutKeys(String adoc) {
        return adoc.replaceAll("\"_key\":\"[^\"]*\",", "");
    }

    /** The innermost values that differ. */
    private static String difference(Object a, Object b) {
        if (a instanceof List<?> x && b instanceof List<?> y && x.size() == y.size()) {
            for (int i = 0; i < x.size(); i++) {
                if (!java.util.Objects.equals(x.get(i), y.get(i))) {
                    return difference(x.get(i), y.get(i));
                }
            }
        }
        if (a instanceof java.util.Map<?, ?> x && b instanceof java.util.Map<?, ?> y && x.keySet().equals(y.keySet())) {
            for (Object key : x.keySet()) {
                if (!java.util.Objects.equals(x.get(key), y.get(key))) {
                    return key + " " + difference(x.get(key), y.get(key));
                }
            }
        }
        return "\n" + a + "\n" + b;
    }

    static String diff(List<Node> a, List<Node> b) {
        List<Node> x = Canonical.of(a);
        List<Node> y = Canonical.of(b);
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            if (i >= x.size() || i >= y.size()
                    || !PortableText.withoutKeys(x.get(i)).equals(PortableText.withoutKeys(y.get(i)))) {
                return i + " " + difference(i < x.size() ? PortableText.withoutKeys(x.get(i)) : "-",
                        i < y.size() ? PortableText.withoutKeys(y.get(i)) : "-");
            }
        }
        return "";
    }
}
