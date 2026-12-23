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

package org.lineageos.jelly.webview;

import android.app.Activity;
import android.os.Bundle;

/**
 * Invisible stop between a notification and the browser window it belongs
 * to. Every page is a window of its own; only an activity started from the
 * notification can bring exactly that one back to the front.
 */
public class TaskFrontActivity extends Activity {

    static final String EXTRA_NOTIFICATION = "notification";
    static final String EXTRA_MEDIA = "media";
    static final String EXTRA_TASK = "task";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int key = getIntent().getIntExtra(EXTRA_NOTIFICATION, 0);
        if (key != 0) {
            WebNotify.clicked(this, key);
        } else if (getIntent().getBooleanExtra(EXTRA_MEDIA, false)) {
            WebMedia.open(this);
        } else if (getIntent().getIntExtra(EXTRA_TASK, -1) != -1) {
            try {
                getSystemService(android.app.ActivityManager.class)
                        .moveTaskToFront(getIntent().getIntExtra(EXTRA_TASK, -1), 0);
            } catch (RuntimeException ignored) {
            }
        }
        finish();
    }
}
