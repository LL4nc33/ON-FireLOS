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

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Loads the speech model (ModelStore) as a job: it keeps going with the settings closed,
 * waits for the network it was asked to wait for, and is tried again later when the
 * connection broke off or Android stopped it.
 */
public class ModelJob extends JobService {

    private volatile boolean mStopped;

    @Override
    public boolean onStartJob(JobParameters params) {
        mStopped = false;
        new Thread(() -> {
            final boolean ok = ModelStore.run(getApplicationContext());
            if (!mStopped) {
                // A wrong file is not tried again on its own; a broken connection is.
                jobFinished(params, !ok && ModelStore.error(this) == R.string.asr_error_download);
            }
        }, "ONFireAI-asr-load").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // Network gone, charger pulled or Android's time limit: the part stays, go on later.
        mStopped = true;
        ModelStore.stopRunning();
        return true;
    }
}
