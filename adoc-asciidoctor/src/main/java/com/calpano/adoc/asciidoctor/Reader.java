package com.calpano.adoc.asciidoctor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/** {@code reader.rb}: hands out lines, and takes them back. */
public class Reader {

    record Cursor(String file, String dir, String path, int lineno) {

        Cursor advance(int lines) {
            return new Cursor(file, dir, path, lineno + lines);
        }

        @Override
        public String toString() {
            return path + ": line " + lineno;
        }
    }

    /** The options of {@link #readLinesUntil}. */
    static final class Until {
        String terminator;
        boolean breakOnBlankLines;
        boolean breakOnListContinuation;
        boolean skipFirstLine;
        boolean preserveLastLine;
        boolean readLastLine;
        boolean skipLineComments;
        boolean skipProcessing;
        /** What a missing terminator leaves open, for the message about it; {@code null} for no message. */
        String open;
        boolean openedAtMark;

        static Until terminator(String terminator) {
            Until until = new Until();
            until.terminator = terminator;
            return until;
        }

        static Until blank() {
            Until until = new Until();
            until.breakOnBlankLines = true;
            return until;
        }

        Until continuation() {
            breakOnListContinuation = true;
            return this;
        }

        /** @param atMark whether the block starts at the mark, rather than here */
        Until block(String name, boolean atMark) {
            open = name;
            openedAtMark = atMark;
            return this;
        }

        Until skipFirst() {
            skipFirstLine = true;
            return this;
        }

        Until preserveLast() {
            preserveLastLine = true;
            return this;
        }

        Until readLast() {
            readLastLine = true;
            return this;
        }

        Until skipComments(boolean skip) {
            skipLineComments = skip;
            return this;
        }

        Until skipProcessing(boolean skip) {
            skipProcessing = skip;
            return this;
        }
    }

    String file;
    String dir;
    String path;
    int lineno;
    /** The lines to come, the next one last. */
    List<String> lines;
    int lookAhead;
    boolean processLines = true;
    boolean unescapeNextLine;
    final Log log;
    private Cursor mark;
    private Object[] saved;
    /** Whether the line that was taken last is one that {@link #PLACEHOLDER} stands for. */
    private boolean tookPlaceholder;

    /**
     * Stands for an empty line that is in the place of a list continuation. No document has such a line, and
     * nobody but who asks with {@link #tookPlaceholder} sees one.
     */
    static final String PLACEHOLDER = "\ufdd0\ufdd0";

    Reader(List<String> data, Cursor cursor, Log log) {
        this.log = log;
        if (cursor == null) {
            dir = ".";
            path = "<stdin>";
            lineno = 1;
        } else {
            file = cursor.file();
            if (file != null) {
                dir = cursor.dir() == null ? Str.dirname(file) : cursor.dir();
                path = cursor.path() == null ? Str.basename(file) : cursor.path();
            } else {
                dir = cursor.dir() == null ? "." : cursor.dir();
                path = cursor.path() == null ? "<stdin>" : cursor.path();
            }
            lineno = cursor.lineno();
        }
        lines = new ArrayList<>(data);
        Collections.reverse(lines);
    }

    /** The lines to come, none of them touched. */
    public List<String> lines() {
        List<String> rest = new ArrayList<>(lines);
        Collections.reverse(rest);
        return rest;
    }

    /** Puts other lines in the place of those to come. */
    public void setLines(List<String> replacement) {
        lines = new ArrayList<>(replacement);
        Collections.reverse(lines);
        lookAhead = 0;
    }

    /** Where the block that is being read starts, as in {@code guide.adoc: line 12}. */
    public String location() {
        return cursorAtMark().toString();
    }

    public boolean hasMoreLines() {
        if (lines.isEmpty()) {
            lookAhead = 0;
            return false;
        }
        return true;
    }

    boolean isEmpty() {
        return !hasMoreLines();
    }

    boolean nextLineEmpty() {
        return Str.empty(peekLine());
    }

    public final String peekLine() {
        return peekLine(false);
    }

    String peekLine(boolean direct) {
        while (true) {
            String next = lines.isEmpty() ? null : lines.getLast();
            next = PLACEHOLDER.equals(next) ? "" : next;
            if (direct || lookAhead > 0) {
                return unescapeNextLine ? next.substring(1) : next;
            }
            if (next == null) {
                lookAhead = 0;
                return null;
            }
            String line = processLine(next);
            if (line != null) {
                return line;
            }
        }
    }

    List<String> peekLines(int count, boolean direct) {
        int oldLookAhead = lookAhead;
        List<String> result = new ArrayList<>();
        List<String> taken = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String line = direct ? shift() : readLine();
            if (line == null) {
                if (direct) {
                    lineno--;
                }
                break;
            }
            result.add(line);
            taken.add(tookPlaceholder ? PLACEHOLDER : line);
        }
        if (!result.isEmpty()) {
            unshiftAll(taken);
            if (direct) {
                lookAhead = oldLookAhead;
            }
        }
        return result;
    }

    public String readLine() {
        return lookAhead > 0 || hasMoreLines() ? shift() : null;
    }

    public List<String> readLines() {
        List<String> all = new ArrayList<>();
        while (hasMoreLines()) {
            all.add(shift());
        }
        return all;
    }

    boolean advance() {
        return shift() != null;
    }

    void replaceNextLine(String replacement) {
        shift();
        unshift(replacement);
    }

    /** How many blank lines were skipped, or {@code null} when there is nothing left. */
    Integer skipBlankLines() {
        if (isEmpty()) {
            return null;
        }
        int skipped = 0;
        String next;
        while ((next = peekLine()) != null) {
            if (!next.isEmpty()) {
                return skipped;
            }
            shift();
            skipped++;
        }
        return null;
    }

    void skipCommentLines() {
        if (isEmpty()) {
            return;
        }
        String next;
        while ((next = peekLine()) != null && !next.isEmpty() && next.startsWith("//")) {
            if (next.startsWith("///")) {
                if (next.length() <= 3 || !Str.uniform(next, '/')) {
                    break;
                }
                readLinesUntil(Until.terminator(next).skipFirst().readLast().skipProcessing(true)
                        .block("comment", false), null);
            } else {
                shift();
            }
        }
    }

    List<String> skipLineComments() {
        List<String> comments = new ArrayList<>();
        if (isEmpty()) {
            return comments;
        }
        String next;
        while ((next = peekLine()) != null && !next.isEmpty() && next.startsWith("//")) {
            comments.add(shift());
        }
        return comments;
    }

    List<String> readLinesUntil(Until options, Predicate<String> breakOn) {
        List<String> result = new ArrayList<>();
        boolean restoreProcessLines = false;
        if (processLines && options.skipProcessing) {
            processLines = false;
            restoreProcessLines = true;
        }
        String terminator = options.terminator;
        Cursor start = cursor();
        boolean lineRead = false;
        boolean lineRestored = false;
        if (options.skipFirstLine) {
            shift();
        }
        String line;
        while ((line = readLine()) != null) {
            boolean stop;
            if (terminator != null) {
                stop = line.equals(terminator);
            } else {
                stop = options.breakOnBlankLines && line.isEmpty();
                if (!stop && options.breakOnListContinuation && lineRead && line.equals("+")) {
                    options.preserveLastLine = true;
                    stop = true;
                }
                stop = stop || breakOn != null && breakOn.test(line);
            }
            if (stop) {
                if (options.readLastLine) {
                    result.add(line);
                }
                if (options.preserveLastLine) {
                    unshift(line);
                    lineRestored = true;
                }
                break;
            }
            if (!(options.skipLineComments && line.startsWith("//") && !line.startsWith("///"))) {
                result.add(line);
                lineRead = true;
            }
        }
        if (restoreProcessLines) {
            processLines = true;
            if (lineRestored && terminator == null) {
                lookAhead--;
            }
        }
        if (terminator != null && options.open != null && !terminator.equals(line)) {
            log.warn(options.openedAtMark ? cursorAtMark() : start, "unterminated " + options.open + " block");
        }
        return result;
    }

    String shift() {
        lineno++;
        if (lookAhead != 0) {
            lookAhead--;
        }
        String line = lines.isEmpty() ? null : lines.removeLast();
        tookPlaceholder = PLACEHOLDER.equals(line);
        return tookPlaceholder ? "" : line;
    }

    boolean tookPlaceholder() {
        return tookPlaceholder;
    }

    void unshift(String line) {
        lineno--;
        lookAhead++;
        lines.add(line);
    }

    void unshiftAll(List<String> restore) {
        lineno -= restore.size();
        lookAhead += restore.size();
        for (int i = restore.size() - 1; i >= 0; i--) {
            lines.add(restore.get(i));
        }
    }

    Cursor cursor() {
        return new Cursor(file, dir, path, lineno);
    }

    Cursor cursorAtLine(int line) {
        return new Cursor(file, dir, path, line);
    }

    Cursor cursorAtPrevLine() {
        return cursorAtLine(lineno - 1);
    }

    Cursor cursorAtMark() {
        return mark == null ? cursor() : mark;
    }

    void restoreMark(Cursor at) {
        mark = at;
    }

    Cursor cursorBeforeMark() {
        return mark == null
                ? new Cursor(file, dir, path, lineno - 1)
                : new Cursor(mark.file(), mark.dir(), mark.path(), mark.lineno() - 1);
    }

    Cursor mark() {
        mark = cursor();
        return mark;
    }

    void save() {
        saved = new Object[] {file, dir, path, lineno, new ArrayList<>(lines), lookAhead, processLines, unescapeNextLine, mark};
    }

    @SuppressWarnings("unchecked")
    void restoreSave() {
        if (saved == null) {
            return;
        }
        file = (String) saved[0];
        dir = (String) saved[1];
        path = (String) saved[2];
        lineno = (Integer) saved[3];
        lines = (List<String>) saved[4];
        lookAhead = (Integer) saved[5];
        processLines = (Boolean) saved[6];
        unescapeNextLine = (Boolean) saved[7];
        mark = (Cursor) saved[8];
        saved = null;
    }

    void discardSave() {
        saved = null;
    }

    /** The line to hand out, or {@code null} when it was consumed and the next one is to be tried. */
    String processLine(String line) {
        if (processLines) {
            lookAhead++;
        }
        return line;
    }
}
