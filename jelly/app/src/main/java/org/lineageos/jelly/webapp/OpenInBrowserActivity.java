/*
 * Copyright (C) 2026 The ON-FireLOS Project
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
package org.lineageos.jelly.webapp;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import org.lineageos.jelly.MainActivity;

/**
 * ON-FireLOS: "Open in browser" in a web app's long-press menu. The launcher only knows
 * the shortcut's id - Android keeps a shortcut's intent from it - so it hands over the
 * web app's key and this looks up the start address. Nothing to show; opens a tab.
 */
public class OpenInBrowserActivity extends Activity {
    public static final String ACTION = "org.lineageos.jelly.action.OPEN_WEBAPP_IN_BROWSER";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WebAppManifest manifest = WebAppStore.get(this,
                getIntent().getStringExtra(WebAppStore.EXTRA_KEY));
        if (manifest != null && manifest.startUrl != null) {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(manifest.startUrl),
                    this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
    }
}
