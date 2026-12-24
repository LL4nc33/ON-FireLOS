/*
 * Copyright (C) 2026 ON-FireLOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.onfirelos.ai;

import static org.onfirelos.ai.Prefs.TAG;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

import java.io.IOException;

/**
 * Speech to text on the tablet itself, without any server: NVIDIA's German FastConformer
 * (stt_de_fastconformer_hybrid_large_pc, 115M parameters) or English Parakeet
 * (parakeet-tdt_ctc-110m), both CC-BY-4.0 and int8, through sherpa-onnx. Measured on the test device: a 4s sentence in about 1s, with punctuation and
 * capital letters. The model (about 130MB) is not part of the app: ModelStore loads it once
 * into the app's storage. It is loaded into memory when listening starts and let go a few
 * minutes after the last use.
 */
final class LocalSpeech {

    private static final long KEEP = 5 * 60_000;

    private static final Object LOCK = new Object();
    private static volatile OfflineRecognizer sRecognizer;
    /** Whose files sRecognizer was made from. */
    private static ModelStore.Model sModel;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable RELEASE = () -> new Thread(() -> {
        synchronized (LOCK) {
            if (sRecognizer != null) {
                sRecognizer.release();
                sRecognizer = null;
                Log.i(TAG, "speech model let go");
            }
        }
    }, "ONFireAI-asr-release").start();

    private LocalSpeech() {
    }

    /** The library is in this build and the model was loaded and checked. */
    static boolean available(Context context) {
        return ModelStore.ready(context) && WakeWord.available();
    }

    /** The library to run a model is in this build: the model can be loaded. */
    static boolean possible() {
        return WakeWord.available();
    }

    /**
     * Lets go of the model in memory at once and runs what deletes its files while no
     * transcription can start (the native library ends the process on a missing file).
     */
    static void releaseThen(Runnable whileLocked) {
        synchronized (LOCK) {
            MAIN.removeCallbacks(RELEASE);
            if (sRecognizer != null) {
                sRecognizer.release();
                sRecognizer = null;
            }
            whileLocked.run();
        }
    }

    /** Loaded and free to use now. */
    static boolean ready() {
        return sRecognizer != null;
    }

    /** Loads the model in the background, so it is ready when the speaker pauses. */
    static void warmUp(Context context) {
        final Context app = context.getApplicationContext();
        MAIN.removeCallbacks(RELEASE);
        new Thread(() -> {
            try {
                recognizer(app);
            } catch (RuntimeException e) {
                Log.w(TAG, "speech model", e);
            }
            // Nothing may follow (a wake word heard by mistake): let go later all the same.
            MAIN.removeCallbacks(RELEASE);
            MAIN.postDelayed(RELEASE, KEEP);
        }, "ONFireAI-asr-load").start();
    }

    private static OfflineRecognizer recognizer(Context context) {
        synchronized (LOCK) {
            final ModelStore.Model model = ModelStore.current(context);
            if (sRecognizer != null && sModel != model) {
                // The language was changed: the other model's turn.
                sRecognizer.release();
                sRecognizer = null;
            }
            if (sRecognizer == null) {
                if (!ModelStore.ready(context, model)) {
                    // Deleted meanwhile: never hand missing files to the native library.
                    throw new IllegalStateException("speech model not there");
                }
                final long start = SystemClock.elapsedRealtime();
                final OfflineRecognizerConfig config = OfflineRecognizerConfig.builder()
                        .setOfflineModelConfig(OfflineModelConfig.builder()
                                .setTransducer(OfflineTransducerModelConfig.builder()
                                        .setEncoder(ModelStore.path(context, model, "encoder.onnx"))
                                        .setDecoder(ModelStore.path(context, model, "decoder.onnx"))
                                        .setJoiner(ModelStore.path(context, model, "joiner.onnx"))
                                        .build())
                                .setTokens(ModelStore.path(context, model, "tokens.txt"))
                                .setModelType("nemo_transducer")
                                .setNumThreads(4)
                                .build())
                        .setDecodingMethod("greedy_search")
                        .build();
                // From files: null instead of the assets makes the library read the paths.
                sRecognizer = new OfflineRecognizer(null, config);
                sModel = model;
                Log.i(TAG, "speech model (" + model.language + ") loaded in "
                        + (SystemClock.elapsedRealtime() - start) + " ms");
            }
            return sRecognizer;
        }
    }

    /** 16-bit little-endian PCM from offset on as samples from -1 to 1. */
    static float[] toFloat(byte[] pcm, int offset) {
        final int n = (pcm.length - offset) / 2;
        final float[] samples = new float[n];
        for (int i = 0; i < n; i++) {
            samples[i] = (short) ((pcm[offset + 2 * i] & 0xff)
                    | (pcm[offset + 2 * i + 1] << 8)) / 32768f;
        }
        return samples;
    }

    /** 16-bit mono PCM at 16kHz to text; one at a time (a live transcript waits its turn). */
    static String transcribe(Context context, byte[] pcm, int offset) throws IOException {
        final float[] samples = toFloat(pcm, offset);
        MAIN.removeCallbacks(RELEASE);
        try {
            synchronized (LOCK) {
                final OfflineRecognizer recognizer = recognizer(context.getApplicationContext());
                final OfflineStream stream = recognizer.createStream();
                try {
                    stream.acceptWaveform(samples, 16000);
                    recognizer.decode(stream);
                    return recognizer.getResult(stream).getText().trim();
                } finally {
                    stream.release();
                }
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            throw new IOException("speech on the tablet: " + e.getMessage());
        } finally {
            MAIN.postDelayed(RELEASE, KEEP);
        }
    }
}
