package com.calpano.adoc.html;

/**
 * What {@link HtmlConverter} does with HTML a document brings along: passthrough blocks
 * ({@code ++++}), inline passthroughs, and the URLs of links and images.
 */
public enum PassthroughHtml {

    /**
     * Copied as it is, scripts included, which is what Asciidoctor does. Only for documents trusted
     * as much as code you run.
     */
    RAW,

    /**
     * Made safe to show: no script, event handler or script URL reaches the output. Formatting,
     * links, images, tables and media stay.
     */
    SANITIZED;

    String apply(String html) {
        return this == RAW ? html : HtmlSanitizer.sanitize(html);
    }

    /** Whether a link may go to {@code url}. */
    boolean allowsLink(String url) {
        return this == RAW || HtmlSanitizer.isSafeUrl(url, false);
    }

    /** Whether an image may come from {@code url}. */
    boolean allowsImage(String url) {
        return this == RAW || HtmlSanitizer.isSafeUrl(url, true);
    }
}
