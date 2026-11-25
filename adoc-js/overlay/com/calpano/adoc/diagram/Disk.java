package com.calpano.adoc.diagram;

import com.calpano.adoc.asciidoctor.Asciidoctor;
import com.calpano.adoc.js.DiskHost;
import com.calpano.adoc.js.Host;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Files, commands and checksums in Node.js. A browser has none of these. */
final class Disk {

    record Result(int status, byte[] out, String messages) {}

    private Disk() {}

    static boolean present() {
        return DiskHost.present();
    }

    static boolean isFile(String path) {
        return Host.isFile(path);
    }

    private static byte[] there(byte[] bytes, String path) throws IOException {
        if (bytes == null) {
            throw new IOException("cannot read " + path);
        }
        return bytes;
    }

    private static void done(String error) throws IOException {
        if (error != null) {
            throw new IOException(error);
        }
    }

    static byte[] read(String path) throws IOException {
        return there(Host.readFile(path), path);
    }

    static String text(String path) throws IOException {
        return Asciidoctor.decode(read(path));
    }

    static void write(String path, byte[] bytes) throws IOException {
        done(DiskHost.write(path, bytes));
    }

    static void copy(String from, String to) throws IOException {
        done(DiskHost.copy(from, to));
    }

    static void delete(String path) throws IOException {
        done(DiskHost.remove(path));
    }

    static double modified(String path) {
        return DiskHost.modified(path);
    }

    static String absolute(String path) {
        return Host.absolutePath(path);
    }

    static String resolve(String dir, String path) {
        return DiskHost.resolve(dir, path);
    }

    static String relative(String path, String dir) {
        return Host.relativePath(path, dir);
    }

    static String temporary(String suffix) throws IOException {
        String path = DiskHost.temporary(suffix);
        write(path, new byte[0]);
        return path;
    }

    static boolean isExecutable(String path) {
        return DiskHost.isExecutable(path);
    }

    static String env(String name) {
        return Host.env(name);
    }

    static String pathSeparator() {
        return DiskHost.pathSeparator();
    }

    static byte[] utf8(String text) {
        return DiskHost.utf8(text);
    }

    static String fromUtf8(byte[] bytes) {
        return DiskHost.fromUtf8(bytes);
    }

    static String md5(String text) {
        return DiskHost.md5(text);
    }

    static byte[] deflate(byte[] bytes) {
        return DiskHost.deflate(bytes);
    }

    static String base64(byte[] bytes) {
        return Host.base64(bytes);
    }

    static Result run(List<String> command, String dir, Map<String, String> env, byte[] in) throws IOException {
        String[] variables = new String[env.size() * 2];
        int i = 0;
        for (Map.Entry<String, String> entry : env.entrySet()) {
            variables[i++] = entry.getKey();
            variables[i++] = entry.getValue();
        }
        Object result = DiskHost.run(command.toArray(new String[0]), dir, variables, in);
        done(DiskHost.error(result));
        return new Result(DiskHost.status(result), DiskHost.out(result), DiskHost.messages(result));
    }
}
