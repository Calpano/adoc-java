package com.calpano.adoc.js;

import com.calpano.adoc.js.jre.NativeArray;
import com.calpano.adoc.js.jre.NativeMap;
import jsinterop.annotations.JsMethod;

/** What {@code Host.native.js} does. */
public final class Host {

    private Host() {}

    /** Where what a regular expression has found starts. */
    @JsMethod
    public static native int matchIndex(String[] match);

    @JsMethod
    public static native String[] names(NativeMap map);

    @JsMethod
    public static native Object at(NativeArray array, int index);

    @JsMethod
    public static native void set(NativeArray array, int index, Object value);

    /** Where something is at an even place, or -1. */
    @JsMethod
    public static native int indexOfEven(NativeArray array, Object value);

    /** What is at even places. */
    @JsMethod
    public static native String[] even(NativeArray array);

    @JsMethod
    public static native String escape(String text);

    @JsMethod
    public static native String workingDir();

    @JsMethod
    public static native String home();

    @JsMethod
    public static native String env(String name);

    @JsMethod
    public static native boolean isFile(String path);

    /** @return {@code null} when it cannot be read */
    @JsMethod
    public static native byte[] readFile(String path);

    @JsMethod
    public static native String relativePath(String path, String base);

    @JsMethod
    public static native String absolutePath(String path);

    /** @return {@code null} when it is not text in the charset */
    @JsMethod
    public static native String decode(byte[] data, int from, int to, String charset);

    @JsMethod
    public static native String base64(byte[] data);

    /** @return {@code null} when it is not Base64 */
    @JsMethod
    public static native byte[] fromBase64(String text);

    @JsMethod
    public static native String encodeUriComponent(String text);

    /** {@code 2026-01-31 12:00:00 +0100}. */
    @JsMethod
    public static native String time(double epochMilli, boolean utc);
}
