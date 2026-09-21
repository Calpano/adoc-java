package com.calpano.adoc.tck.adapter;

import com.calpano.adoc.asg.AsgProjection;
import com.calpano.adoc.model.Document;
import com.calpano.adoc.parser.Asciidoc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * The CLI the official Eclipse AsciiDoc TCK harness spawns, once per test.
 *
 * <p>The contract is narrow and unforgiving:
 *
 * <ul>
 *   <li>a single JSON request arrives on stdin: {@code {"contents", "path", "type"}}
 *   <li>the ASG JSON goes to stdout, and <strong>nothing else ever does</strong> — a stray
 *       {@code println} fails the test
 *   <li>all diagnostics go to stderr
 * </ul>
 *
 * <p>Location emission is gated by {@code TCK_LOCATIONS}. When the output carries no
 * {@code location} keys at all, the harness compares with locations stripped, which is the
 * intended escape hatch while positions are still being built out.
 */
public final class Main {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Main() {}

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out),
                false, StandardCharsets.UTF_8);
        try {
            String response = handle(System.in, emitLocations());
            out.print(response);
            out.flush();
        } catch (Exception e) {
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    public static boolean emitLocations() {
        return Boolean.parseBoolean(System.getenv().getOrDefault("TCK_LOCATIONS", "false"));
    }

    /** Handles one adapter request. Exposed for testing; the CLI path goes through {@link #main}. */
    public static String handle(InputStream in, boolean emitLocations) throws Exception {
        JsonNode request = MAPPER.readTree(in.readAllBytes());
        String contents = request.path("contents").asText("");
        String path = request.hasNonNull("path") ? request.get("path").asText() : "<stdin>";
        String type = request.path("type").asText("block");

        JsonNode asg;
        if ("inline".equals(type)) {
            asg = AsgProjection.inlines(contents, Asciidoc.inlines(contents), emitLocations);
        } else {
            Document document = Asciidoc.parse(contents, path);
            asg = AsgProjection.document(document, emitLocations);
        }
        return MAPPER.writeValueAsString(asg);
    }
}
