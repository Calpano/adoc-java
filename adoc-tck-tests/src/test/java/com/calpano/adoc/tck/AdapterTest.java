package com.calpano.adoc.tck;

import static org.assertj.core.api.Assertions.assertThat;

import com.calpano.adoc.tck.adapter.Main;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The TCK adapter's wire contract: one JSON request in, one ASG JSON document out. */
class AdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode request(String json, boolean locations) throws Exception {
        String response =
                Main.handle(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), locations);
        return MAPPER.readTree(response);
    }

    @Test
    @DisplayName("a block request yields a document node")
    void blockRequest() throws Exception {
        JsonNode asg =
                request("{\"contents\":\"A paragraph.\\n\",\"path\":\"t.adoc\",\"type\":\"block\"}", false);
        assertThat(asg.get("name").asString()).isEqualTo("document");
        assertThat(asg.get("blocks").get(0).get("name").asString()).isEqualTo("paragraph");
    }

    @Test
    @DisplayName("an inline request yields a bare array, not a document")
    void inlineRequest() throws Exception {
        JsonNode asg = request("{\"contents\":\"plain text\",\"type\":\"inline\"}", false);
        assertThat(asg.isArray()).isTrue();
        assertThat(asg.get(0).get("name").asString()).isEqualTo("text");
        assertThat(asg.get(0).get("value").asString()).isEqualTo("plain text");
    }

    @Test
    @DisplayName("an inline request parses markup, not just text")
    void inlineMarkupRequest() throws Exception {
        JsonNode asg = request("{\"contents\":\"*s*\\n\",\"type\":\"inline\"}", false);
        assertThat(asg.get(0).get("name").asString()).isEqualTo("span");
        assertThat(asg.get(0).get("variant").asString()).isEqualTo("strong");
        assertThat(asg.get(0).get("form").asString()).isEqualTo("constrained");
        assertThat(asg.get(0).get("inlines").get(0).get("value").asString()).isEqualTo("s");
    }

    @Test
    @DisplayName("a missing type defaults to a document parse")
    void defaultsToBlock() throws Exception {
        assertThat(request("{\"contents\":\"text\\n\"}", false).get("name").asString())
                .isEqualTo("document");
    }

    @Test
    @DisplayName("locations are emitted only when asked for")
    void locationsAreGated() throws Exception {
        assertThat(request("{\"contents\":\"text\\n\",\"type\":\"block\"}", false).toString())
                .doesNotContain("location");
        assertThat(request("{\"contents\":\"text\\n\",\"type\":\"block\"}", true).toString())
                .contains("location");
    }
}
