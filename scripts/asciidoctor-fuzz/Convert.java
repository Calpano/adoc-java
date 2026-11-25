import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Our side of fuzz.sh: {@code Convert DOCUMENTS OUT BASE_DIR}. */
public class Convert {

    public static void main(String[] args) throws Exception {
        System.setProperty("user.home", "/home/user");
        ObjectMapper mapper = new ObjectMapper();
        Path base = Path.of(args[2]).toRealPath();
        ObjectNode out = mapper.createObjectNode();
        for (Asciidoctor.Version version : List.of(Asciidoctor.Version.MAIN, Asciidoctor.Version.V2_0)) {
            ArrayNode results = out.putArray(version == Asciidoctor.Version.MAIN ? "main" : "release");
            for (JsonNode doc : mapper.readTree(Path.of(args[0]).toFile())) {
                ObjectNode result = results.addObject();
                ArrayNode log = result.putArray("log");
                String doctype = doc.get("doctype").isNull() ? null : doc.get("doctype").asText();
                try {
                    result.put("html", Asciidoctor.convert(
                            doc.get("source").asText(),
                            Asciidoctor.Options.defaults()
                                    .withAttributes(Map.of("linkcss", ""))
                                    .withSafeLevel(doc.get("safe").asInt())
                                    .withStandalone(doc.get("standalone").asBoolean())
                                    .withBaseDir(base)
                                    .withDoctype(doctype)
                                    .withBackend(doc.get("backend").asText())
                                    .withNow(Instant.EPOCH)
                                    .withVersion(version)
                                    .withLog(m -> log.add(m.toString()))));
                } catch (RuntimeException | StackOverflowError crash) {
                    result.put("html", "CRASH " + crash + " "
                            + Arrays.stream(crash.getStackTrace()).limit(3).toList());
                }
            }
        }
        mapper.writeValue(Path.of(args[1]).toFile(), out);
    }
}
