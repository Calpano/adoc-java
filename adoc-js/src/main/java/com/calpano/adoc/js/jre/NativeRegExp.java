package com.calpano.adoc.js.jre;

import jsinterop.annotations.JsMethod;
import jsinterop.annotations.JsPackage;
import jsinterop.annotations.JsProperty;
import jsinterop.annotations.JsType;

/** JavaScript's own. */
@JsType(isNative = true, namespace = JsPackage.GLOBAL, name = "RegExp")
final class NativeRegExp {

    @JsProperty int lastIndex;

    NativeRegExp(String source, String flags) {}

    @JsMethod
    native String[] exec(String text);

    @JsMethod
    native boolean test(String text);
}
