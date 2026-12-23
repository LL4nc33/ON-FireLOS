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

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The model for speech recognition on the tablet (NVIDIA's German FastConformer, about
 * 130MB, CC-BY-4.0). It used to sit inside the app, in the system partition, where it took
 * the room Google's apps and an update's backup need. Now it is loaded once, only by those
 * who want speech read on the tablet, into the app's own storage, and checked file by file
 * against its size and SHA-256 before it counts as there.
 *
 * Loading runs as a job, so it goes on when the settings are closed: started by hand on any
 * network, started for those who already used the model before (an update from a version
 * that carried it) only on a network that is not metered and while charging. A broken-off
 * download goes on where it stopped.
 */
final class ModelStore {

    /** Where the files are, unless a test sets persist.onfirelos.ai.asr.uri. */
    private static final String BASE =
            "https://github.com/LL4nc33/ON-FireLOS/releases/download/onfireai-asr-1/";
    private static final String BASE_PROPERTY = "persist.onfirelos.ai.asr.uri";

    /** The files, their sizes and SHA-256, as LocalSpeech reads them. */
    static final String[][] FILES = {
        { "encoder.onnx", "131114014",
                "10fbb959c36c461afb02ea87c109119eb001f30e91a130663bd6d5bbcba74ba9" },
        { "decoder.onnx", "3955863",
                "4633a4b0a3f21f7ace4df02e772f5b5e63d45f84a71ee1e2660998fc4beb46ad" },
        { "joiner.onnx", "1408183",
                "bac3af36a9bd66bfcad2ae6a35f17c7853e034e497134a8b0cbe48a8e954bd9f" },
        { "tokens.txt", "10686",
                "abb1136142604d6d1766ad5060bd4f4b1048d7a096cd094b2d40eec3e666be9f" },
    };
    /** Written after every file was checked; its content names the set of files. */
    private static final String MARKER = "ready";
    private static final String SET = "onfireai-asr-1";

    static final int JOB_BY_HAND = 4201;
    static final int JOB_LATER = 4202;

    /** What the settings show. */
    enum State { MISSING, WAITING, LOADING, READY, FAILED }

    interface Listener {
        void onModelChanged();
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean sLoading;
    private static volatile long sDone;
    private static volatile boolean sCancel;
    /** Why the last attempt failed (R.string), 0 when it did not. */
    private static volatile int sError;
    private static Boolean sReady;

    private ModelStore() {
    }

    static File dir(Context context) {
        return new File(context.getNoBackupFilesDir(), "asr");
    }

    static String path(Context context, String name) {
        return new File(dir(context), name).getAbsolutePath();
    }

    static long totalBytes() {
        long total = 0;
        for (String[] f : FILES) {
            total += Long.parseLong(f[1]);
        }
        return total;
    }

    /** All files are there and were checked. */
    static boolean ready(Context context) {
        Boolean ready = sReady;
        if (ready == null) {
            ready = check(context);
            sReady = ready;
        }
        return ready;
    }

    private static boolean check(Context context) {
        final File marker = new File(dir(context), MARKER);
        if (!marker.isFile() || !SET.equals(readSmall(marker))) {
            return false;
        }
        for (String[] f : FILES) {
            if (new File(dir(context), f[0]).length() != Long.parseLong(f[1])) {
                return false;
            }
        }
        return true;
    }

    private static String readSmall(File file) {
        try (InputStream in = new FileInputStream(file)) {
            final byte[] buf = new byte[64];
            final int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, "UTF-8").trim();
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Speech is meant to be read on the tablet: asked for, or "automatic" without a Whisper
     * server (as it was out of the box while the model came with the app).
     */
    static boolean wanted(Context context) {
        final String mode = Prefs.sttMode(context);
        return "tablet".equals(mode)
                || ("auto".equals(mode) && !WhisperInput.configured(context));
    }

    static State state(Context context) {
        if (ready(context)) {
            return State.READY;
        }
        if (sLoading) {
            return State.LOADING;
        }
        // A broken-off download with its next try planned waits (and can be stopped).
        final JobScheduler js = context.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_BY_HAND) != null || js.getPendingJob(JOB_LATER) != null) {
            return State.WAITING;
        }
        if (sError != 0) {
            return State.FAILED;
        }
        return State.MISSING;
    }

    /** Waiting to load on Wi-Fi while charging (not started by hand). */
    static boolean waitingForCharger(Context context) {
        final JobScheduler js = context.getSystemService(JobScheduler.class);
        return js.getPendingJob(JOB_BY_HAND) == null && js.getPendingJob(JOB_LATER) != null;
    }

    /** Bytes loaded so far in this run, counting what a broken-off run left. */
    static long done() {
        return sDone;
    }

    static int error() {
        return sError;
    }

    static void addListener(Listener l) {
        LISTENERS.add(l);
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void changed() {
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onModelChanged();
            }
        });
    }

    /** Started by hand (settings, setup): on any network, at once. */
    static void load(Context context) {
        Prefs.put(context, Prefs.ASR_DECLINED, false);
        // Jobs do not outlast a restart or an update: this brings it back (loadLaterIfUsed).
        Prefs.put(context, Prefs.ASR_REQUESTED, true);
        sError = 0;
        schedule(context, JOB_BY_HAND, JobInfo.NETWORK_TYPE_ANY, false);
        changed();
    }

    /**
     * For those who used the model before it left the app: once on a network that is not
     * metered and while charging. Called at every start; does nothing when not wanted,
     * already there or already waiting.
     */
    static void loadLaterIfUsed(Context context) {
        if (ready(context) || !WakeWord.available()) {
            return;
        }
        final JobScheduler js = context.getSystemService(JobScheduler.class);
        if (Prefs.flag(context, Prefs.ASR_REQUESTED, false)) {
            // Asked for by hand before a restart or an update ended the job: go on as asked.
            if (js.getPendingJob(JOB_BY_HAND) == null) {
                Log.i(TAG, "speech model: asked for before the restart, going on");
                schedule(context, JOB_BY_HAND, JobInfo.NETWORK_TYPE_ANY, false);
            }
            return;
        }
        if (!wanted(context)
                // In use: a language model is set (opened once and left is not using it).
                || !Prefs.configured(context)
                // The model understands German only: on a tablet set to another language it
                // is no use without being asked for (English goes through a Whisper server).
                || !Spoken.germanLocale()
                || Prefs.flag(context, Prefs.ASR_DECLINED, false)) {
            return;
        }
        if (js.getPendingJob(JOB_BY_HAND) != null || js.getPendingJob(JOB_LATER) != null) {
            return;
        }
        Log.i(TAG, "speech model: used before, loading it on Wi-Fi while charging");
        schedule(context, JOB_LATER, JobInfo.NETWORK_TYPE_UNMETERED, true);
    }

    private static void schedule(Context context, int id, int network, boolean charging) {
        final JobInfo job = new JobInfo.Builder(id, new ComponentName(context, ModelJob.class))
                .setRequiredNetworkType(network)
                .setRequiresCharging(charging)
                .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build();
        context.getSystemService(JobScheduler.class).schedule(job);
    }

    /** Android stopped the job: the running download ends, its part stays for the next run. */
    static void stopRunning() {
        sCancel = true;
    }

    /**
     * Stopped by the user: a download (its part stays for next time) and any waiting one.
     * Not loaded again on its own after this; only by hand.
     */
    static void cancel(Context context) {
        Prefs.put(context, Prefs.ASR_DECLINED, true);
        Prefs.put(context, Prefs.ASR_REQUESTED, false);
        sCancel = true;
        final JobScheduler js = context.getSystemService(JobScheduler.class);
        js.cancel(JOB_BY_HAND);
        js.cancel(JOB_LATER);
        changed();
    }

    /**
     * Frees the room: the files, a half download, the waiting job. Not loaded again on its
     * own after this; only by hand.
     */
    static void delete(Context context) {
        // Not there any more from now on: nothing starts loading it into memory again.
        sReady = false;
        cancel(context);
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            // Waits for a running download to notice the cancel.
            synchronized (ModelStore.class) {
                // Waits for a transcription to finish; none can start while the files go.
                LocalSpeech.releaseThen(() -> {
                    final File[] files = dir(app).listFiles();
                    if (files != null) {
                        for (File f : files) {
                            f.delete();
                        }
                    }
                });
                sReady = false;
                sDone = 0;
                sError = 0;
            }
            changed();
        }, "ONFireAI-asr-delete").start();
    }

    /**
     * Loads what is missing; true when all is there. Runs on the job's thread. Throws
     * nothing: a failure is kept in error() and the job tries again later.
     */
    static boolean run(Context context) {
        synchronized (ModelStore.class) {
            if (ready(context)) {
                return true;
            }
            sLoading = true;
            sCancel = false;
            sError = 0;
            changed();
            try {
                final File dir = dir(context);
                dir.mkdirs();
                new File(dir, MARKER).delete();
                long have = 0;
                for (String[] f : FILES) {
                    final File done = new File(dir, f[0]);
                    have += done.length() == Long.parseLong(f[1]) ? done.length()
                            : new File(dir, f[0] + ".part").length();
                }
                final long need = totalBytes() - have;
                if (dir.getUsableSpace() < need + 50L * 1024 * 1024) {
                    sError = R.string.asr_error_space;
                    return false;
                }
                sDone = have;
                for (String[] f : FILES) {
                    if (sCancel) {
                        return false;
                    }
                    fetch(context, dir, f[0], Long.parseLong(f[1]), f[2]);
                }
                try (FileOutputStream out = new FileOutputStream(new File(dir, MARKER))) {
                    out.write(SET.getBytes("UTF-8"));
                    out.getFD().sync();
                }
                sReady = true;
                Prefs.put(context, Prefs.ASR_REQUESTED, false);
                Log.i(TAG, "speech model loaded and checked");
                return true;
            } catch (BadFileException e) {
                Log.w(TAG, "speech model: " + e.getMessage());
                final File[] parts = dir(context).listFiles((d, n) -> n.endsWith(".part"));
                if (parts != null) {
                    for (File f : parts) {
                        f.delete();
                    }
                }
                sError = R.string.asr_error_checksum;
                return false;
            } catch (IOException e) {
                if (!sCancel) {
                    Log.w(TAG, "speech model: " + e);
                    sError = R.string.asr_error_download;
                }
                return false;
            } finally {
                sLoading = false;
                changed();
            }
        }
    }

    /** A download that is complete but not the file it should be. */
    private static final class BadFileException extends IOException {
        BadFileException(String message) {
            super(message);
        }
    }

    private static void fetch(Context context, File dir, String name, long size, String sha)
            throws IOException {
        final File target = new File(dir, name);
        if (target.length() == size) {
            // Checked before it was renamed; a file of the right size is that file.
            return;
        }
        target.delete();
        final File part = new File(dir, name + ".part");
        long from = part.length();
        if (from > size) {
            part.delete();
            from = 0;
        }
        if (from < size) {
            final HttpURLConnection c = (HttpURLConnection) new URL(base() + name)
                    .openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setInstanceFollowRedirects(true);
            if (from > 0) {
                c.setRequestProperty("Range", "bytes=" + from + "-");
            }
            try {
                final int code = c.getResponseCode();
                if (code == 200 && from > 0) {
                    // The server ignored the range: start the file over.
                    sDone -= from;
                    from = 0;
                } else if (code != 200 && code != 206) {
                    throw new IOException("HTTP " + code + " for " + name);
                }
                try (InputStream in = c.getInputStream();
                        FileOutputStream out = new FileOutputStream(part, from > 0)) {
                    final byte[] buf = new byte[64 * 1024];
                    long have = from;
                    int n;
                    long lastNote = 0;
                    while ((n = in.read(buf)) > 0) {
                        if (sCancel) {
                            throw new IOException("cancelled");
                        }
                        if (have + n > size) {
                            throw new BadFileException(name + " is larger than listed");
                        }
                        out.write(buf, 0, n);
                        have += n;
                        sDone += n;
                        if (sDone - lastNote > 1024 * 1024) {
                            lastNote = sDone;
                            changed();
                        }
                    }
                    out.getFD().sync();
                }
            } finally {
                c.disconnect();
            }
        }
        if (part.length() != size) {
            throw new IOException(name + ": " + part.length() + " of " + size + " bytes");
        }
        if (!sha.equals(sha256(part))) {
            // Corrupt or not ours: never kept, so a next try starts clean.
            sDone -= part.length();
            part.delete();
            throw new BadFileException(name + " does not match its SHA-256");
        }
        if (!part.renameTo(target)) {
            throw new IOException("cannot rename " + part);
        }
    }

    private static String base() {
        String base = SystemProperties.get(BASE_PROPERTY, "");
        if (base.isEmpty()) {
            base = BASE;
        }
        return base.endsWith("/") ? base : base + "/";
    }

    private static String sha256(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            final byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            final StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
