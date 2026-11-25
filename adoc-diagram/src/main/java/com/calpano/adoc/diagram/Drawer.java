package com.calpano.adoc.diagram;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Draws one kind of diagram. */
interface Drawer {

    /** The formats it can draw, the usual one first. */
    List<String> formats();

    /** What the drawing depends on beside the code, for the cache to notice. */
    Map<String, String> options(Source source);

    /** The code with everything it includes, which is what tells whether a drawing is still current. */
    String prepare(Source source, String code) throws IOException;

    /** Whether it makes the drawing larger itself when there is a scale. */
    default boolean scales() {
        return false;
    }

    byte[] draw(Source source, String code, String format) throws IOException;
}
