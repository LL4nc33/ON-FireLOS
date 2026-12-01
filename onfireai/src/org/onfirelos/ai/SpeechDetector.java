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

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

/**
 * Tells speech from noise: Silero's small voice activity model (MIT, run by sherpa-onnx),
 * where scripts/fetch-onfireai-kws.sh put it into the app. Loudness alone took a fan, a
 * fridge or the street for a voice, and the microphone stayed open until its 15 s ran
 * out (measured on my device: 3 questions in a row, each "voice 14 s").
 *
 * One window is 32 ms (512 samples at 16 kHz). Speech starts above 0.55 and only ends
 * below 0.4, so a soft syllable in the middle does not end it.
 */
final class SpeechDetector {

    private static final String TAG = "ONFireAI";
    private static final String MODEL = "vad/silero_vad.onnx";
    private static final int WINDOW = 512;
    private static final float START = 0.55f;
    private static final float KEEP = 0.4f;

    private static volatile Boolean sAvailable;

    private final Vad mVad;
    private final float[] mWindow = new float[WINDOW];
    private int mFill;
    private boolean mSpeaking;
    private float mLast;

    private SpeechDetector(Vad vad) {
        mVad = vad;
    }

    /** Whether this build has the model and the library. */
    static boolean available(Context context) {
        Boolean known = sAvailable;
        if (known == null) {
            boolean ok;
            try {
                context.getAssets().open(MODEL).close();
                ok = WakeWord.available();
            } catch (java.io.IOException e) {
                ok = false;
            }
            sAvailable = known = ok;
        }
        return known;
    }

    /** A new detector for one recording, or null when there is none in this build. */
    static SpeechDetector create(Context context) {
        if (!available(context)) {
            return null;
        }
        try {
            final VadModelConfig config = new VadModelConfig();
            config.sileroVadModelConfig.model = MODEL;
            config.sileroVadModelConfig.threshold = START;
            config.sileroVadModelConfig.windowSize = WINDOW;
            config.sampleRate = 16000;
            config.numThreads = 1;
            return new SpeechDetector(new Vad(context.getAssets(), config));
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            Log.w(TAG, "no voice activity model", e);
            sAvailable = false;
            return null;
        }
    }

    /** Takes 16-bit samples; true while someone is speaking (as of the last full window). */
    boolean accept(short[] samples, int n) {
        for (int i = 0; i < n; i++) {
            mWindow[mFill++] = samples[i] / 32768f;
            if (mFill == WINDOW) {
                mFill = 0;
                mLast = mVad.compute(mWindow);
                if (mSpeaking ? mLast < KEEP : mLast >= START) {
                    mSpeaking = !mSpeaking;
                }
            }
        }
        return mSpeaking;
    }

    /** The last window's probability of speech, 0 to 1 (for the level shown). */
    float probability() {
        return mLast;
    }

    void release() {
        mVad.release();
    }
}
