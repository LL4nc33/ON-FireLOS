/*
 * Java counterparts of sherpa-onnx's Kotlin API (Copyright (c) 2023 Xiaomi Corporation,
 * Apache License 2.0), for ON-FireAI's voice activity detection. The native library reads
 * these classes and their fields by name, so both must stay exactly as in sherpa-onnx v2.0.1.
 */

package com.k2fsa.sherpa.onnx;

public class SileroVadModelConfig {
    public String model = "";
    public float threshold = 0.5f;
    public float minSilenceDuration = 0.25f;
    public float minSpeechDuration = 0.25f;
    public int windowSize = 512;
    public float maxSpeechDuration = 5.0f;
}
