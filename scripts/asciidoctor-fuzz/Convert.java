import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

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
                String doctype = doc.get("doctype").isNull() ? null : doc.get("doctype").asString();
                try {
                    result.put("html", Asciidoctor.convert(
                            doc.get("source").asString(),
                            Asciidoctor.Options.defaults()
                                    .withAttributes(Map.of("linkcss", ""))
                                    .withSafeLevel(doc.get("safe").asInt())
                                    .withStandalone(doc.get("standalone").asBoolean())
                                    .withBaseDir(base)
                                    .withDoctype(doctype)
                                    .withBackend(doc.get("backend").asString())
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
