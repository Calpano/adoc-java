package com.calpano.adoc.asciidoctor;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

/** What the engine needs of what it runs on. There is another one for JavaScript, in {@code adoc-js}. */
final class Platform {

    /** From the network. */
    record Content(byte[] bytes, String type) {}

    /** A point in time, as the document says it. */
    record Time(String date, String year, String time) {}

    /** Made when something is read from the network, and not before. */
    private static final class Network {
        static final HttpClient CLIENT = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    private Platform() {}

    static String workingDir() {
        return System.getProperty("user.dir").replace('\\', '/');
    }

    static String home() {
        return System.getProperty("user.home");
    }

    static String env(String name) {
        return System.getenv(name);
    }

    static boolean isFile(String path) {
        return Files.isRegularFile(Path.of(path));
    }

    static byte[] readFile(String path) throws IOException {
        return Files.readAllBytes(Path.of(path));
    }

    /** The path from one directory to another, both absolute. */
    static String relativePath(String path, String base) {
        return Path.of(base).relativize(Path.of(path)).toString().replace('\\', '/');
    }

    static String absolutePath(Path path) {
        return path.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    static Content readUri(String uri) throws IOException {
        try {
            HttpResponse<byte[]> response = Network.CLIENT.send(
                    HttpRequest.newBuilder(URI.create(uri)).timeout(Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() / 100 != 2) {
                throw new IOException(uri + ": " + response.statusCode());
            }
            String type = response.headers().firstValue("content-type").orElse("application/octet-stream");
            return new Content(response.body(), type.split(";", 2)[0].strip());
        } catch (IllegalArgumentException notHttp) {
            throw new IOException(notHttp);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    /** A file that comes with the engine. */
    static String resource(String name) {
        try (InputStream in = Platform.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** @param charset a name; an unknown one, or {@code null}, stands for UTF-8 */
    static String decode(byte[] data, int from, int to, String charset) throws CharacterCodingException {
        Charset known = StandardCharsets.UTF_8;
        try {
            known = charset == null ? known : Charset.forName(charset);
        } catch (IllegalArgumentException unknown) {
            // UTF-8, then.
        }
        return known.newDecoder().decode(ByteBuffer.wrap(data, from, to - from)).toString();
    }

    /** The text with the characters that mean something in XML replaced. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String base64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    static byte[] fromBase64(String text) {
        return Base64.getMimeDecoder().decode(text);
    }

    static String encodeUriComponent(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~");
    }

    /** @param instant when, or {@code null} for now; @param utc whether to say it in UTC rather than here */
    static Time time(Instant instant, boolean utc) {
        ZonedDateTime time = instant == null
                ? ZonedDateTime.now() : instant.atZone(utc ? ZoneOffset.UTC : ZoneId.systemDefault());
        return new Time(time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")), String.valueOf(time.getYear()),
                time.format(DateTimeFormatter.ofPattern("HH:mm:ss ")) + (time.getOffset().getTotalSeconds() == 0
                        ? "UTC" : time.format(DateTimeFormatter.ofPattern("xx"))));
    }
}
