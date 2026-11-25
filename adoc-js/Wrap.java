import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Puts a script into a function, so that its names are not those of the page: {@code java Wrap.java FILE}. */
public class Wrap {

    private static final String START = "(function(){";

    public static void main(String[] args) throws IOException {
        Path file = Path.of(args[0]);
        String script = Files.readString(file);
        if (!script.startsWith(START)) {
            Files.writeString(file, START + script + "\n}).call(globalThis);\n"
                    + "if(typeof module==='object'&&module.exports)module.exports=globalThis.adoc;\n");
        }
    }
}
