/*
 * Java counterparts of sherpa-onnx's Kotlin API (Copyright (c) 2023 Xiaomi Corporation,
 * Apache License 2.0), for ON-FireAI's voice activity detection. The native library reads
 * these classes and their fields by name, so both must stay exactly as in sherpa-onnx v2.0.1.
 */

package com.k2fsa.sherpa.onnx;

public class VadModelConfig {
    public SileroVadModelConfig sileroVadModelConfig = new SileroVadModelConfig();
    public TenVadModelConfig tenVadModelConfig = new TenVadModelConfig();
    public int sampleRate = 16000;
    public int numThreads = 1;
    public String provider = "cpu";
    public boolean debug = false;
}
