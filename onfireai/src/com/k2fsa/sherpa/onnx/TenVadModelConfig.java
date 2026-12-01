/*
 * Java counterparts of sherpa-onnx's Kotlin API (Copyright (c) 2023 Xiaomi Corporation,
 * Apache License 2.0). Unused by ON-FireAI, but the native library reads this field of
 * VadModelConfig, so it must exist exactly as in sherpa-onnx v2.0.1.
 */

package com.k2fsa.sherpa.onnx;

public class TenVadModelConfig {
    public String model = "";
    public float threshold = 0.5f;
    public float minSilenceDuration = 0.25f;
    public float minSpeechDuration = 0.25f;
    public int windowSize = 256;
    public float maxSpeechDuration = 5.0f;
}
