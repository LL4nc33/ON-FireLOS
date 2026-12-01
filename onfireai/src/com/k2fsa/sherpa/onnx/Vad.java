/*
 * Java counterparts of sherpa-onnx's Kotlin API (Copyright (c) 2023 Xiaomi Corporation,
 * Apache License 2.0), for ON-FireAI's voice activity detection. The native methods must
 * stay exactly as in sherpa-onnx v2.0.1 (the library exports them by these names); only
 * compute() and reset() are used.
 */

package com.k2fsa.sherpa.onnx;

import android.content.res.AssetManager;

public class Vad {
    static {
        System.loadLibrary("sherpa-onnx-jni");
    }

    private long ptr;

    /** With an asset manager the model path is a path inside the app's assets. */
    public Vad(AssetManager assets, VadModelConfig config) {
        ptr = assets != null ? newFromAsset(assets, config) : newFromFile(config);
        if (ptr == 0) {
            throw new IllegalStateException("Invalid VadModelConfig");
        }
    }

    /** How likely one window (windowSize samples, -1..1) is speech, 0 to 1. */
    public float compute(float[] samples) {
        return compute(ptr, samples);
    }

    public void reset() {
        reset(ptr);
    }

    public void release() {
        if (ptr != 0) {
            delete(ptr);
            ptr = 0;
        }
    }

    private native void delete(long ptr);

    private native long newFromAsset(AssetManager assetManager, VadModelConfig config);

    private native long newFromFile(VadModelConfig config);

    private native void acceptWaveform(long ptr, float[] samples);

    private native float compute(long ptr, float[] samples);

    private native boolean empty(long ptr);

    private native void pop(long ptr);

    private native void clear(long ptr);

    private native boolean isSpeechDetected(long ptr);

    private native void reset(long ptr);

    private native void flush(long ptr);
}
