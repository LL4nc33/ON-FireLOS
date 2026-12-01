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
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.List;

/**
 * The voice, a sentence at a time: the first sentence plays while the model still writes
 * the next. With a voice server of the user's it plays the server's stream itself
 * (StreamVoice), else Android's voice speaks; that one also takes over when the server
 * fails. Tells when everything queued has been said.
 */
final class Speaker {

    interface Callback {
        /** Everything of the answer has been said (or there was nothing to say). */
        void onSpoken();
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Callback mCallback;
    private final List<String> mWaiting = new ArrayList<>();
    private TextToSpeech mTts;
    private boolean mReady;
    private boolean mFailed;
    private volatile int mOutstanding;
    /** When the voice last fell quiet (elapsedRealtime). */
    private volatile long mQuietSince;
    private int mCount;
    /** The sentences on their way, by utterance id, and the last one fully said. */
    private final java.util.Map<String, String> mTexts = new java.util.HashMap<>();
    private String mLastSaid = "";
    private boolean mAnswerDone;
    private final Context mContext;
    private final StreamVoice mStream;

    Speaker(Context context, Callback callback) {
        mCallback = callback;
        mContext = context.getApplicationContext();
        mStream = new StreamVoice(mContext, new StreamVoice.Listener() {
            @Override
            public void onDone(String id) {
                mMain.post(() -> {
                    final String text = mTexts.remove(id);
                    if (text != null) {
                        mLastSaid = text;
                        finishedOne();
                    }
                });
            }

            @Override
            public void onFailed(List<String> ids) {
                // The server is away: the tablet's voice says what it could not.
                mMain.post(() -> {
                    for (String id : ids) {
                        final String text = mTexts.get(id);
                        if (text != null) {
                            local(id, text);
                        }
                    }
                });
            }
        });
        // With a voice server set, ON-FireAI speaks with it (its own engine falls back to the
        // tablet's voice by itself); else with the tablet's voice.
        final String engine = ServerVoice.configured(context) ? context.getPackageName() : null;
        mTts = new TextToSpeech(context.getApplicationContext(), status -> mMain.post(() -> {
            mReady = status == TextToSpeech.SUCCESS;
            mFailed = !mReady;
            if (mReady) {
                mTts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String id) {
                    }

                    @Override
                    public void onDone(String id) {
                        mMain.post(() -> {
                            // What was really heard, for an answer cut short later.
                            final String text = mTexts.remove(id);
                            if (text != null) {
                                mLastSaid = text;
                                finishedOne();
                            }
                        });
                    }

                    @Override
                    public void onError(String id) {
                        mMain.post(() -> {
                            if (mTexts.remove(id) != null) {
                                finishedOne();
                            }
                        });
                    }

                    @Override
                    public void onStop(String id, boolean interrupted) {
                        mMain.post(() -> {
                            if (mTexts.remove(id) != null) {
                                finishedOne();
                            }
                        });
                    }
                });
            }
            final List<String> waiting = new ArrayList<>(mWaiting);
            mWaiting.clear();
            for (String id : waiting) {
                final String text = mTexts.get(id);
                if (text != null) {
                    local(id, text);
                }
            }
            checkDone();
        }), engine);
    }

    /** Main thread. A new answer begins. */
    void begin() {
        mAnswerDone = false;
        mLastSaid = "";
    }

    /** Main thread. */
    void say(String text) {
        if (mFailed || text == null || text.trim().isEmpty()) {
            return;
        }
        mOutstanding++;
        final String id = "s" + (mCount++);
        mTexts.put(id, text);
        if (StreamVoice.wanted(mContext)) {
            mStream.say(id, text);
        } else {
            local(id, text);
        }
    }

    /** Main thread. A counted sentence through Android's voice. */
    private void local(String id, String text) {
        if (mFailed) {
            mTexts.remove(id);
            finishedOne();
            return;
        }
        if (!mReady) {
            mWaiting.add(id);
            return;
        }
        if (mTts.speak(text, TextToSpeech.QUEUE_ADD, new Bundle(), id)
                != TextToSpeech.SUCCESS) {
            mTexts.remove(id);
            finishedOne();
        }
    }

    /** Main thread. Nothing more will come for this answer. */
    void end() {
        mAnswerDone = true;
        checkDone();
    }

    boolean speaking() {
        return mOutstanding > 0;
    }

    /** Any thread. Milliseconds since the voice last stopped; 0 while it speaks. */
    long quietFor() {
        return speaking() ? 0 : android.os.SystemClock.elapsedRealtime() - mQuietSince;
    }

    /** Main thread. Silence now; does not report the answer as spoken. */
    /** Main thread. The last sentence of this answer that was said to its end ("" if none). */
    String lastSaid() {
        return mLastSaid;
    }

    void stop() {
        mTexts.clear();
        if (mOutstanding > 0) {
            mQuietSince = android.os.SystemClock.elapsedRealtime();
        }
        mAnswerDone = false;
        mWaiting.clear();
        mOutstanding = 0;
        mStream.stop();
        if (mReady) {
            mTts.stop();
        }
    }

    void shutdown() {
        stop();
        mTts.shutdown();
    }

    private void finishedOne() {
        if (mOutstanding > 0) {
            mOutstanding--;
            if (mOutstanding == 0) {
                mQuietSince = android.os.SystemClock.elapsedRealtime();
            }
        }
        checkDone();
    }

    private void checkDone() {
        if (mAnswerDone && mOutstanding == 0 && (mReady || mFailed)) {
            mAnswerDone = false;
            mCallback.onSpoken();
        }
    }
}
