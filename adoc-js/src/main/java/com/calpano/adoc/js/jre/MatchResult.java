package com.calpano.adoc.js.jre;

/** Stands for that of {@code java.util.regex}. */
public interface MatchResult {

    int start();

    int end();

    String group();

    String group(int group);

    int groupCount();
}
