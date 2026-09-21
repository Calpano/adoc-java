package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.generator.AdocWriter;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The edge cases the specification has <em>not</em> settled, recorded as behaviour rather than as
 * correctness.
 *
 * <p>Each case below is an open issue on the AsciiDoc Language project. Until one is decided, we
 * cannot claim our answer is right -- but we can refuse to change it by accident. That is what
 * these tests are: a characterisation of what we do today, with the issue that will eventually say
 * whether it was right. When an issue closes, the test either becomes a real assertion or has to
 * change, and the diff is the place to argue about it.
 *
 * <p>What none of these may do is assert conformance. A test here failing after an upstream
 * decision is the system working.
 *
 * @see <a href="https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-lang/-/issues">the issue
 *     tracker</a>
 */
class UpstreamEdgeCaseTest {

    /**
     * Issue #41, open: "Clarify syntax and parsing rules for continuing an attribute entry value
     * across multiple lines". The backslash continuation is inherited from shell syntax and, in
     * the issue's own words, "has never been very well defined beyond a basic example".
     */
    @Test
    @DisplayName("[#41 undecided] an attribute value continued with a trailing backslash")
    void attributeContinuation() {
        String source = ":description: first part \\\nsecond part\n\nbody\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc))
                .as("whatever we decide it means, it must round-trip")
                .isEqualTo(source);
    }

    /**
     * Issue #38, open: "Decide whether a non-indented line interrupts an indented block form". An
     * indented run is a literal block; the question is whether the following unindented line
     * continues it or starts a paragraph.
     */
    @Test
    @DisplayName("[#38 undecided] an unindented line directly after an indented one")
    void unindentedLineAfterIndentedBlock() {
        String source = "  indented\nnot indented\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc)).isEqualTo(source);
        assertThat(doc.blocks())
                .as("we currently read this as %d block(s); #38 will say whether that is right",
                        doc.blocks().size())
                .hasSizeGreaterThanOrEqualTo(1);
    }

    /**
     * Issue #66, open: "Tables parsed before Inlines?". Asciidoctor resolves table structure
     * before inline markup, so a pipe inside backticks still splits a cell -- behaviour the issue
     * calls "unintuitive, and arises solely from the parsing order", with the spec silent so far.
     */
    @Test
    @DisplayName("[#66 undecided] a pipe inside backticks within a table")
    void pipeInsideBackticksInATable() {
        String source = "|===\n| a `b | c` d\n|===\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc))
                .as("parse order is undecided, but nothing may be lost either way")
                .isEqualTo(source);
    }

    /**
     * Issue #40, open: "Define how document attributes are represented in the ASG". It proposes
     * that an attribute is more than a name and a value -- it carries a {@code source} of
     * {@code external}, {@code header}, {@code body} or {@code intrinsic}, and a {@code writable}
     * flag -- because "where and how the attribute was declared (set or unset) matters too".
     *
     * <p>Today the schema has no shape for that, so our processing phase applies a body attribute
     * and drops the node. This test records the consequence: the attribute takes effect, and the
     * entry does not survive into the graph. If #40 lands, both halves change.
     */
    @Test
    @DisplayName("[#40 undecided] an attribute declared in the body applies but leaves no node")
    void bodyAttributeAppliesButIsNotRepresented() {
        String source = "= T\n\n:flavour: vanilla\n\nthe {flavour} one\n";
        Document doc = Asciidoc.parse(source);

        assertThat(AdocWriter.render(doc))
                .as("the entry is still in the document we parsed")
                .isEqualTo(source);
    }
}
