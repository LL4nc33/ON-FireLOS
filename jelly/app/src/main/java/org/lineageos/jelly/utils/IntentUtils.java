/*
 * Copyright (C) 2018 The LineageOS Project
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
package org.lineageos.jelly.utils;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;

public final class IntentUtils {
    public static final String EXTRA_DESKTOP_MODE = "extra_desktop_mode";
    public static final String EXTRA_INCOGNITO = "extra_incognito";
    public static final String EXTRA_URL = "extra_url";
    public static final String EXTRA_UI_MODE = "extra_ui_mode";

    public static final String EVENT_URL_RESOLVED = "intent_url_resolved";
    /** Signature permission guarding the app's own receivers. */
    public static final String PERMISSION_INTERNAL = "org.lineageos.jelly.permission.INTERNAL";

    private IntentUtils() {
    }

    /**
     * The chooser's answer belongs to the window it was opened from. Every
     * browser window is a task of its own; two started side by side would
     * otherwise both open the link.
     */
    public static String urlResolvedAction(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            context = ((ContextWrapper) context).getBaseContext();
        }
        return context instanceof Activity
                ? EVENT_URL_RESOLVED + "." + ((Activity) context).getTaskId()
                : EVENT_URL_RESOLVED;
    }
}
