package com.calpano.adoc.asciidoctor;

import com.calpano.adoc.js.Host;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.time.Instant;

/** What the engine needs of what it runs on, which here is Node.js or a browser. */
final class Platform {

    record Content(byte[] bytes, String type) {}

    record Time(String date, String year, String time) {}

    private Platform() {}

    static String workingDir() {
        return Host.workingDir();
    }

    static String home() {
        return Host.home();
    }

    static String env(String name) {
        return Host.env(name);
    }

    static boolean isFile(String path) {
        return Host.isFile(path);
    }

    static byte[] readFile(String path) throws IOException {
        byte[] bytes = Host.readFile(path);
        if (bytes == null) {
            throw new IOException(path);
        }
        return bytes;
    }

    static String relativePath(String path, String base) {
        return Host.relativePath(path, base);
    }

    static String absolutePath(Path path) {
        return Host.absolutePath(path.path());
    }

    /** There is no way to do this here without waiting for it, and the engine does not wait. */
    static Content readUri(String uri) throws IOException {
        throw new IOException(uri);
    }

    static String resource(String name) {
        return Resources.get(name);
    }

    static String decode(byte[] data, int from, int to, String charset) throws CharacterCodingException {
        String text = Host.decode(data, from, to, charset == null ? "utf-8" : charset);
        if (text == null) {
            throw new CharacterCodingException();
        }
        return text;
    }

    static String escape(String text) {
        return Host.escape(text);
    }

    static String base64(byte[] data) {
        return Host.base64(data);
    }

    static byte[] fromBase64(String text) {
        byte[] bytes = Host.fromBase64(text);
        if (bytes == null) {
            throw new IllegalArgumentException("not Base64");
        }
        return bytes;
    }

    static String encodeUriComponent(String text) {
        return Host.encodeUriComponent(text);
    }

    static Time time(Instant instant, boolean utc) {
        String[] parts = Host.time(instant == null ? Double.NaN : instant.epochMilli(), utc).split(" ");
        return new Time(parts[0], parts[0].substring(0, parts[0].indexOf('-')), parts[1] + " " + parts[2]);
    }
}
