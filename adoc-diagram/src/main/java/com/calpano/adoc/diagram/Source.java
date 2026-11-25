package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Attrs;
import com.calpano.adoc.asciidoctor.Block;
import com.calpano.adoc.asciidoctor.Node;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A diagram in a document: its attributes, and where it is.
 *
 * @param type {@code plantuml}, {@code salt} or {@code graphviz}
 * @param parent where the diagram is
 * @param attributes the attributes of the block or macro; what is used up is taken out
 * @param file the file it is in, or {@code null}
 */
record Source(String type, Block parent, Attrs attributes, Path file) {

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
    Path baseDir() {
        if (file != null) {
            return file.getParent();
        }
        String docdir = documentAttr("docdir");
        return Path.of(docdir == null ? "" : docdir).toAbsolutePath().normalize();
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
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    String checksum(String code) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(code.getBytes(StandardCharsets.UTF_8));
            attributes.forEach((name, value) -> {
                md5.update(name.getBytes(StandardCharsets.UTF_8));
                if (value != null) {
                    md5.update(value.toString().getBytes(StandardCharsets.UTF_8));
                }
            });
            return type + "-md5-" + HexFormat.of().formatHex(md5.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** An executable that an attribute names, or that is on the {@code PATH}; {@code null} for none. */
    Path command(String name, String... attributeNames) {
        for (String attributeName : attributeNames) {
            String given = documentAttr(attributeName);
            if (given != null && Files.isExecutable(Path.of(given).toAbsolutePath())) {
                return Path.of(given).toAbsolutePath();
            }
        }
        String path = System.getenv("PATH");
        for (String dir : path == null ? new String[0] : path.split(File.pathSeparator)) {
            for (String candidate : new String[] {name, name + ".exe"}) {
                Path executable = Path.of(dir, candidate);
                if (Files.isRegularFile(executable) && Files.isExecutable(executable)) {
                    return executable;
                }
            }
        }
        return null;
    }

    static boolean trusted(Node node) {
        return node.document().safe() < com.calpano.adoc.asciidoctor.Asciidoctor.SafeMode.SECURE.level();
    }
}
