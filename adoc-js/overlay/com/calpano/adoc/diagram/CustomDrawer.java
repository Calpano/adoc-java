package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Extensions;
import com.calpano.adoc.js.DiskHost;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import jsinterop.annotations.JsFunction;

/** Draws with a function that is given, such as one that has PlantUML or Mermaid in JavaScript. */
public final class CustomDrawer implements Drawer {

    /** Gives the text of an SVG, or bytes. */
    @JsFunction
    public interface Draw {
        Object draw(String code, String format, String type);
    }

    private final String type;
    private final Draw draw;

    private CustomDrawer(String type, Draw draw) {
        this.type = type;
        this.draw = draw;
    }

    public static void register(Extensions extensions, String type, Draw draw) {
        Diagrams.register(extensions, type, new CustomDrawer(type, draw));
    }

    @Override
    public List<String> formats() {
        return List.of("svg", "png");
    }

    @Override
    public Map<String, String> options(Source source) {
        return Map.of();
    }

    @Override
    public String prepare(Source source, String code) {
        return code;
    }

    @Override
    public byte[] draw(Source source, String code, String format) throws IOException {
        byte[] drawn = DiskHost.bytes(draw.draw(code, format, type));
        if (drawn == null) {
            throw new IOException("nothing was drawn");
        }
        return drawn;
    }
}
