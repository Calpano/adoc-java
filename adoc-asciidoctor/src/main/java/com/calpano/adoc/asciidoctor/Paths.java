package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.List;

/** {@code path_resolver.rb}, for POSIX paths. */
final class Paths {

    private record Parts(List<String> segments, String root) {}

    private final boolean v20;
    private final Log log;
    private final String workingDir = System.getProperty("user.dir").replace('\\', '/');

    Paths(boolean v20, Log log) {
        this.log = log;
        this.v20 = v20;
    }

    static boolean root(String path) {
        return path.startsWith("/");
    }

    private static int descendsFrom(String path, String base) {
        if (base.equals(path)) {
            return 0;
        }
        if (base.equals("/")) {
            return path.startsWith("/") ? 1 : -1;
        }
        return path.startsWith(base + "/") ? base.length() + 1 : -1;
    }

    String relativePath(String path, String base) {
        if (!root(path)) {
            return path;
        }
        int offset = descendsFrom(path, base);
        if (offset >= 0) {
            return path.substring(offset);
        }
        return java.nio.file.Path.of(base).relativize(java.nio.file.Path.of(path)).toString().replace('\\', '/');
    }

    private Parts partition(String path, boolean web) {
        String posix = !v20 && path.contains("//") ? Str.squeeze(path, '/') : path;
        String root = null;
        int length = 0;
        if (!web && path.startsWith("//")) {
            root = "//";
            length = v20 ? 2 : 1;
        } else if (posix.startsWith("/")) {
            root = "/";
            length = 1;
        } else if (posix.startsWith("./")) {
            root = "./";
            length = 2;
        }
        List<String> segments = Str.split(posix.substring(length), "/");
        segments.removeIf("."::equals);
        return new Parts(segments, root);
    }

    private static String join(List<String> segments, String root) {
        return (root == null ? "" : root) + String.join("/", segments);
    }

    private String expand(String path) {
        Parts parts = partition(path, false);
        return join(path.contains("..") ? climb(parts.segments(), 0, null) : parts.segments(), parts.root());
    }

    /**
     * Resolves {@code ..}, never climbing above the first {@code keep} segments.
     *
     * @param complaint what to say when it would have to, or {@code null} for nothing
     */
    private List<String> climb(List<String> segments, int keep, String complaint) {
        List<String> out = new ArrayList<>();
        boolean warned = complaint == null;
        for (String segment : segments) {
            if (!segment.equals("..")) {
                out.add(segment);
            } else if (out.size() > keep) {
                out.removeLast();
            } else if (!warned) {
                log.warn(complaint);
                warned = true;
            }
        }
        return out;
    }

    /** @param name what the path is, for messages */
    String systemPath(String target, String start, String jail, String name) {
        String outside = name + " is outside of jail; recovering automatically";
        List<String> targetSegments = new ArrayList<>();
        if (target != null) {
            if (root(target)) {
                String path = expand(target);
                if (jail != null && descendsFrom(path, jail) < 0) {
                    log.warn(outside);
                    List<String> all = new ArrayList<>(partition(jail, false).segments());
                    all.addAll(partition(path, false).segments());
                    return join(all, partition(jail, false).root());
                }
                return path;
            }
            targetSegments = partition(target, false).segments();
        }
        String from = start;
        if (targetSegments.isEmpty()) {
            if (Str.empty(from)) {
                return jail == null ? workingDir : jail;
            } else if (root(from)) {
                if (jail == null) {
                    return expand(from);
                }
            } else {
                targetSegments = partition(from, false).segments();
                from = jail == null ? workingDir : jail;
            }
        } else if (Str.empty(from)) {
            from = jail == null ? workingDir : jail;
        } else if (!root(from)) {
            from = Str.chomp(jail == null ? workingDir : jail, "/") + "/" + from;
        }
        boolean recheck = jail != null && descendsFrom(from, jail) < 0;
        Parts startParts = partition(from, false);
        List<String> resolved = new ArrayList<>(startParts.segments());
        resolved.addAll(targetSegments);
        List<String> jailSegments = jail == null ? List.of() : partition(jail, false).segments();
        if (resolved.contains("..")) {
            resolved = climb(resolved, jailSegments.size(), jail == null
                    ? null : name + " has illegal reference to ancestor of jail; recovering automatically");
        }
        String path = join(resolved, startParts.root());
        if (recheck && descendsFrom(path, jail) < 0) {
            log.warn(outside);
            List<String> all = new ArrayList<>(jailSegments);
            all.addAll(targetSegments);
            return join(all, startParts.root());
        }
        return path;
    }

    String webPath(String target, String start) {
        String path = target == null ? "" : target;
        String uriPrefix = null;
        if (!Str.empty(start) && !path.startsWith("/")) {
            path = start + (start.endsWith("/") ? "" : "/") + path;
            var m = path.indexOf(':') >= 0 ? Rx.match(Rx.URI_SNIFF, path) : null;
            if (m != null) {
                uriPrefix = m.group();
                path = path.substring(uriPrefix.length());
            }
        }
        Parts parts = partition(path, true);
        List<String> resolved = new ArrayList<>();
        for (String segment : parts.segments()) {
            if (!segment.equals("..")) {
                resolved.add(segment);
            } else if (resolved.isEmpty()) {
                if (parts.root() == null || parts.root().equals("./")) {
                    resolved.add(segment);
                }
            } else if (resolved.getLast().equals("..")) {
                resolved.add(segment);
            } else {
                resolved.removeLast();
            }
        }
        String out = join(resolved, parts.root()).replace(" ", "%20");
        return uriPrefix == null ? out : uriPrefix + out;
    }
}
