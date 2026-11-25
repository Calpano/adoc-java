package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;

/** Files, commands and checksums. There is another one for JavaScript, in {@code adoc-js}. */
final class Disk {

    /** What a command has written, to both outputs where {@code out} is asked to hold them. */
    record Result(int status, byte[] out, String messages) {}

    private Disk() {}

    /** Whether there are files; a browser has none. */
    static boolean present() {
        return true;
    }

    static boolean isFile(String path) {
        return Files.isRegularFile(Path.of(path));
    }

    static byte[] read(String path) throws IOException {
        return Files.readAllBytes(Path.of(path));
    }

    /** The text of a file, in any encoding that documents may have. */
    static String text(String path) throws IOException {
        return Asciidoctor.decode(Files.readAllBytes(Path.of(path)));
    }

    /** Writes a file, and makes the directories it is in. */
    static void write(String path, byte[] bytes) throws IOException {
        Files.createDirectories(Path.of(path).getParent());
        Files.write(Path.of(path), bytes);
    }

    static void copy(String from, String to) throws IOException {
        Files.createDirectories(Path.of(to).getParent());
        Files.copy(Path.of(from), Path.of(to), StandardCopyOption.REPLACE_EXISTING);
    }

    static void delete(String path) throws IOException {
        Files.deleteIfExists(Path.of(path));
    }

    /** When a file was changed, in milliseconds. */
    static double modified(String path) throws IOException {
        return Files.getLastModifiedTime(Path.of(path)).toMillis();
    }

    static String absolute(String path) {
        return posix(Path.of(path).toAbsolutePath().normalize());
    }

    static String resolve(String dir, String path) {
        return posix(Path.of(dir).resolve(path));
    }

    static String relative(String path, String dir) {
        return posix(Path.of(dir).relativize(Path.of(path)));
    }

    private static String posix(Path path) {
        return path.toString().replace('\\', '/');
    }

    /** The name of a new empty file, which goes when it is deleted. */
    static String temporary(String suffix) throws IOException {
        return posix(Files.createTempFile("adoc", suffix));
    }

    static boolean isExecutable(String path) {
        return Files.isRegularFile(Path.of(path)) && Files.isExecutable(Path.of(path));
    }

    static String env(String name) {
        return System.getenv(name);
    }

    static String pathSeparator() {
        return File.pathSeparator;
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static String fromUtf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static String md5(String text) {
        return HexFormat.of().formatHex(digest(text));
    }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("MD5").digest(utf8(text));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static byte[] deflate(byte[] bytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            deflater.write(bytes);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return out.toByteArray();
    }

    static String base64(byte[] bytes) {
        return java.util.Base64.getEncoder().encodeToString(bytes);
    }

    static Result run(List<String> command, String dir, Map<String, String> env, byte[] in) throws IOException {
        Path messages = Files.createTempFile("adoc", ".log");
        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(Path.of(dir).toFile())
                    .redirectError(messages.toFile());
            builder.environment().putAll(env);
            Process process = builder.start();
            Thread writer = Thread.ofVirtual().start(() -> {
                try (OutputStream to = process.getOutputStream()) {
                    to.write(in);
                } catch (IOException closed) {
                    // It has read enough.
                }
            });
            byte[] out = process.getInputStream().readAllBytes();
            int status = process.waitFor();
            writer.join();
            return new Result(status, out, Files.readString(messages));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } finally {
            Files.deleteIfExists(messages);
        }
    }
}
