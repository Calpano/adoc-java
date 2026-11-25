package com.calpano.adoc.asciidoctor;

import com.calpano.adoc.asciidoctor.Asciidoctor.Message;
import com.calpano.adoc.asciidoctor.Asciidoctor.Severity;
import java.util.function.Consumer;

/** {@code logging.rb}: what there is to say about a document, for whoever asked to hear it. */
final class Log {

    private final Consumer<Message> sink;

    /** @param sink who to tell, or {@code null} for nobody */
    Log(Consumer<Message> sink) {
        this.sink = sink;
    }

    void add(Severity severity, String location, String text) {
        if (sink != null) {
            sink.accept(new Message(severity, location, text));
        }
    }

    private void add(Severity severity, Reader.Cursor at, String text) {
        add(severity, at == null ? null : at.toString(), text);
    }

    void debug(Reader.Cursor at, String text) {
        add(Severity.DEBUG, at, text);
    }

    void info(Reader.Cursor at, String text) {
        add(Severity.INFO, at, text);
    }

    void info(String text) {
        info(null, text);
    }

    void warn(Reader.Cursor at, String text) {
        add(Severity.WARN, at, text);
    }

    void warn(String text) {
        warn(null, text);
    }

    void error(Reader.Cursor at, String text) {
        add(Severity.ERROR, at, text);
    }

    void error(String text) {
        error(null, text);
    }
}
