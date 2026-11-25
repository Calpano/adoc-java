package com.calpano.adoc.diagram;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A drawing, and how large it is in pixels; {@code null} where it does not say. */
record Image(byte[] bytes, Double width, Double height) {

    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->\\s*", Pattern.DOTALL);
    private static final Pattern ROOT = Pattern.compile("<svg\\b[^>]*>");
    private static final Pattern LENGTH = Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s*([a-zA-Z]+)?\\s*$");
    private static final Pattern VIEW_BOX = Pattern.compile(
            "^\\s*(-?\\d+(?:\\.\\d+)?)\\s*(-?\\d+(?:\\.\\d+)?)\\s*(\\d+(?:\\.\\d+)?)\\s*(\\d+(?:\\.\\d+)?)\\s*$");

    /** @param optimise whether to leave out the comments of an SVG */
    static Image of(byte[] bytes, String format, boolean optimise) throws IOException {
        if (!format.equals("svg")) {
            return png(bytes);
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        return svg(optimise ? COMMENT.matcher(text).replaceAll("") : text);
    }

    private static Image png(byte[] bytes) throws IOException {
        if (bytes.length < 24 || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P') {
            throw new IOException("Invalid PNG signature");
        }
        ByteBuffer header = ByteBuffer.wrap(bytes, 16, 8);
        return new Image(bytes, (double) header.getInt(), (double) header.getInt());
    }

    private static Image svg(String text) throws IOException {
        Matcher root = ROOT.matcher(text);
        if (!root.find()) {
            throw new IOException("not an SVG");
        }
        Double width = pixels(attribute(root.group(), "width"));
        Double height = pixels(attribute(root.group(), "height"));
        if (width == null || height == null) {
            width = height = null;
        }
        String viewBox = attribute(root.group(), "viewBox");
        Matcher box = viewBox == null ? null : VIEW_BOX.matcher(viewBox);
        if (width == null && box != null && box.find()) {
            width = Double.parseDouble(box.group(3)) - Double.parseDouble(box.group(1));
            height = Double.parseDouble(box.group(4)) - Double.parseDouble(box.group(2));
        }
        StringBuilder more = new StringBuilder();
        if (attribute(root.group(), "xmlns") == null) {
            more.append(" xmlns=\"http://www.w3.org/2000/svg\"");
        }
        if (attribute(root.group(), "preserveAspectRatio") == null) {
            more.append(" preserveAspectRatio=\"xMidYMid meet\"");
        }
        if (viewBox == null && width != null) {
            more.append(" viewBox=\"0 0 ").append(width).append(' ').append(height).append('"');
        }
        String patched = new StringBuilder(text).insert(root.end() - 1, more).toString();
        return new Image(patched.getBytes(StandardCharsets.UTF_8), width, height);
    }

    private static String attribute(String tag, String name) {
        Matcher m = Pattern.compile("\\s" + name + "=(?:\"([^\"]*)\"|'([^']*)')").matcher(tag);
        return !m.find() ? null : m.group(1) != null ? m.group(1) : m.group(2);
    }

    private static Double pixels(String length) {
        Matcher m = length == null ? null : LENGTH.matcher(length);
        return m == null || !m.find() ? null : Double.parseDouble(m.group(1)) * ("pt".equals(m.group(2)) ? 1.33 : 1);
    }
}
