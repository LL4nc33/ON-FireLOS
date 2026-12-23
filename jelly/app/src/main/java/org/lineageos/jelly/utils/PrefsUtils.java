/*
 * Copyright (C) 2017 The LineageOS Project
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

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.lineageos.jelly.R;

public final class PrefsUtils {
    private static final String KEY_SEARCH_ENGINE = "key_search_engine";
    private static final String KEY_HOME_PAGE = "key_home_page";
    private static final String KEY_ADVANCED_SHARE = "key_advanced_share";
    private static final String KEY_LOOKLOCK = "key_looklock";
    private static final String KEY_JS = "key_javascript";
    private static final String KEY_LOCATION = "key_location";
    private static final String KEY_COOKIE = "key_cookie";
    private static final String KEY_DO_NOT_TRACK = "key_do_not_track";
    private static final String KEY_SUGGESTION_PROVIDER = "key_suggestion_provider";
    public static final String KEY_CONTENT_BLOCKER = "key_content_blocker";
    private static final String KEY_PICTURE_IN_PICTURE = "key_picture_in_picture";
    private static final String KEY_DARK_PAGES = "key_dark_pages";
    private static final String KEY_LIGHT_EFFECTS = "key_light_effects";

    public enum SuggestionProviderType {
        BAIDU,
        BING,
        DUCK,
        GOOGLE,
        YAHOO,
        NONE
    }

    private PrefsUtils() {
    }

    public static String getSearchEngine(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String engine = prefs.getString(KEY_SEARCH_ENGINE,
                context.getString(R.string.default_search_engine));
        // ON-FireLOS: a choice saved from the old list moves to its entry in the new one -
        // encrypted Google is gone, the old Yahoo and Yandex addresses found nothing.
        final String moved = MOVED_ENGINES.get(engine);
        if (moved != null) {
            engine = moved;
            prefs.edit().putString(KEY_SEARCH_ENGINE, engine).apply();
        }
        // ON-FireLOS: one's own engine, its address kept beside the choice.
        if (SEARCH_ENGINE_CUSTOM.equals(engine)) {
            engine = prefs.getString(KEY_SEARCH_ENGINE_CUSTOM, null);
        }
        return engine != null ? engine : context.getString(R.string.default_search_engine);
    }

    private static final java.util.Map<String, String> MOVED_ENGINES = new java.util.HashMap<>();
    static {
        MOVED_ENGINES.put("https://encrypted.google.com/search?q={searchTerms}",
                "https://google.com/search?ie=UTF-8&source=android-browser&q={searchTerms}");
        MOVED_ENGINES.put("https://search.yahoo.com/p={searchTerms}",
                "https://search.yahoo.com/search?p={searchTerms}");
        MOVED_ENGINES.put("https://yandex.com/?q={searchTerms}",
                "https://yandex.com/search/?text={searchTerms}");
    }

    public static final String SEARCH_ENGINE_CUSTOM = "custom";
    private static final String KEY_SEARCH_ENGINE_CUSTOM = "key_search_engine_custom";
    private static final String KEY_SEARCH_ENGINE_CUSTOM_NAME = "key_search_engine_custom_name";

    public static String getCustomSearchEngine(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString(KEY_SEARCH_ENGINE_CUSTOM, null);
    }

    public static String getCustomSearchEngineName(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString(KEY_SEARCH_ENGINE_CUSTOM_NAME, null);
    }

    public static void setCustomSearchEngine(Context context, String template, String name) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(KEY_SEARCH_ENGINE_CUSTOM, template)
                .putString(KEY_SEARCH_ENGINE_CUSTOM_NAME, name)
                .putString(KEY_SEARCH_ENGINE, SEARCH_ENGINE_CUSTOM)
                .apply();
    }

    // ON-FireLOS: the address bar at the foot of the screen.
    public static boolean getAddressBarBottom(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("key_address_bar_bottom", false);
    }

    public static String getHomePage(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(KEY_HOME_PAGE, context.getString(R.string.default_home_page));
    }

    public static boolean getAdvancedShare(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_ADVANCED_SHARE, false);
    }

    public static boolean getLookLock(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_LOOKLOCK, false);
    }

    public static boolean getJavascript(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_JS, true);
    }

    public static boolean getLocation(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_LOCATION, true);
    }

    public static boolean getCookie(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_COOKIE, true);
    }

    public static boolean getDoNotTrack(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_DO_NOT_TRACK, false);
    }

    public static boolean getDarkPages(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_DARK_PAGES, false);
    }

    public static void setDarkPages(Context context, boolean dark) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(KEY_DARK_PAGES, dark).apply();
    }

    public static boolean getLightEffects(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_LIGHT_EFFECTS, false);
    }

    public static boolean getPictureInPicture(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_PICTURE_IN_PICTURE, true);
    }

    public static boolean getContentBlocker(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_CONTENT_BLOCKER, true);
    }

    public static SuggestionProviderType getSuggestionProvider(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        try {
            String value = prefs.getString(KEY_SUGGESTION_PROVIDER, null);
            if (value == null) {
                value = context.getString(R.string.default_suggestion_provider);
            }
            return SuggestionProviderType.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return SuggestionProviderType.NONE;
        }
    }

    public static void setHomePage(Context context, String value) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(KEY_HOME_PAGE, value).apply();
    }
}
