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
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * ON-FireAI's answers through a voice server of the user's (OpenAI-compatible
 * /v1/audio/speech, e.g. Chatterbox, Kokoro, OpenAI), played here and not through Android's
 * speech service. That service asks for one sentence at a time, waits for all of its audio
 * and only then asks for the next: between two sentences one heard the server's whole time
 * for the next one. Here:
 *
 * - the audio is asked for as a stream and plays as soon as 0.4 s of it are in;
 * - while one piece plays, the next is already being made: what has come from the model
 *   meanwhile goes in one request (up to 320 characters), which also keeps the voice's
 *   melody across sentences;
 * - the silence a voice model puts at the start and end of each piece is cut, and the
 *   pause between pieces is set by the punctuation (after "?" longer than after ",");
 * - the connection stays open between requests.
 *
 * Every sentence is reported done once it has been heard to its end. When the server
 * fails, the sentences of that piece are handed back for the tablet's voice.
 */
final class StreamVoice {

    interface Listener {
        /** Any thread. The sentence with this id has been heard to its end. */
        void onDone(String id);
        /** Any thread. The server could not say these; the tablet's voice should. */
        void onFailed(List<String> ids);
    }

    private static final String TAG = "ONFireAI";
    /** At most this many characters in one request, so the first sound comes soon. */
    private static final int BUNDLE = 320;
    /** Play once this much audio is in (a little reserve for the network). */
    private static final int PREBUFFER_MS = 400;
    /** Of the silence at the start of a piece, this much stays. */
    private static final int LEAD_KEEP_MS = 40;
    /** Of the silence at the end, this much stays; the pause is then set below. */
    private static final int TAIL_KEEP_MS = 80;
    /** Below this a sample counts as silence (about -40 dB). */
    private static final int QUIET = 328;
    private static final int FADE_IN_MS = 12;
    private static final int FADE_OUT_MS = 100;
    /** A server that failed is left alone this long before it is tried again. */
    private static final long REST_MS = 15_000;

    private static final class Piece {
        final List<String> ids = new ArrayList<>();
        final StringBuilder text = new StringBuilder();
        /** The frame count of the track at this piece's end, once it is all written. */
        long endFrame = -1;
    }

    private final Context mContext;
    private final Listener mListener;
    private final Object mLock = new Object();
    /** Sentences waiting for a request: id, text. */
    private final ArrayDeque<String[]> mWaiting = new ArrayDeque<>();
    /** Pieces written to the track, not yet heard to their end. */
    private final ArrayDeque<Piece> mPlaying = new ArrayDeque<>();
    private Thread mWorker;
    private Thread mWatcher;
    private volatile int mGeneration;
    private volatile HttpURLConnection mConnection;
    private AudioTrack mTrack;
    private int mRate;
    private long mWritten;
    private static volatile long sDownUntil;
    private static volatile String sDownFor = "";

    StreamVoice(Context context, Listener listener) {
        mContext = context.getApplicationContext();
        mListener = listener;
    }

    /** Whether ON-FireAI speaks through this: an OpenAI-compatible voice server is set. */
    static boolean wanted(Context context) {
        if ("elevenlabs".equals(Prefs.get(context).getString(Prefs.TTS_PROVIDER, ""))) {
            return false;
        }
        final String url = Prefs.string(context, Prefs.TTS_URL);
        return !url.isEmpty() && !(url.equals(sDownFor)
                && SystemClock.elapsedRealtime() < sDownUntil);
    }

    /** Any thread. One sentence more of the answer. */
    void say(String id, String text) {
        synchronized (mLock) {
            mWaiting.add(new String[] { id, text });
            if (mWorker == null) {
                final int g = mGeneration;
                mWorker = new Thread(() -> work(g), "ONFireAI-voice");
                mWorker.start();
            }
            mLock.notifyAll();
        }
    }

    /** Any thread. Silence now: what waits is dropped, what plays fades out. */
    void stop() {
        final AudioTrack track;
        final List<String> dropped = new ArrayList<>();
        synchronized (mLock) {
            mGeneration++;
            for (String[] s : mWaiting) {
                dropped.add(s[0]);
            }
            mWaiting.clear();
            for (Piece p : mPlaying) {
                dropped.addAll(p.ids);
            }
            mPlaying.clear();
            mWorker = null;
            mWatcher = null;
            track = mTrack;
            mTrack = null;
            mWritten = 0;
            mLock.notifyAll();
        }
        final HttpURLConnection c = mConnection;
        if (c != null) {
            c.disconnect();
        }
        if (track != null) {
            new Thread(() -> fadeOut(track), "ONFireAI-voice-stop").start();
        }
    }

    private static void fadeOut(AudioTrack track) {
        try {
            for (int i = 4; i >= 0; i--) {
                track.setVolume(i / 5f);
                SystemClock.sleep(FADE_OUT_MS / 5);
            }
            track.pause();
            track.flush();
        } catch (IllegalStateException ignored) {
            // Released already.
        }
        track.release();
    }

    // ---------------------------------------------------------------- making the audio

    private void work(int g) {
        while (true) {
            final Piece piece = new Piece();
            synchronized (mLock) {
                while (mWaiting.isEmpty() && g == mGeneration) {
                    try {
                        // Idle a while: the track and the thread go.
                        mLock.wait(8000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (mWaiting.isEmpty() && g == mGeneration && mPlaying.isEmpty()) {
                        releaseTrack();
                        mWorker = null;
                        return;
                    }
                }
                if (g != mGeneration) {
                    return;
                }
                // The first sentence alone (the first sound as early as possible), then
                // whatever has come in meanwhile, up to the bundle's size.
                while (!mWaiting.isEmpty() && (piece.ids.isEmpty()
                        || piece.text.length() + mWaiting.peek()[1].length() + 1 <= BUNDLE)) {
                    final String[] s = mWaiting.poll();
                    piece.ids.add(s[0]);
                    if (piece.text.length() > 0) {
                        piece.text.append(' ');
                    }
                    piece.text.append(s[1]);
                }
            }
            final long started = SystemClock.elapsedRealtime();
            try {
                try {
                    fetch(g, piece);
                } catch (java.net.ConnectException | java.net.SocketTimeoutException e) {
                    // The Wi-Fi gone for a moment: once more, if nothing has played yet.
                    if (!String.valueOf(e.getMessage()).contains("connect")
                            && !(e instanceof java.net.ConnectException)) {
                        throw e;
                    }
                    Log.i(TAG, "voice server: no connection, once more");
                    Net.await(mContext, Net.RECONNECT_MS);
                    if (g != mGeneration) {
                        return;
                    }
                    fetch(g, piece);
                }
                Log.d(TAG, "voice: " + piece.text.length() + " characters in "
                        + (SystemClock.elapsedRealtime() - started) + " ms");
            } catch (IOException e) {
                if (g != mGeneration) {
                    return;
                }
                Log.w(TAG, "voice server: " + e.getMessage());
                sDownFor = Prefs.string(mContext, Prefs.TTS_URL);
                sDownUntil = SystemClock.elapsedRealtime() + REST_MS;
                final List<String> failed = new ArrayList<>(piece.ids);
                synchronized (mLock) {
                    for (String[] s : mWaiting) {
                        failed.add(s[0]);
                    }
                    mWaiting.clear();
                    mWorker = null;
                }
                mListener.onFailed(failed);
                return;
            }
        }
    }

    private void fetch(int g, Piece piece) throws IOException {
        final String model = Prefs.string(mContext, Prefs.TTS_MODEL);
        final String voice = Prefs.string(mContext, Prefs.TTS_VOICE);
        final String body;
        try {
            body = new JSONObject()
                    .put("model", model.isEmpty() ? "tts-1" : model)
                    .put("voice", voice.isEmpty() ? "alloy" : voice)
                    .put("input", piece.text.toString())
                    .put("response_format", "wav")
                    .put("stream", true)
                    .toString();
        } catch (JSONException e) {
            throw new IOException(e.getMessage());
        }
        final HttpURLConnection c = (HttpURLConnection) new URL(LlmClient.endpoint(
                Prefs.string(mContext, Prefs.TTS_URL), "/audio/speech")).openConnection();
        mConnection = c;
        c.setConnectTimeout(4000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        final String key = Prefs.string(mContext, Prefs.TTS_KEY);
        if (!key.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + key);
        }
        try {
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() / 100 != 2) {
                throw new IOException("HTTP " + c.getResponseCode());
            }
            // Read to the end and closed, not disconnected: the connection is used again.
            try (InputStream in = c.getInputStream()) {
                play(g, piece, in);
            }
        } finally {
            mConnection = null;
        }
    }

    // ---------------------------------------------------------------- playing it

    /** Reads a WAV stream (its length may be unknown) and writes it to the track. */
    private void play(int g, Piece piece, InputStream in) throws IOException {
        final int[] format = readHeader(in);   // rate, channels
        final int rate = format[0];
        final int channels = format[1];
        final int frameBytes = 2 * channels;
        final int lead = rate * LEAD_KEEP_MS / 1000;
        final int tailKeep = rate * TAIL_KEEP_MS / 1000;
        final int fade = rate * FADE_IN_MS / 1000;
        final byte[] buffer = new byte[rate / 10 * frameBytes];   // 100 ms
        // Silence held back: written once voice follows it, else cut at the end.
        final java.io.ByteArrayOutputStream held = new java.io.ByteArrayOutputStream();
        final java.io.ByteArrayOutputStream before = new java.io.ByteArrayOutputStream();
        boolean voiced = false;
        int faded = 0;
        int carry = 0;
        int n;
        while ((n = in.read(buffer, carry, buffer.length - carry)) > 0 || carry > 0) {
            if (g != mGeneration) {
                return;
            }
            final int total = carry + Math.max(n, 0);
            final int usable = total - total % frameBytes;
            carry = total - usable;
            if (usable == 0) {
                if (n <= 0) {
                    break;
                }
                continue;
            }
            int from = 0;
            if (!voiced) {
                // Cut the silence at the start, all but 40 ms of it.
                final int first = firstLoud(buffer, 0, usable, frameBytes);
                if (first < 0) {
                    before.write(buffer, 0, usable);
                    keepLast(before, lead * frameBytes);
                    moveCarry(buffer, usable, carry);
                    continue;
                }
                voiced = true;
                // 40 ms of quiet before the voice: from this buffer, else partly from the
                // one before.
                from = first - lead * frameBytes;
                if (from < 0) {
                    final byte[] pre = before.toByteArray();
                    final int keep = Math.min(pre.length, -from);
                    held.write(pre, pre.length - keep, keep);
                    from = 0;
                }
            }
            // Everything up to the last loud sample goes out (after what was held); the
            // quiet after it waits, in case voice follows.
            final int last = lastLoud(buffer, from, usable, frameBytes);
            if (last < 0) {
                held.write(buffer, from, usable - from);
            } else {
                final byte[] h = held.toByteArray();
                held.reset();
                final byte[] out = new byte[h.length + last + frameBytes - from];
                System.arraycopy(h, 0, out, 0, h.length);
                System.arraycopy(buffer, from, out, h.length, last + frameBytes - from);
                faded = fadeIn(out, frameBytes, faded, fade);
                write(g, rate, channels, out);
                held.write(buffer, last + frameBytes, usable - last - frameBytes);
            }
            moveCarry(buffer, usable, carry);
            if (n <= 0) {
                break;
            }
        }
        if (g != mGeneration) {
            return;
        }
        // The end: 80 ms of the quiet, then the pause its punctuation asks for.
        final byte[] h = held.toByteArray();
        final int tail = Math.min(h.length, tailKeep * frameBytes);
        final int pause = rate * pauseAfter(piece.text) / 1000 * frameBytes;
        final byte[] end = new byte[tail + pause];
        System.arraycopy(h, 0, end, 0, tail);
        write(g, rate, channels, end);
        synchronized (mLock) {
            if (g != mGeneration) {
                return;
            }
            piece.endFrame = mWritten;
            mPlaying.add(piece);
            startTrack();
            watch(g);
        }
    }

    private static void moveCarry(byte[] buffer, int usable, int carry) {
        if (carry > 0) {
            System.arraycopy(buffer, usable, buffer, 0, carry);
        }
    }

    private static void keepLast(java.io.ByteArrayOutputStream out, int bytes) {
        if (out.size() > bytes) {
            final byte[] all = out.toByteArray();
            out.reset();
            out.write(all, all.length - bytes, bytes);
        }
    }

    private static int sample(byte[] b, int i) {
        return (short) ((b[i] & 0xff) | (b[i + 1] << 8));
    }

    /** The offset of the first frame with a loud sample, or -1. */
    private static int firstLoud(byte[] b, int from, int to, int frameBytes) {
        for (int i = from; i + 1 < to; i += 2) {
            if (Math.abs(sample(b, i)) > QUIET) {
                return i - (i - from) % frameBytes;
            }
        }
        return -1;
    }

    /** The offset of the last frame with a loud sample, or -1. */
    private static int lastLoud(byte[] b, int from, int to, int frameBytes) {
        for (int i = to - 2; i >= from; i -= 2) {
            if (Math.abs(sample(b, i)) > QUIET) {
                return i - (i - from) % frameBytes;
            }
        }
        return -1;
    }

    /** The first fade frames of a piece rise from silence (no click); returns frames done. */
    private static int fadeIn(byte[] out, int frameBytes, int done, int fade) {
        int f = done;
        for (int i = 0; i + frameBytes <= out.length && f < fade; i += frameBytes, f++) {
            final float k = (float) f / fade;
            for (int c = 0; c < frameBytes; c += 2) {
                final int s = (int) (sample(out, i + c) * k);
                out[i + c] = (byte) s;
                out[i + c + 1] = (byte) (s >> 8);
            }
        }
        return f;
    }

    /** The pause after a piece, by how it ends (ms). */
    static int pauseAfter(CharSequence text) {
        int i = text.length() - 1;
        while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
            i--;
        }
        final char c = i >= 0 ? text.charAt(i) : '.';
        switch (c) {
            case '?': return 320;
            case '.': case '!': case '…': return 260;
            case ':': return 220;
            case ',': case ';': return 140;
            default: return 220;
        }
    }

    /** Reads a WAV header up to its data; rate and channels. Only 16-bit PCM. */
    private static int[] readHeader(InputStream in) throws IOException {
        final byte[] riff = readFully(in, 12);
        if (riff[0] != 'R' || riff[1] != 'I' || riff[2] != 'F' || riff[3] != 'F') {
            throw new IOException("not a WAV stream");
        }
        int rate = 24000;
        int channels = 1;
        while (true) {
            final byte[] chunk = readFully(in, 8);
            final String id = new String(chunk, 0, 4, StandardCharsets.US_ASCII);
            final long size = (chunk[4] & 0xffL) | (chunk[5] & 0xffL) << 8
                    | (chunk[6] & 0xffL) << 16 | (chunk[7] & 0xffL) << 24;
            if (id.equals("data")) {
                return new int[] { rate, channels };
            }
            if (size > 1 << 16) {
                throw new IOException("odd WAV header");
            }
            final byte[] body = readFully(in, (int) size + (int) (size & 1));
            if (id.equals("fmt ")) {
                final int encoding = (body[0] & 0xff) | (body[1] & 0xff) << 8;
                channels = (body[2] & 0xff) | (body[3] & 0xff) << 8;
                rate = (body[4] & 0xff) | (body[5] & 0xff) << 8 | (body[6] & 0xff) << 16
                        | (body[7] & 0xff) << 24;
                final int bits = (body[14] & 0xff) | (body[15] & 0xff) << 8;
                if (encoding != 1 || bits != 16 || channels < 1 || channels > 2
                        || rate < 8000 || rate > 48000) {
                    throw new IOException("not 16-bit PCM");
                }
            }
        }
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        final byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            final int r = in.read(b, got, n - got);
            if (r < 0) {
                throw new IOException("the voice stream ended early");
            }
            got += r;
        }
        return b;
    }

    private void write(int g, int rate, int channels, byte[] pcm) {
        if (pcm.length == 0) {
            return;
        }
        final AudioTrack track;
        synchronized (mLock) {
            if (g != mGeneration) {
                return;
            }
            if (mTrack == null || mRate != rate
                    || mTrack.getChannelCount() != channels) {
                releaseTrack();
                mTrack = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(rate)
                                .setChannelMask(channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO
                                        : AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(Math.max(rate * 2 * channels,
                                AudioTrack.getMinBufferSize(rate, channels == 2
                                        ? AudioFormat.CHANNEL_OUT_STEREO
                                        : AudioFormat.CHANNEL_OUT_MONO,
                                        AudioFormat.ENCODING_PCM_16BIT)))
                        .build();
                mRate = rate;
                mWritten = 0;
            }
            track = mTrack;
        }
        // Outside the lock: a full buffer blocks here until there is room. The track
        // starts once 0.4 s are in it, so a slow moment of the network is ridden out.
        int off = 0;
        while (off < pcm.length && g == mGeneration) {
            final int w = track.write(pcm, off, pcm.length - off);
            if (w < 0) {
                return;
            }
            off += w;
            synchronized (mLock) {
                if (g == mGeneration && track == mTrack) {
                    mWritten += w / (2 * channels);
                    if (mWritten * 1000 / rate >= PREBUFFER_MS) {
                        startTrack();
                    }
                }
            }
            if (w == 0) {
                // Not playing yet and full: start it, there is enough.
                synchronized (mLock) {
                    startTrack();
                }
                SystemClock.sleep(20);
            }
        }
    }

    /** Under mLock. */
    private void startTrack() {
        if (mTrack != null && mTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            try {
                mTrack.setVolume(1f);
                mTrack.play();
            } catch (IllegalStateException e) {
                Log.w(TAG, "voice: cannot play", e);
            }
        }
    }

    /** Under mLock. */
    private void releaseTrack() {
        if (mTrack != null) {
            try {
                mTrack.stop();
            } catch (IllegalStateException ignored) {
            }
            mTrack.release();
            mTrack = null;
            mWritten = 0;
        }
    }

    /** Under mLock. Reports each piece once the track has played past its end. */
    private void watch(int g) {
        if (mWatcher != null) {
            return;
        }
        mWatcher = new Thread(() -> {
            while (true) {
                final List<String> done = new ArrayList<>();
                synchronized (mLock) {
                    if (g != mGeneration) {
                        return;
                    }
                    final long head = mTrack == null ? Long.MAX_VALUE
                            : mTrack.getPlaybackHeadPosition() & 0xffffffffL;
                    while (!mPlaying.isEmpty() && head >= mPlaying.peek().endFrame) {
                        done.addAll(mPlaying.poll().ids);
                    }
                    if (mPlaying.isEmpty() && done.isEmpty()) {
                        mWatcher = null;
                        return;
                    }
                }
                for (String id : done) {
                    mListener.onDone(id);
                }
                SystemClock.sleep(30);
            }
        }, "ONFireAI-voice-watch");
        mWatcher.start();
    }
}
