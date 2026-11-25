package com.calpano.adoc.js.jre;

import com.calpano.adoc.js.Host;
import jsinterop.annotations.JsOverlay;
import jsinterop.annotations.JsPackage;
import jsinterop.annotations.JsProperty;
import jsinterop.annotations.JsType;

/** JavaScript's own. */
@JsType(isNative = true, namespace = JsPackage.GLOBAL, name = "Array")
public final class NativeArray {

    @JsProperty public int length;

    public native NativeArray slice();

    public native void push(Object name, Object value);

    public native void splice(int from, int count);

    @JsOverlay
    public Object at(int index) {
        return Host.at(this, index);
    }

    @JsOverlay
    public void set(int index, Object value) {
        Host.set(this, index, value);
    }
}
