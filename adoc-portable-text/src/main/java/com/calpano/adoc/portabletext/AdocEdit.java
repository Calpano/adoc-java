package com.calpano.adoc.portabletext;

import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import java.util.List;
import java.util.function.Consumer;

/**
 * Edits Portable Text as AsciiDoc without losing its keys.
 *
 * <p>Reading AsciiDoc makes new keys, so writing a document, changing a word and reading it again looks like a
 * new document. This reads the edited AsciiDoc and gives what is still there the keys that it had, as the same
 * edit in an editor would. Where it is not clear what is still there, it gets a new key rather than a wrong one.
 */
public final class AdocEdit {

    /** Why a node has the key that it has. */
    public enum Basis {
        /** Nothing about it has changed. */
        UNCHANGED,
        /** It is somewhere else. */
        MOVED,
        /** It is one of as many that are there instead of others. */
        SAME_POSITION,
        /** It says much the same. */
        SIMILAR
    }

    /** @param path where it is in the result */
    public record Preserved(String key, Basis basis, String path) {}

    /**
     * @param matched whether keys could be kept at all: not when the stored value is not read back as it is from
     *     the AsciiDoc that is written for it, and so it is not known what the edit was of
     * @param preserved the stored keys that are in the result
     * @param renamed keys that had to change, because a sibling has the same
     * @param hiddenLosses what the AsciiDoc did not show of stored nodes that the result does not have as they were
     * @param adocLosses what the edited AsciiDoc says and the result does not
     */
    public record Report(
            boolean matched,
            List<Preserved> preserved,
            List<String> renamed,
            List<Degradation> hiddenLosses,
            List<Degradation> adocLosses) {}

    /**
     * @param reading how to read the AsciiDoc
     * @param writing how the AsciiDoc that was edited has been written
     * @param onReconciliation is told, once, what became of the keys; or {@code null}
     */
    public record Options(
            AdocToPortableText.Options reading,
            PortableTextToAdoc.Options writing,
            Consumer<Report> onReconciliation) {

        public static Options defaults() {
            return new Options(AdocToPortableText.Options.defaults(), PortableTextToAdoc.Options.defaults(), null);
        }

        public Options withReading(AdocToPortableText.Options it) {
            return new Options(it, writing, onReconciliation);
        }

        public Options withWriting(PortableTextToAdoc.Options it) {
            return new Options(reading, it, onReconciliation);
        }

        public Options withReconciliation(Consumer<Report> it) {
            return new Options(reading, writing, it);
        }
    }

    private AdocEdit() {}

    public static List<Node> apply(List<? extends Node> stored, String editedAdoc) {
        return apply(stored, editedAdoc, Options.defaults());
    }

    /**
     * @param stored what the AsciiDoc was written from
     * @param editedAdoc that AsciiDoc, changed
     */
    public static List<Node> apply(List<? extends Node> stored, String editedAdoc, Options options) {
        return new Reconciling(options, List.copyOf(stored)).apply(editedAdoc);
    }

    /** Keys for new nodes, none of which the stored nodes have. */
    static Keys keys(Options options, List<Node> stored) {
        Keys keys = new Keys(options.reading().keys());
        keys.reserve(Reconciling.keysIn(stored));
        return keys;
    }
}
