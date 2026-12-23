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

package org.lineageos.jelly.control;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The browser bridge for the assistant (ON-FireAI): it lists, opens and
 * switches tabs, reads pages and acts in them. Protocol v1, described in
 * ON-FireLOS' docs/ONFIREAI.md ("Working in the browser").
 *
 * A plain Binder, no AIDL: transaction 1 carries a JSON request as a string
 * and answers with a JSON string. The caller must be platform-signed; any
 * other app gets "not allowed" and nothing else. The work runs on the main
 * thread, where the WebViews live; the binder thread waits for the answer,
 * 15 s unless the request asks for another time (at most 30 s).
 *
 * Nothing of a page is logged, only the command and action names.
 */
public class BrowserControl extends Service {

    static final String TAG = "BrowserControl";
    public static final String ACTION = "org.lineageos.jelly.action.BROWSER_CONTROL";

    private static final int TRANSACTION_REQUEST = 1;
    private static final long TIMEOUT_DEFAULT_MS = 15000;
    private static final long TIMEOUT_MIN_MS = 1000;
    private static final long TIMEOUT_MAX_MS = 30000;
    // Waits inside a command end this much before the caller gives up, so
    // that "still loading" still arrives as an answer and not as a timeout.
    private static final long ANSWER_MARGIN_MS = 400;

    private final Handler mMain = new Handler(Looper.getMainLooper());

    private final Binder mBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != TRANSACTION_REQUEST) {
                return super.onTransact(code, data, reply, flags);
            }
            // First of all, before anything of the request is looked at.
            boolean allowed = isAllowed(Binder.getCallingUid());
            String response = allowed ? handle(data.readString())
                    : Job.error("not allowed").toString();
            if (reply != null) {
                reply.writeString(response);
            }
            return true;
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    /** Platform-signed: the system and the ROM's own apps. */
    private boolean isAllowed(int uid) {
        PackageManager pm = getPackageManager();
        String[] packages = pm.getPackagesForUid(uid);
        if (packages == null) {
            return false;
        }
        for (String pkg : packages) {
            if (pm.checkSignatures("android", pkg) == PackageManager.SIGNATURE_MATCH) {
                return true;
            }
        }
        return false;
    }

    private String handle(String request) {
        JSONObject req;
        try {
            req = new JSONObject(request != null ? request : "");
        } catch (JSONException e) {
            return Job.error("bad request").toString();
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // A call from inside the app would wait for itself.
            return Job.error("not on the main thread").toString();
        }
        long timeout = Math.max(TIMEOUT_MIN_MS, Math.min(TIMEOUT_MAX_MS,
                req.optLong("timeout", TIMEOUT_DEFAULT_MS)));
        log(req);
        Job job = new Job(req, SystemClock.uptimeMillis() + timeout - ANSWER_MARGIN_MS);
        mMain.post(() -> Commands.run(this, job));
        return job.await(timeout);
    }

    private static void log(JSONObject req) {
        String cmd = req.optString("cmd");
        String action = req.optString("action");
        Log.i(TAG, (isName(cmd) ? cmd : "?")
                + (isName(action) ? " " + action : action.isEmpty() ? "" : " ?"));
    }

    // Command and action names are short words; anything else is not logged.
    private static boolean isName(String s) {
        return s.matches("[a-zA-Z]{1,12}");
    }

    /** One request: answered once, by the command or by the timeout. */
    static final class Job {
        final JSONObject req;
        /** Uptime by which a command should answer, waits included. */
        final long deadline;
        private final CountDownLatch mLatch = new CountDownLatch(1);
        private String mResponse;
        private boolean mDone;

        Job(JSONObject req, long deadline) {
            this.req = req;
            this.deadline = deadline;
        }

        synchronized boolean isDone() {
            return mDone;
        }

        long remaining() {
            return Math.max(0, deadline - SystemClock.uptimeMillis());
        }

        /** Answers with ok:true and the given fields. */
        void reply(JSONObject fields) {
            JSONObject o = fields != null ? fields : new JSONObject();
            try {
                o.put("ok", true);
            } catch (JSONException ignored) {
            }
            finish(o);
        }

        void fail(String error) {
            finish(error(error));
        }

        private synchronized void finish(JSONObject o) {
            if (mDone) {
                return;
            }
            mDone = true;
            mResponse = o.toString();
            mLatch.countDown();
        }

        String await(long timeout) {
            try {
                mLatch.await(timeout, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                if (!mDone) {
                    // Whatever the command still does, its answer is dropped.
                    mDone = true;
                    mResponse = error("timeout").toString();
                }
                return mResponse;
            }
        }

        static JSONObject error(String error) {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", false);
                o.put("error", error);
            } catch (JSONException ignored) {
            }
            return o;
        }
    }
}
