package com.calpano.adoc.js;

import jsinterop.annotations.JsMethod;

/** What {@code DiskHost.native.js} does, for diagrams. */
public final class DiskHost {

    private DiskHost() {}

    /** Whether there are files. */
    @JsMethod
    public static native boolean present();

    /** @return what went wrong, or {@code null} */
    @JsMethod
    public static native String write(String path, byte[] bytes);

    /** @return what went wrong, or {@code null} */
    @JsMethod
    public static native String copy(String from, String to);

    /** @return what went wrong, or {@code null} */
    @JsMethod
    public static native String remove(String path);

    @JsMethod
    public static native double modified(String path);

    @JsMethod
    public static native String resolve(String dir, String path);

    @JsMethod
    public static native String temporary(String suffix);

    @JsMethod
    public static native boolean isExecutable(String path);

    @JsMethod
    public static native String pathSeparator();

    @JsMethod
    public static native byte[] utf8(String text);

    @JsMethod
    public static native String fromUtf8(byte[] bytes);

    @JsMethod
    public static native String md5(String text);

    @JsMethod
    public static native byte[] deflate(byte[] bytes);

    /** The bytes of a string or of an array of bytes, or {@code null}. */
    @JsMethod
    public static native byte[] bytes(Object value);

    @JsMethod
    public static native Object run(String[] command, String dir, String[] env, byte[] in);

    @JsMethod
    public static native String error(Object result);

    @JsMethod
    public static native int status(Object result);

    @JsMethod
    public static native byte[] out(Object result);

    @JsMethod
    public static native String messages(Object result);
}
