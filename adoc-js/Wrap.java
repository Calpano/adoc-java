import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Puts scripts into functions, so that their names are not those of the page: {@code java Wrap.java FILE...}. */
public class Wrap {

    private static final String START = "(function(){";

    public static void main(String[] args) throws IOException {
        for (String arg : args) {
            Path file = Path.of(arg);
            String script = Files.readString(file);
            if (!script.startsWith(START)) {
                Files.writeString(file, START + script + "\n}).call(globalThis);\n"
                        + "if(typeof module==='object'&&module.exports)module.exports=globalThis.adoc;\n");
            }
        }
    }
}
