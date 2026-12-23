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
package org.lineageos.jelly;

import android.content.Context;
import android.os.Bundle;
import android.net.Uri;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.SwitchPreference;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import android.view.LayoutInflater;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.WebSettings;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.lineageos.jelly.utils.NetworkSecurityPolicyUtils;
import org.lineageos.jelly.utils.PrefsUtils;
import org.lineageos.jelly.utils.SearchEngineFinder;

public class SettingsActivity extends AppCompatActivity {

    // ON-FireLOS: the navigation bar in the page's colour, with dark buttons on a light one.
    // Also used by the passkeys page.
    public static void colourNavigationBar(android.app.Activity activity) {
        final android.util.TypedValue background = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.colorBackground, background, true);
        final android.view.Window window = activity.getWindow();
        window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setNavigationBarColor(background.data);
        if (android.graphics.Color.luminance(background.data) > 0.5f) {
            final android.view.View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_settings);
        colourNavigationBar(this);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_back);
        toolbar.setNavigationOnClickListener(v -> finish());
    }

    public static class MyPreferenceFragment extends PreferenceFragment {

        @Override
        public void onCreate(Bundle savedInstance) {
            super.onCreate(savedInstance);
            addPreferencesFromResource(R.xml.settings);

            PreferenceCategory securityCategory = (PreferenceCategory)
                    findPreference("category_security");

            // ON-FireLOS: "Custom search engine" asks for the site; the summary shows it.
            ListPreference searchEngine = (ListPreference) findPreference("key_search_engine");
            updateSearchEngineSummary(searchEngine);
            searchEngine.setOnPreferenceChangeListener((preference, value) -> {
                if (PrefsUtils.SEARCH_ENGINE_CUSTOM.equals(value)) {
                    editCustomSearchEngine(searchEngine);
                    return false;
                }
                searchEngine.setSummary("%s");
                return true;
            });

            Preference homePage = findPreference("key_home_page");
            homePage.setSummary(PrefsUtils.getHomePage(getContext()));
            homePage.setOnPreferenceClickListener(preference -> {
                editHomePage(preference);
                return true;
            });

            // ON-FireLOS: the passkeys page asks for the passphrase itself.
            findPreference("key_passkeys").setOnPreferenceClickListener(preference -> {
                startActivity(new android.content.Intent(getContext(),
                        org.lineageos.jelly.passkeys.PasskeysActivity.class));
                return true;
            });

            Preference clearCookie = findPreference("key_cookie_clear");
            clearCookie.setOnPreferenceClickListener(preference -> {
                CookieManager.getInstance().removeAllCookies(null);
                // Location grants are per site too, and just as private.
                GeolocationPermissions.getInstance().clearAll();
                Toast.makeText(getContext(), getString(R.string.pref_cookie_clear_done),
                        Toast.LENGTH_LONG).show();
                return true;
            });

            SwitchPreference clearTextTraffic = (SwitchPreference)
                    findPreference("key_clear_text_traffic");
            if (NetworkSecurityPolicyUtils.isSupported()) {
                clearTextTraffic.setOnPreferenceChangeListener((preference, value) -> {
                    NetworkSecurityPolicyUtils.setCleartextTrafficPermitted((Boolean) value);
                    return true;
                });
            } else {
                securityCategory.removePreference(clearTextTraffic);
            }
        }

        private void updateSearchEngineSummary(ListPreference preference) {
            Context context = getContext();
            String custom = PrefsUtils.getCustomSearchEngine(context);
            if (PrefsUtils.SEARCH_ENGINE_CUSTOM.equals(preference.getValue()) && custom != null) {
                String name = PrefsUtils.getCustomSearchEngineName(context);
                String host = Uri.parse(custom).getHost();
                preference.setSummary(name != null ? name : host != null ? host : custom);
            } else {
                preference.setSummary("%s");
            }
        }

        private void editCustomSearchEngine(ListPreference preference) {
            Context context = getContext();
            View view = LayoutInflater.from(context).inflate(R.layout.dialog_homepage_edit,
                    new LinearLayout(context));
            EditText editText = view.findViewById(R.id.homepage_edit_url);
            editText.setHint("search.example.org");
            // The site chosen before, or else the home page if that is a search of one's own.
            String site = PrefsUtils.getCustomSearchEngine(context);
            site = Uri.parse(site != null ? site : PrefsUtils.getHomePage(context)).getHost();
            if (site != null && (PrefsUtils.getCustomSearchEngine(context) != null
                    || !isKnownEngine(site))) {
                editText.setText(site);
                editText.setSelection(site.length());
            }
            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle(R.string.pref_search_engine_custom)
                    .setMessage(R.string.pref_search_engine_custom_message)
                    .setView(view)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            // The site's search address is looked up on the network; the dialog waits for it.
            ok.setOnClickListener(v -> {
                String input = editText.getText().toString().trim();
                if (input.isEmpty()) {
                    editText.setError(getString(R.string.pref_search_engine_custom_message));
                    return;
                }
                ok.setEnabled(false);
                editText.setEnabled(false);
                dialog.setMessage(getString(R.string.pref_search_engine_custom_finding));
                String userAgent = WebSettings.getDefaultUserAgent(context);
                new Thread(() -> {
                    SearchEngineFinder.Engine engine = SearchEngineFinder.find(input, userAgent);
                    view.post(() -> {
                        if (!dialog.isShowing()) {
                            return;
                        }
                        ok.setEnabled(true);
                        editText.setEnabled(true);
                        dialog.setMessage(getString(R.string.pref_search_engine_custom_message));
                        if (engine == null) {
                            editText.setError(
                                    getString(R.string.pref_search_engine_custom_unreachable));
                            return;
                        }
                        PrefsUtils.setCustomSearchEngine(context, engine.template, engine.name);
                        preference.setValue(PrefsUtils.SEARCH_ENGINE_CUSTOM);
                        updateSearchEngineSummary(preference);
                        dialog.dismiss();
                    });
                }).start();
            });
        }

        private boolean isKnownEngine(String host) {
            for (CharSequence value : ((ListPreference) findPreference("key_search_engine"))
                    .getEntryValues()) {
                String known = Uri.parse(value.toString()).getHost();
                // The engine's own domain or one below it - not any name ending the same.
                String domain = known == null ? null : known.replaceFirst("^www\\.", "");
                if (domain != null && (host.equals(domain) || host.endsWith("." + domain))) {
                    return true;
                }
            }
            return false;
        }

        private void editHomePage(Preference preference) {
            Context context = getContext();
            AlertDialog.Builder builder = new AlertDialog.Builder(context);
            AlertDialog alertDialog = builder.create();
            LayoutInflater inflater = alertDialog.getLayoutInflater();

            View homepageView = inflater.inflate(R.layout.dialog_homepage_edit,
                    new LinearLayout(context));
            EditText editText = homepageView.findViewById(R.id.homepage_edit_url);
            editText.setText(PrefsUtils.getHomePage(context));

            builder.setTitle(R.string.pref_start_page_dialog_title)
                    .setMessage(R.string.pref_start_page_dialog_message)
                    .setView(homepageView)
                    .setPositiveButton(android.R.string.ok,
                            (dialog, which) -> {
                                String url = editText.getText().toString().isEmpty() ?
                                        getString(R.string.default_home_page) :
                                        editText.getText().toString();
                                PrefsUtils.setHomePage(context, url);
                                preference.setSummary(url);
                            })
                    .setNeutralButton(R.string.pref_start_page_dialog_reset,
                            (dialog, which) -> {
                                String url = getString(R.string.default_home_page);
                                PrefsUtils.setHomePage(context, url);
                                preference.setSummary(url);
                            })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }
    }
}
