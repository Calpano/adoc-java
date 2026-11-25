package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Attrs;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Node;
import java.io.IOException;

/**
 * A diagram in a document: its attributes, and where it is.
 *
 * @param type {@code plantuml}, {@code salt}, {@code graphviz} or {@code mermaid}
 * @param parent where the diagram is
 * @param attributes the attributes of the block or macro; what is used up is taken out
 * @param file the file it is in, or {@code null}
 */
record Source(String type, Block parent, Attrs attributes, String file) {

    /** The attribute here, or with the type in front on the document. */
    String attr(String name) {
        String own = attributes.str(name);
        return own != null ? own : inherited(type + "-" + name);
    }

    /** The attribute here, or on the document with the type or {@code diagram} in front. */
    String globalAttr(String name) {
        String value = attr(name);
        return value != null ? value : inherited("diagram-" + name);
    }

    /** The attribute here, or of that name on the document. */
    String documentAttr(String name) {
        String own = attributes.str(name);
        return own != null ? own : inherited(name);
    }

    boolean option(String name) {
        return attr(name + "-option") != null;
    }

    boolean globalOption(String name) {
        return globalAttr(name + "-option") != null;
    }

    String inherited(String name) {
        return parent.attr(name, null, name);
    }

    /** Where the paths in the diagram start. */
    String baseDir() {
        if (file != null) {
            return file.substring(0, file.lastIndexOf('/'));
        }
        String docdir = documentAttr("docdir");
        return Disk.absolute(docdir == null ? "" : docdir);
    }

    /** What the image is called, without its extension. */
    String imageName(String checksum) {
        String target = attr("target");
        if (target != null) {
            return target;
        }
        if (file == null) {
            return "diag-" + checksum;
        }
        String name = file.substring(file.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    String checksum(String code) {
        StringBuilder all = new StringBuilder(code);
        attributes.forEach((name, value) -> {
            all.append(name);
            if (value != null) {
                all.append(value);
            }
        });
        return type + "-md5-" + Disk.md5(all.toString());
    }

    /** An executable that an attribute names, or that is on the {@code PATH}; {@code null} for none. */
    String command(String name, String... attributeNames) {
        for (String attributeName : attributeNames) {
            String given = documentAttr(attributeName);
            if (given != null && !given.isEmpty() && Disk.isExecutable(Disk.absolute(given))) {
                return Disk.absolute(given);
            }
        }
        String path = Disk.env("PATH");
        for (String dir : path == null ? new String[0] : path.split(Disk.pathSeparator())) {
            for (String candidate : new String[] {name, name + ".exe", name + ".cmd"}) {
                if (!dir.isEmpty() && Disk.isExecutable(dir + "/" + candidate)) {
                    return dir + "/" + candidate;
                }
            }
        }
        return null;
    }

    String requiredCommand(String name, String... attributeNames) throws IOException {
        String command = command(name, attributeNames);
        if (command == null) {
            throw new IOException("Could not find the '" + name + "' executable in PATH; add it to the PATH or specify its "
                    + "location using the '" + attributeNames[0] + "' document attribute");
        }
        return command;
    }

    static boolean trusted(Node node) {
        return node.document().safe() < com.calpano.adoc.asciidoctor.Asciidoctor.SafeMode.SECURE.level();
    }
}
