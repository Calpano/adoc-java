package com.calpano.adoc.model;

import java.util.List;

/**
 * Where a cross reference goes, taken apart.
 *
 * <p>{@code <<id>>} points into this document and {@code <<other.adoc#id>>} into another one, and
 * only the target's spelling says which. The rules are Asciidoctor's and recorded in
 * {@code spec/cross-references.adoc}; the one place we differ is named there.
 *
 * @param path the file, without its extension when that is AsciiDoc's, or {@code null} when the
 *     target is in this document
 * @param toSource whether {@code path} names an AsciiDoc source, whose link goes to its rendering
 * @param fragment the id, or {@code null} for the whole file
 */
public record XrefTarget(String path, boolean toSource, String fragment) {

    private static final List<String> EXTENSIONS =
            List.of(".adoc", ".asciidoc", ".asc", ".ad", ".txt");

    public static XrefTarget of(Inline.Ref ref) {
        String target = ref.target();
        boolean macro = ref.form() == RefForm.MACRO;
        int hash = target.indexOf('#');
        if (hash == 0) {
            return new XrefTarget(null, false, target.substring(1));
        }
        if (hash > 0) {
            String path = target.substring(0, hash);
            String fragment = hash + 1 < target.length() ? target.substring(hash + 1) : null;
            if (!macro) {
                // The shorthand with a # always means a document, whatever its extension.
                return new XrefTarget(withoutExtension(path), true, fragment);
            }
            if (path.endsWith(".adoc")) {
                return new XrefTarget(withoutExtension(path), true, fragment);
            }
            return new XrefTarget(path, !hasExtension(path), fragment);
        }
        if (target.endsWith(".adoc")) {
            return new XrefTarget(withoutExtension(target), true, null);
        }
        return macro && hasExtension(target)
                ? new XrefTarget(target, false, null)
                : new XrefTarget(null, false, target);
    }

    /** {@code path} without the extension of an AsciiDoc file, or as it is. */
    public static String withoutExtension(String path) {
        for (String extension : EXTENSIONS) {
            if (path.endsWith(extension)) {
                return path.substring(0, path.length() - extension.length());
            }
        }
        return path;
    }

    private static boolean hasExtension(String path) {
        return path.lastIndexOf('.') > path.lastIndexOf('/');
    }
}
