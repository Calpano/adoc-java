package com.calpano.adoc.js.jre;

import jsinterop.annotations.JsPackage;
import jsinterop.annotations.JsProperty;
import jsinterop.annotations.JsType;

/** JavaScript's own. */
@JsType(isNative = true, namespace = JsPackage.GLOBAL, name = "Map")
public final class NativeMap {

    @JsProperty public int size;

    public NativeMap() {}

    public NativeMap(NativeMap other) {}

    public native Object get(Object key);

    public native void set(Object key, Object value);

    public native boolean has(Object key);

    public native boolean delete(Object key);

    public native Object keys();
}
