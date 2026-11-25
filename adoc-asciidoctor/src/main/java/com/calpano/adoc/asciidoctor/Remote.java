package com.calpano.adoc.asciidoctor;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Reads from the network, for a document that {@code allow-uri-read} lets do so. */
final class Remote {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    record Content(byte[] bytes, String type) {}

    private Remote() {}

    static Content read(String uri) throws IOException {
        try {
            HttpResponse<byte[]> response = CLIENT.send(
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
}
