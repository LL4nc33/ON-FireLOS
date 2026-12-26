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

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Settings > System > ON-FireAI: the language model, the voice, how it starts, the memory. */
public class SettingsActivity extends Activity {

    /** Opened from the hint that the speech model is missing: show it and offer to load. */
    static final String EXTRA_ASR = "asr";

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private Page mPage;
    private TextView mUrl;
    private TextView mKey;
    private TextView mModel;
    private TextView mTest;
    private TextView mSearch;
    private TextView mName;
    private TextView mHome;
    private TextView mPrefer;
    private TextView mAvoid;
    private TextView mNews;
    private TextView mBlocked;
    private TextView mEmbed;
    private TextView mWakeWord;
    private TextView mStt;
    /** The speech model on the tablet: loaded, loading or not; null without the library. */
    private TextView mAsr;
    private TextView mAsrLanguage;
    // The whole page: "automatic" reads "here on the tablet" only while the model is there.
    private final ModelStore.Listener mAsrListener = this::refresh;
    private TextView mSttUrl;
    private TextView mSttModel;
    private TextView mMemory;
    private Switch mAssistant;
    private TextView mVoiceProvider;
    private TextView mVoiceUrl;
    private TextView mVoiceKey;
    private TextView mVoiceName;
    private TextView mVoiceModel;
    private Switch mVoiceSystem;
    private TextView mHaUrl;
    private TextView mHaToken;
    private TextView mHaTest;
    private TextView mHaArea;
    private TextView mHaLists;
    private Page.Status mStatus;
    private android.widget.Button mSetup;
    /** Counts the checks, so an old answer does not overwrite a newer one. */
    private int mCheck;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mPage = new Page(this, getString(R.string.app_name));

        mStatus = mPage.status(R.drawable.ic_spark);
        final android.widget.Button tryIt = new android.widget.Button(this, null, 0,
                R.style.Pill);
        tryIt.setText(R.string.status_try);
        tryIt.setOnClickListener(v -> startActivity(new Intent(this, AssistActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        mStatus.actions.addView(tryIt);
        mSetup = new android.widget.Button(this, null, 0, R.style.Pill);
        mSetup.setText(R.string.setup);
        mSetup.setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));
        mStatus.actions.addView(mSetup);

        mPage.section(R.string.section_model);
        mUrl = mPage.row(getString(R.string.pref_url), "", true, v -> editUrl());
        mKey = mPage.row(getString(R.string.pref_key), "", true, v -> editKey());
        mModel = mPage.row(getString(R.string.pref_model), "", true, v -> pickModel());
        mTest = mPage.row(getString(R.string.test_connection), "", false, v -> test());

        mPage.section(R.string.section_about);
        mName = mPage.row(getString(R.string.pref_name), "", true, v -> ask(R.string.pref_name,
                getString(R.string.pref_name_help), Prefs.string(this, Prefs.USER_NAME),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                        | InputType.TYPE_TEXT_FLAG_CAP_WORDS, text -> {
                    Prefs.put(this, Prefs.USER_NAME, text);
                    refresh();
                }));
        mHome = mPage.row(getString(R.string.pref_home), "", true, v -> ask(R.string.pref_home,
                getString(R.string.pref_home_help), Prefs.string(this, Prefs.HOME_PLACE),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, text -> {
                    Prefs.put(this, Prefs.HOME_PLACE, text);
                    refresh();
                }));
        mPage.row(getString(R.string.pref_manage), getString(R.string.pref_manage_summary), false,
                v -> startActivity(new Intent(this, ManageActivity.class)));
        mPage.row(getString(R.string.pref_skills), getString(R.string.pref_skills_summary),
                false, v -> startActivity(new Intent(this, SkillsActivity.class)));

        mPage.section(R.string.section_voice);
        mPage.toggle(getString(R.string.pref_speak), getString(R.string.pref_speak_summary),
                Prefs.flag(this, Prefs.SPEAK), (b, on) -> {
                    Prefs.put(this, Prefs.SPEAK, on);
                    Proactive.schedule(this);
                });
        mPage.toggle(getString(R.string.pref_followup), getString(R.string.pref_followup_summary),
                Prefs.flag(this, Prefs.FOLLOW_UP), (b, on) -> Prefs.put(this, Prefs.FOLLOW_UP, on));
        mPage.toggle(getString(R.string.pref_barge_in), getString(R.string.pref_barge_in_summary),
                Prefs.bargeIn(this), (b, on) -> Prefs.put(this, Prefs.BARGE_IN, on));
        mPage.toggle(getString(R.string.pref_sounds), getString(R.string.pref_sounds_summary),
                Prefs.flag(this, Prefs.SOUNDS), (b, on) -> Prefs.put(this, Prefs.SOUNDS, on));
        mPage.toggle(getString(R.string.pref_listen_now),
                getString(R.string.pref_listen_now_summary), Prefs.flag(this, Prefs.LISTEN_NOW),
                (b, on) -> Prefs.put(this, Prefs.LISTEN_NOW, on));
        mPage.row(getString(R.string.pref_tts), getString(R.string.pref_tts_summary), false,
                v -> startActivity(new Intent("com.android.settings.TTS_SETTINGS")));

        mPage.section(R.string.section_tell);
        mPage.toggle(getString(R.string.pref_tell_events),
                getString(R.string.pref_tell_events_summary), Prefs.flag(this, Prefs.TELL_EVENTS),
                (b, on) -> {
                    Prefs.put(this, Prefs.TELL_EVENTS, on);
                    Proactive.schedule(this);
                });
        mPage.toggle(getString(R.string.pref_tell_warnings),
                getString(R.string.pref_tell_warnings_summary),
                Prefs.flag(this, Prefs.TELL_WARNINGS),
                (b, on) -> {
                    Prefs.put(this, Prefs.TELL_WARNINGS, on);
                    Proactive.schedule(this);
                });
        mPage.toggle(getString(R.string.pref_tell_rain),
                getString(R.string.pref_tell_rain_summary), Prefs.flag(this, Prefs.TELL_RAIN),
                (b, on) -> {
                    Prefs.put(this, Prefs.TELL_RAIN, on);
                    Proactive.schedule(this);
                });

        mPage.section(R.string.section_own_voice);
        mVoiceProvider = mPage.row(getString(R.string.pref_voice_provider), "", true,
                v -> pickVoiceProvider());
        mVoiceUrl = mPage.row(getString(R.string.pref_voice_url), "", true, v -> ask(
                R.string.pref_voice_url, getString(R.string.pref_voice_url_help),
                Prefs.string(this, Prefs.TTS_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                text -> voiceSet(Prefs.TTS_URL, text)));
        mVoiceKey = mPage.row(getString(R.string.pref_key), "", true, v -> ask(
                R.string.pref_key, null, Prefs.string(this, Prefs.TTS_KEY),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                text -> voiceSet(Prefs.TTS_KEY, text)));
        mVoiceName = mPage.row(getString(R.string.pref_voice_name), "", true, v -> ask(
                R.string.pref_voice_name, getString(R.string.pref_voice_name_help),
                Prefs.string(this, Prefs.TTS_VOICE), InputType.TYPE_CLASS_TEXT,
                text -> voiceSet(Prefs.TTS_VOICE, text)));
        mVoiceModel = mPage.row(getString(R.string.pref_voice_model), "", true, v -> ask(
                R.string.pref_voice_model, null, Prefs.string(this, Prefs.TTS_MODEL),
                InputType.TYPE_CLASS_TEXT, text -> voiceSet(Prefs.TTS_MODEL, text)));
        mVoiceSystem = mPage.toggle(getString(R.string.pref_voice_system),
                getString(R.string.pref_voice_system_summary), isSystemVoice(this),
                (b, on) -> setSystemVoice(on));
        mPage.row(getString(R.string.pref_voice_try), "", false, v -> tryVoice());

        mPage.section(R.string.section_listen);
        mStt = mPage.row(getString(R.string.pref_stt), "", true, v -> pickStt());
        if (LocalSpeech.possible()) {
            mAsrLanguage = mPage.row(getString(R.string.pref_asr_language), "", true,
                    v -> pickAsrLanguage());
            mAsr = mPage.row(getString(R.string.pref_asr), "", true, v -> asrTapped());
        }
        mSttUrl = mPage.row(getString(R.string.pref_stt_url), "", true, v -> ask(
                R.string.pref_stt_url, getString(R.string.pref_stt_url_help),
                Prefs.string(this, Prefs.STT_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.STT_URL, text);
                    refresh();
                }));
        mSttModel = mPage.row(getString(R.string.pref_stt_model), "", true, v -> ask(
                R.string.pref_stt_model, null, Prefs.string(this, Prefs.STT_MODEL),
                InputType.TYPE_CLASS_TEXT, text -> {
                    Prefs.put(this, Prefs.STT_MODEL, text);
                    refresh();
                }));

        mPage.section(R.string.section_wake);
        mPage.toggle(getString(R.string.pref_wake), getString(
                WakeWord.available() ? R.string.pref_wake_summary : R.string.pref_wake_missing),
                WakeWord.wanted(this), (b, on) -> {
                    Prefs.put(this, Prefs.WAKE, on);
                    WakeWord.apply(this);
                });
        mWakeWord = mPage.row(getString(R.string.pref_wake_word), "", true, v -> pickWakeWord());
        mPage.toggle(getString(R.string.pref_wake_charging),
                getString(R.string.pref_wake_charging_summary),
                Prefs.flag(this, Prefs.WAKE_CHARGING_ONLY), (b, on) -> {
                    Prefs.put(this, Prefs.WAKE_CHARGING_ONLY, on);
                });

        mPage.section(R.string.section_start);
        mAssistant = mPage.toggle(getString(R.string.pref_assistant), "", isAssistant(this),
                (b, on) -> setAssistant(this, on));

        mPage.section(R.string.section_screen);
        mPage.toggle(getString(R.string.pref_screen), getString(R.string.pref_screen_summary),
                Prefs.flag(this, Prefs.SCREEN, false) && ScreenAgent.enabled(this),
                (b, on) -> {
                    Prefs.put(this, Prefs.SCREEN, on);
                    ScreenAgent.setEnabled(this, on);
                });
        mBlocked = mPage.row(getString(R.string.pref_screen_blocked), "", false,
                v -> pickBlocked());
        mPage.toggle(getString(R.string.pref_notifications),
                getString(R.string.pref_notifications_summary),
                Prefs.flag(this, Prefs.NOTIFICATIONS, false)
                        && NotificationWatcher.enabled(this),
                (b, on) -> {
                    Prefs.put(this, Prefs.NOTIFICATIONS, on);
                    if (on && !NotificationWatcher.enabled(this)) {
                        // Only the user may grant it, on Android's own page.
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    }
                });

        mPage.section(R.string.section_home);
        mHaUrl = mPage.row(getString(R.string.pref_ha_url), "", true, v -> ask(
                R.string.pref_ha_url, getString(R.string.pref_ha_url_help),
                Prefs.string(this, Prefs.HA_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.HA_URL, text);
                    refresh();
                    testHome();
                    HomeWatch.apply(this);
                }));
        mHaToken = mPage.row(getString(R.string.pref_ha_token), "", true, v -> ask(
                R.string.pref_ha_token, getString(R.string.pref_ha_token_help),
                Prefs.string(this, Prefs.HA_TOKEN),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, text -> {
                    Prefs.put(this, Prefs.HA_TOKEN, text);
                    refresh();
                    testHome();
                    HomeWatch.apply(this);
                }));
        mHaTest = mPage.row(getString(R.string.pref_ha_test), "", false, v -> testHome());
        mHaArea = mPage.row(getString(R.string.pref_ha_area), "", true, v -> pickArea());
        mPage.toggle(getString(R.string.pref_ha_doorbell),
                getString(R.string.pref_ha_doorbell_summary),
                Prefs.flag(this, Prefs.HA_DOORBELL, true),
                (b, on) -> {
                    Prefs.put(this, Prefs.HA_DOORBELL, on);
                    HomeWatch.apply(this);
                });
        mHaLists = mPage.row(getString(R.string.pref_ha_lists), "", true, v -> pickLists());

        mPage.section(R.string.section_tools);
        mSearch = mPage.row(getString(R.string.pref_search), "", true, v -> editSearch());
        mPrefer = mPage.row(getString(R.string.pref_sites_prefer), "", true, v -> ask(
                R.string.pref_sites_prefer, getString(R.string.pref_sites_prefer_help),
                Prefs.string(this, Prefs.SITES_PREFER),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.SITES_PREFER, text);
                    refresh();
                }));
        mAvoid = mPage.row(getString(R.string.pref_sites_avoid), "", true, v -> ask(
                R.string.pref_sites_avoid, getString(R.string.pref_sites_avoid_help),
                Prefs.string(this, Prefs.SITES_AVOID),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.SITES_AVOID, text);
                    refresh();
                }));
        mNews = mPage.row(getString(R.string.pref_news), "", true, v -> ask(R.string.pref_news,
                getString(R.string.pref_news_help), Prefs.string(this, Prefs.NEWS_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.NEWS_URL, text);
                    refresh();
                }));

        mPage.section(R.string.section_memory);
        mMemory = mPage.row(getString(R.string.pref_memory), "", false,
                v -> startActivity(new Intent(this, MemoryActivity.class)));
        mEmbed = mPage.row(getString(R.string.pref_embed), "", true, v -> ask(
                R.string.pref_embed, getString(R.string.pref_embed_help),
                Prefs.string(this, Prefs.EMBED_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.EMBED_URL, text);
                    Embeddings.reset();
                    refresh();
                }));
        mPage.toggle(getString(R.string.pref_learn), getString(R.string.pref_learn_summary),
                Prefs.flag(this, Prefs.LEARN), (b, on) -> Prefs.put(this, Prefs.LEARN, on));
        mPage.toggle(getString(R.string.pref_keep_log), getString(R.string.pref_keep_log_summary),
                Prefs.flag(this, Prefs.KEEP_LOG), (b, on) -> Prefs.put(this, Prefs.KEEP_LOG, on));

        // MCP servers: each one's tools are lent to the model.
        mPage.section(R.string.section_mcp);
        final java.util.List<Mcp.Server> servers = Mcp.servers(this);
        for (int i = 0; i < servers.size(); i++) {
            final int index = i;
            final Mcp.Server server = servers.get(i);
            final TextView summary = mPage.row(server.url,
                    getString(server.on ? R.string.testing : R.string.mcp_off), server.on,
                    v -> editServer(index));
            if (server.on && !HomeAssistant.isFullHomeMcp(server.url)) {
                countTools(server, index + 1, summary);
            } else if (HomeAssistant.isFullHomeMcp(server.url)) {
                // Its full server may reach things never exposed to voice assistants.
                Page.setSummary(summary, getString(R.string.mcp_home_full));
            }
        }
        mPage.row(getString(R.string.mcp_add), "", false, v -> editServer(-1));
    }

    private void countTools(Mcp.Server server, int index, TextView summary) {
        new Thread(() -> {
            String text;
            boolean ok;
            try {
                text = getString(R.string.mcp_tools, Mcp.tools(server, index).size());
                ok = true;
            } catch (Exception e) {
                text = getString(R.string.mcp_error, LlmClient.describe(this, e));
                ok = false;
            }
            final String shown = text;
            final boolean good = ok;
            mMain.post(() -> {
                Page.setSummary(summary, shown);
                summary.setTextColor(getColor(good ? R.color.accent
                        : R.color.on_background_quiet));
            });
        }).start();
    }

    /** Adds (index -1) or changes a server: its address, its key, on/off, remove. */
    private void editServer(int index) {
        final java.util.List<Mcp.Server> servers = Mcp.servers(this);
        final Mcp.Server server = index >= 0 ? servers.get(index) : new Mcp.Server();
        final EditText url = new EditText(this);
        url.setHint("http://server:8000/mcp");
        url.setText(server.url);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText key = new EditText(this);
        key.setHint(R.string.mcp_key);
        key.setText(server.key);
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final Switch on = new Switch(this);
        on.setText(R.string.mcp_on);
        on.setChecked(server.on);
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(mPage.dp(24), mPage.dp(8), mPage.dp(24), 0);
        box.addView(url);
        box.addView(key);
        if (index >= 0) {
            box.addView(on);
        }
        final AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(index >= 0 ? R.string.section_mcp : R.string.mcp_add)
                .setMessage(R.string.mcp_add_help)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    server.url = url.getText().toString().trim();
                    server.key = key.getText().toString().trim();
                    server.on = index < 0 || on.isChecked();
                    if (index < 0 && !server.url.isEmpty()) {
                        servers.add(server);
                    } else if (index >= 0 && server.url.isEmpty()) {
                        servers.remove(index);
                    }
                    Mcp.save(this, servers);
                    recreate();
                });
        if (index >= 0) {
            dialog.setNeutralButton(R.string.mcp_remove, (d, w) -> {
                servers.remove(index);
                Mcp.save(this, servers);
                recreate();
            });
        }
        dialog.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ModelStore.addListener(mAsrListener);
        refresh();
        checkStatus();
        if (getIntent().getBooleanExtra(EXTRA_ASR, false) && mAsr != null) {
            // Once: back here later shows the page as it is.
            getIntent().removeExtra(EXTRA_ASR);
            mAsr.post(this::showAsr);
        }
    }

    /** Scrolls to the listening rows and offers the speech model when it is not there. */
    private void showAsr() {
        android.view.ViewParent p = mStt.getParent();
        while (p != null && !(p instanceof android.widget.ScrollView)) {
            p = p.getParent();
        }
        if (p != null) {
            final android.widget.ScrollView scroll = (android.widget.ScrollView) p;
            final android.graphics.Rect r = new android.graphics.Rect();
            mStt.getDrawingRect(r);
            scroll.offsetDescendantRectToMyCoords(mStt, r);
            // The section's title above the first row stays in sight.
            scroll.smoothScrollTo(0, Math.max(0, r.top - mPage.dp(160)));
        }
        final ModelStore.State state = ModelStore.state(this);
        if (state == ModelStore.State.MISSING || state == ModelStore.State.FAILED) {
            offerAsr();
        }
    }

    @Override
    protected void onPause() {
        ModelStore.removeListener(mAsrListener);
        super.onPause();
    }

    /** The speech model's row: what it is now, with the progress while it loads. */
    private void refreshAsr() {
        if (mAsr == null || isDestroyed()) {
            return;
        }
        final String total = android.text.format.Formatter.formatShortFileSize(this,
                ModelStore.totalBytes(this));
        final String summary;
        switch (ModelStore.state(this)) {
            case READY:
                summary = getString(R.string.asr_state_ready, total);
                break;
            case LOADING:
                summary = getString(R.string.asr_state_loading,
                        android.text.format.Formatter.formatShortFileSize(this,
                                ModelStore.done(this)), total,
                        (int) (100 * ModelStore.done(this) / ModelStore.totalBytes(this)));
                break;
            case WAITING:
                summary = getString(ModelStore.waitingForCharger(this)
                        ? R.string.asr_state_waiting_charger : R.string.asr_state_waiting);
                break;
            case FAILED:
                summary = getString(ModelStore.error(this));
                break;
            default:
                summary = getString(R.string.asr_state_missing, total);
                break;
        }
        Page.setSummary(mAsr, summary);
        final String name = asrLanguage(ModelStore.current(this));
        Page.setSummary(mAsrLanguage, Prefs.string(this, Prefs.ASR_LANGUAGE).isEmpty()
                ? getString(R.string.asr_language_auto, name) : name);
    }

    private String asrLanguage(ModelStore.Model model) {
        return getString(model == ModelStore.GERMAN ? R.string.asr_language_de
                : R.string.asr_language_en);
    }

    private void pickAsrLanguage() {
        final String[] values = { "", "de", "en" };
        final String[] names = {
            getString(R.string.asr_language_auto, getString(Spoken.germanLocale()
                    ? R.string.asr_language_de : R.string.asr_language_en)),
            getString(R.string.asr_language_de), getString(R.string.asr_language_en) };
        final int checked = Math.max(0, java.util.Arrays.asList(values).indexOf(
                Prefs.string(this, Prefs.ASR_LANGUAGE)));
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_asr_language)
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    ModelStore.setLanguage(this, values[which]);
                    d.dismiss();
                    refresh();
                    final ModelStore.State model = ModelStore.state(this);
                    if (ModelStore.wanted(this) && (model == ModelStore.State.MISSING
                            || model == ModelStore.State.FAILED)) {
                        offerAsr();
                    }
                })
                .show();
    }

    private void asrTapped() {
        final String total = android.text.format.Formatter.formatShortFileSize(this,
                ModelStore.totalBytes(this));
        switch (ModelStore.state(this)) {
            case READY:
                new AlertDialog.Builder(this)
                        .setTitle(R.string.asr_delete_title)
                        .setMessage(getString(R.string.asr_delete_message, total))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.asr_delete, (d, w) -> {
                            ModelStore.delete(this);
                            refresh();
                        })
                        .show();
                break;
            case LOADING:
            case WAITING:
                new AlertDialog.Builder(this)
                        .setTitle(R.string.asr_cancel_title)
                        .setMessage(R.string.asr_cancel_message)
                        .setNegativeButton(R.string.asr_go_on, null)
                        .setPositiveButton(R.string.asr_cancel, (d, w) -> {
                            ModelStore.cancel(this);
                            refresh();
                        })
                        .show();
                break;
            default:
                offerAsr();
                break;
        }
    }

    /** Asks before loading the speech model (about 130MB). */
    private void offerAsr() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.asr_load_title)
                .setMessage(getString(R.string.asr_load_message,
                        android.text.format.Formatter.formatShortFileSize(this,
                                ModelStore.totalBytes(this)),
                        asrLanguage(ModelStore.current(this))))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.asr_load, (d, w) -> {
                    ModelStore.load(this);
                    refresh();
                })
                .show();
    }

    /** The card at the top: ready (and with which model), or what is missing. */
    private void checkStatus() {
        final int check = ++mCheck;
        final String wake = WakeWord.wanted(this) && WakeWord.available()
                ? getString(R.string.status_wake, WakeWord.word(this))
                : getString(R.string.status_no_wake);
        final boolean configured = Prefs.configured(this);
        // Not set up: the card offers the guided start instead of trying.
        mSetup.setVisibility(configured ? android.view.View.GONE : android.view.View.VISIBLE);
        ((android.view.View) mStatus.actions.getChildAt(0)).setVisibility(
                configured ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!configured) {
            mStatus.title.setText(R.string.status_setup);
            mStatus.line.setText(R.string.status_setup_line);
            return;
        }
        mStatus.title.setText(R.string.status_checking);
        mStatus.line.setText(wake);
        final LlmClient client = client();
        new Thread(() -> {
            String title;
            String line;
            try {
                final String model = client.model();
                title = getString(R.string.status_ready);
                line = (model.isEmpty() ? "" : shortModel(model) + " · ") + wake;
            } catch (Exception e) {
                title = getString(R.string.status_offline);
                line = LlmClient.describe(this, e);
            }
            final String t = title;
            final String l = line;
            mMain.post(() -> {
                if (check == mCheck && !isDestroyed()) {
                    mStatus.title.setText(t);
                    mStatus.line.setText(l);
                }
            });
        }).start();
    }

    /** "Mistral-7B-Instruct-UD-Q4_K_M.gguf" reads as "Mistral-7B-Instruct". */
    static String shortModel(String model) {
        String m = model.replaceAll("(?i)\\.gguf$", "");
        m = m.substring(m.lastIndexOf('/') + 1);
        m = m.replaceAll("(?i)[-_.](UD-)?(Q\\d.*|IQ\\d.*|F16|BF16|FP16|GGUF)$", "");
        return m.isEmpty() ? model : m;
    }

    private void refresh() {
        refreshAsr();
        final String name = Prefs.string(this, Prefs.USER_NAME);
        Page.setSummary(mName, name.isEmpty() ? getString(R.string.pref_name_empty) : name);
        final String home = Prefs.string(this, Prefs.HOME_PLACE);
        Page.setSummary(mHome, home.isEmpty() ? getString(R.string.pref_home_empty,
                Tools.zoneCityShown()) : home);
        final String prefer = Prefs.string(this, Prefs.SITES_PREFER);
        Page.setSummary(mPrefer, prefer.isEmpty() ? getString(R.string.pref_sites_none) : prefer);
        final String avoid = Prefs.string(this, Prefs.SITES_AVOID);
        Page.setSummary(mAvoid, avoid.isEmpty() ? getString(R.string.pref_sites_none) : avoid);
        final String news = Prefs.string(this, Prefs.NEWS_URL);
        Page.setSummary(mNews, news.isEmpty() ? getString(R.string.pref_news_empty) : news);
        final String url = Prefs.string(this, Prefs.URL);
        Page.setSummary(mUrl, url.isEmpty() ? getString(R.string.pref_url_empty) : url);
        Page.setSummary(mKey, getString(Prefs.string(this, Prefs.API_KEY).isEmpty()
                ? R.string.key_none : R.string.key_set));
        final String model = Prefs.string(this, Prefs.MODEL);
        Page.setSummary(mModel, model.isEmpty() ? getString(R.string.model_auto) : model);
        final String haUrl = Prefs.string(this, Prefs.HA_URL);
        Page.setSummary(mHaUrl, haUrl.isEmpty() ? getString(R.string.ha_url_empty) : haUrl);
        Page.setSummary(mHaToken, getString(Prefs.string(this, Prefs.HA_TOKEN).isEmpty()
                ? R.string.key_none : R.string.key_set));
        if (!HomeAssistant.configured(this)) {
            Page.setSummary(mHaTest, getString(R.string.ha_not_set));
        }
        final String haArea = Prefs.string(this, Prefs.HA_AREA);
        Page.setSummary(mHaArea, haArea.isEmpty() ? getString(R.string.ha_area_none) : haArea);
        Page.setSummary(mHaLists, getString(R.string.ha_lists_summary,
                listLink("einkauf"), listLink("todo")));
        final boolean eleven = Prefs.elevenLabs(this);
        Page.setSummary(mVoiceProvider, getString(eleven ? R.string.voice_elevenlabs
                : R.string.voice_openai));
        mVoiceUrl.setVisibility(eleven ? android.view.View.GONE : android.view.View.VISIBLE);
        ((android.view.View) mVoiceUrl.getParent()).setVisibility(eleven ? android.view.View.GONE : android.view.View.VISIBLE);
        final String voiceUrl = Prefs.string(this, Prefs.TTS_URL);
        Page.setSummary(mVoiceUrl, voiceUrl.isEmpty() ? getString(R.string.voice_url_empty)
                : voiceUrl);
        Page.setSummary(mVoiceKey, getString(Prefs.string(this, Prefs.TTS_KEY).isEmpty()
                ? R.string.key_none : R.string.key_set));
        final String voiceName = Prefs.string(this, Prefs.TTS_VOICE);
        Page.setSummary(mVoiceName, voiceName.isEmpty() ? getString(R.string.voice_name_default)
                : voiceName);
        final String voiceModel = Prefs.string(this, Prefs.TTS_MODEL);
        Page.setSummary(mVoiceModel, voiceModel.isEmpty()
                ? getString(R.string.voice_model_default) : voiceModel);
        Page.setQuietly(mVoiceSystem, isSystemVoice(this));
        final String mode = Prefs.sttMode(this);
        Page.setSummary(mStt, getString("server".equals(mode) ? R.string.stt_server
                : "google".equals(mode) ? R.string.stt_google
                : "tablet".equals(mode) ? R.string.stt_tablet
                : WhisperInput.local(this) ? R.string.stt_auto_tablet : R.string.stt_auto));
        final String sttUrl = Prefs.string(this, Prefs.STT_URL);
        Page.setSummary(mSttUrl, sttUrl.isEmpty() ? getString(R.string.pref_stt_url_empty)
                : sttUrl);
        final String sttModel = Prefs.string(this, Prefs.STT_MODEL);
        Page.setSummary(mSttModel, sttModel.isEmpty() ? getString(R.string.stt_model_default)
                : sttModel);
        Page.setSummary(mWakeWord, WakeWord.word(this));
        final String embed = Prefs.string(this, Prefs.EMBED_URL);
        Page.setSummary(mEmbed, embed.isEmpty() ? getString(R.string.pref_embed_empty) : embed);
        final int blocked = Tools.blocked(this).size();
        Page.setSummary(mBlocked, blocked == 0 ? getString(R.string.pref_screen_blocked_none)
                : getString(R.string.pref_screen_blocked_some, blocked));
        final String search = Prefs.string(this, Prefs.SEARCH_URL);
        Page.setSummary(mSearch, search.isEmpty() ? getString(R.string.pref_search_empty)
                : search);
        final Store store = Store.get(this);
        final int notes = store.notes().size();
        final int days = store.days().size();
        Page.setSummary(mMemory, getResources().getQuantityString(R.plurals.memory_notes, notes,
                notes) + ", " + getResources().getQuantityString(R.plurals.memory_days, days,
                days));
        final boolean assistant = isAssistant(this);
        Page.setQuietly(mAssistant, assistant);
    }

    // ---------------------------------------------------------------- the assistant

    static ComponentName component(Context context) {
        return new ComponentName(context, AssistActivity.class);
    }

    static boolean isAssistant(Context context) {
        final String current = Settings.Secure.getString(context.getContentResolver(),
                "assistant");
        return component(context).flattenToString().equals(current);
    }

    static void setAssistant(Context context, boolean on) {
        Settings.Secure.putString(context.getContentResolver(), "assistant",
                on ? component(context).flattenToString() : "");
        Prefs.put(context, Prefs.ASSISTANT_SET, true);
    }

    // ---------------------------------------------------------------- dialogs

    private interface OnText {
        void done(String text);
    }

    private void ask(int title, String message, String value, int inputType, OnText done) {
        final EditText field = new EditText(this);
        field.setText(value);
        field.setSelection(field.getText().length());
        // Before the type: afterwards it would undo the dots of a password field.
        field.setSingleLine(true);
        field.setInputType(inputType);
        final FrameLayout box = new FrameLayout(this);
        box.setPadding(mPage.dp(24), mPage.dp(8), mPage.dp(24), 0);
        box.addView(field);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> done.done(field.getText().toString()))
                .show();
        field.requestFocus();
    }

    private void editUrl() {
        ask(R.string.pref_url, getString(R.string.pref_url_help), Prefs.string(this, Prefs.URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.URL, text);
                    refresh();
                    if (!text.trim().isEmpty()) {
                        test();
                    }
                });
    }

    private void editKey() {
        ask(R.string.pref_key, null, Prefs.string(this, Prefs.API_KEY),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, text -> {
                    Prefs.put(this, Prefs.API_KEY, text);
                    refresh();
                });
    }

    private void editSearch() {
        ask(R.string.pref_search, getString(R.string.pref_search_help),
                Prefs.string(this, Prefs.SEARCH_URL),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, text -> {
                    Prefs.put(this, Prefs.SEARCH_URL, text);
                    refresh();
                });
    }

    /** The wake word: one of the tried ones, or one's own (English sounds work best). */
    private void pickWakeWord() {
        final String[] names = new String[WakeWord.PRESETS.length + 1];
        for (int i = 0; i < WakeWord.PRESETS.length; i++) {
            names[i] = WakeWord.PRESETS[i][0];
        }
        names[names.length - 1] = getString(R.string.wake_own);
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_wake_word)
                .setItems(names, (d, which) -> {
                    if (which < WakeWord.PRESETS.length) {
                        setWakeWord(names[which]);
                    } else {
                        ask(R.string.wake_own, getString(R.string.wake_own_help),
                                Prefs.get(this).getString(Prefs.WAKE_WORD, ""),
                                InputType.TYPE_CLASS_TEXT, this::setWakeWord);
                    }
                })
                .show();
    }

    private void setWakeWord(String word) {
        if (word.trim().isEmpty()) {
            return;
        }
        Prefs.get(this).edit().putString(Prefs.WAKE_WORD, word.trim()).apply();
        // The service picks the new word up when it starts again.
        stopService(new Intent(this, WakeWord.class));
        WakeWord.apply(this);
        refresh();
    }

    /** The apps the screen agent never reads, picked from the installed ones. */
    private void pickBlocked() {
        final android.content.pm.PackageManager pm = getPackageManager();
        final java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        apps.sort((a, b) -> a.loadLabel(pm).toString()
                .compareToIgnoreCase(b.loadLabel(pm).toString()));
        final java.util.List<String> blocked = Tools.blocked(this);
        final String[] names = new String[apps.size()];
        final boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            names[i] = apps.get(i).loadLabel(pm).toString();
            checked[i] = blocked.contains(apps.get(i).activityInfo.packageName);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_screen_blocked)
                .setMultiChoiceItems(names, checked, (d, which, on) -> checked[which] = on)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    final java.util.List<String> list = new java.util.ArrayList<>();
                    for (int i = 0; i < apps.size(); i++) {
                        if (checked[i]) {
                            list.add(apps.get(i).activityInfo.packageName);
                        }
                    }
                    Prefs.put(this, Prefs.SCREEN_BLOCKED, android.text.TextUtils.join(",", list));
                    refresh();
                })
                .show();
    }

    private void pickStt() {
        // On the tablet is offered where the library is; its model is loaded when chosen.
        final boolean tablet = LocalSpeech.possible();
        final String[] modes = tablet ? new String[] { "auto", "tablet", "server", "google" }
                : new String[] { "auto", "google", "server" };
        final String[] names = tablet
                ? new String[] { getString(R.string.stt_auto), getString(R.string.stt_tablet),
                        getString(R.string.stt_server), getString(R.string.stt_google) }
                : new String[] { getString(R.string.stt_auto), getString(R.string.stt_google),
                        getString(R.string.stt_server) };
        final String current = Prefs.sttMode(this);
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(current)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_stt)
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    Prefs.get(this).edit().putString(Prefs.STT_MODE, modes[which]).apply();
                    d.dismiss();
                    refresh();
                    // Chosen to be read here (or automatic without a server): its model
                    // is offered when it is not there and not on its way.
                    final ModelStore.State model = ModelStore.state(this);
                    if (tablet && ModelStore.wanted(this) && (model == ModelStore.State.MISSING
                            || model == ModelStore.State.FAILED)) {
                        offerAsr();
                    }
                })
                .show();
    }

    /** Reaches Home Assistant and says how many things it knows. */
    private void testHome() {
        if (!HomeAssistant.configured(this)) {
            Page.setSummary(mHaTest, getString(R.string.ha_not_set));
            return;
        }
        Page.setSummary(mHaTest, getString(R.string.testing));
        new Thread(() -> {
            String text;
            try {
                HomeIndex.stale();
                final int things = HomeIndex.all(this).size();
                final int areas = HomeIndex.areas(this).size();
                text = getString(R.string.ha_ok_areas, things, areas)
                        + (HomeIndex.viaMcp() ? getString(R.string.ha_ok_exposed) : "");
                final int bells = HomeWatch.doorbells(this).size();
                if (bells > 0) {
                    text += getString(R.string.ha_ok_doorbells, bells);
                }
            } catch (Exception e) {
                text = LlmClient.describe(this, e);
            }
            final String shown = text;
            mMain.post(() -> Page.setSummary(mHaTest, shown));
        }).start();
    }

    /** Where a list is kept, as the settings say it: the Home Assistant list or the tablet. */
    private String listLink(String list) {
        final String kept = Prefs.string(this, Prefs.HA_LIST + list);
        if (!HomeAssistant.configured(this) || kept.isEmpty() || "-".equals(kept)) {
            return getString(kept.isEmpty() && HomeAssistant.configured(this)
                    ? R.string.ha_list_auto : R.string.ha_list_tablet);
        }
        return kept;
    }

    /** Which Home Assistant to-do list the shopping and the to-do list are. */
    private void pickLists() {
        if (!HomeAssistant.configured(this)) {
            Page.setSummary(mHaTest, getString(R.string.ha_not_set));
            return;
        }
        final String[] which = { "einkauf", "todo" };
        final String[] names = { getString(R.string.list_shopping),
                getString(R.string.list_todo) };
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_ha_lists)
                .setItems(names, (d, i) -> pickList(which[i], names[i]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickList(String list, String title) {
        new Thread(() -> {
            java.util.List<HomeTodo.TodoList> lists;
            try {
                HomeTodo.stale();
                lists = HomeTodo.lists(this);
            } catch (Exception e) {
                final String error = LlmClient.describe(this, e);
                mMain.post(() -> Page.setSummary(mHaLists, error));
                return;
            }
            final String[] names = new String[lists.size() + 1];
            names[0] = getString(R.string.ha_list_tablet);
            final String kept = Prefs.string(this, Prefs.HA_LIST + list);
            int checked = 0;
            for (int i = 0; i < lists.size(); i++) {
                names[i + 1] = lists.get(i).name;
                if (lists.get(i).id.equals(kept)) {
                    checked = i + 1;
                }
            }
            final int current = checked;
            mMain.post(() -> new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setSingleChoiceItems(names, current, (d, which) -> {
                        Prefs.put(this, Prefs.HA_LIST + list, which == 0 ? "-"
                                : lists.get(which - 1).id);
                        d.dismiss();
                        refresh();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show());
        }).start();
    }

    /** Where this tablet stands, from Home Assistant's areas: "Licht an" means there. */
    private void pickArea() {
        if (!HomeAssistant.configured(this)) {
            Page.setSummary(mHaTest, getString(R.string.ha_not_set));
            return;
        }
        new Thread(() -> {
            java.util.List<String> areas;
            try {
                areas = HomeIndex.areas(this);
            } catch (Exception e) {
                final String error = LlmClient.describe(this, e);
                mMain.post(() -> Page.setSummary(mHaTest, error));
                return;
            }
            final String[] names = new String[areas.size() + 1];
            names[0] = getString(R.string.ha_area_none);
            int checked = 0;
            for (int i = 0; i < areas.size(); i++) {
                names[i + 1] = areas.get(i);
                if (areas.get(i).equals(Prefs.string(this, Prefs.HA_AREA))) {
                    checked = i + 1;
                }
            }
            final int current = checked;
            mMain.post(() -> new AlertDialog.Builder(this)
                    .setTitle(R.string.pref_ha_area)
                    .setSingleChoiceItems(names, current, (d, which) -> {
                        Prefs.put(this, Prefs.HA_AREA, which == 0 ? "" : names[which]);
                        d.dismiss();
                        refresh();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show());
        }).start();
    }

    private void voiceSet(String key, String value) {
        Prefs.put(this, key, value);
        Session.get(this).voiceChanged();
        refresh();
    }

    private void pickVoiceProvider() {
        final String[] ids = { "openai", "elevenlabs" };
        final String[] names = { getString(R.string.voice_openai),
                getString(R.string.voice_elevenlabs) };
        final int checked = Prefs.elevenLabs(this) ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_voice_provider)
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    d.dismiss();
                    voiceSet(Prefs.TTS_PROVIDER, ids[which]);
                })
                .show();
    }

    static boolean isSystemVoice(Context context) {
        return context.getPackageName().equals(Settings.Secure.getString(
                context.getContentResolver(), "tts_default_synth"));
    }

    /**
     * The tablet's voice: ON-FireAI's for every app, or back to the one there was (Google's
     * where it is installed). ON-FireAI may set it as a system app.
     */
    private void setSystemVoice(boolean on) {
        final String before = Settings.Secure.getString(getContentResolver(),
                "tts_default_synth");
        if (on) {
            if (before != null && !before.equals(getPackageName())) {
                Prefs.put(this, "tts_before", before);
            }
            Settings.Secure.putString(getContentResolver(), "tts_default_synth",
                    getPackageName());
        } else {
            final String back = Prefs.string(this, "tts_before");
            Settings.Secure.putString(getContentResolver(), "tts_default_synth",
                    back.isEmpty() ? "com.google.android.tts" : back);
        }
    }

    /** A sentence in the voice as it is set now. */
    private void tryVoice() {
        final android.speech.tts.TextToSpeech[] tts = new android.speech.tts.TextToSpeech[1];
        tts[0] = new android.speech.tts.TextToSpeech(this, status -> {
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                tts[0].speak(getString(R.string.voice_sample),
                        android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "try");
                mMain.postDelayed(() -> tts[0].shutdown(), 20000);
            }
        }, ServerVoice.configured(this) ? getPackageName() : null);
    }

    private LlmClient client() {
        return new LlmClient(Prefs.string(this, Prefs.URL), Prefs.string(this, Prefs.API_KEY),
                Prefs.string(this, Prefs.MODEL));
    }

    private void pickModel() {
        if (!Prefs.configured(this)) {
            editUrl();
            return;
        }
        Page.setSummary(mModel, getString(R.string.testing));
        new Thread(() -> {
            String[] names;
            try {
                final JSONArray models = client().models();
                names = new String[models.length() + 1];
                names[0] = getString(R.string.model_auto);
                for (int i = 0; i < models.length(); i++) {
                    names[i + 1] = models.getJSONObject(i).optString("id");
                }
            } catch (Exception e) {
                names = null;
                final String why = e.getMessage();
                mMain.post(() -> Page.setSummary(mModel, getString(R.string.test_fail, why)));
                return;
            }
            final String[] list = names;
            mMain.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                refresh();
                new AlertDialog.Builder(this)
                        .setTitle(R.string.pref_model)
                        .setItems(list, (d, which) -> {
                            Prefs.put(this, Prefs.MODEL, which == 0 ? "" : list[which]);
                            refresh();
                        })
                        .show();
            });
        }).start();
    }

    /** Asks the model for a word and shows how long the whole answer took. */
    private void test() {
        if (!Prefs.configured(this)) {
            editUrl();
            return;
        }
        Page.setSummary(mTest, getString(R.string.testing));
        mTest.setTextColor(getColor(R.color.on_background_quiet));
        final LlmClient client = client();
        new Thread(() -> {
            final long start = SystemClock.elapsedRealtime();
            String result;
            boolean ok;
            try {
                final JSONArray messages = new JSONArray().put(new JSONObject()
                        .put("role", "user").put("content", "Reply with the single word: OK"));
                client.chat(messages, null, null);
                result = getString(R.string.test_ok, SystemClock.elapsedRealtime() - start,
                        client.model());
                ok = true;
            } catch (Exception e) {
                result = getString(R.string.test_fail, LlmClient.describe(this, e));
                ok = false;
            }
            final String text = result;
            final boolean good = ok;
            mMain.post(() -> {
                Page.setSummary(mTest, text);
                mTest.setTextColor(getColor(good ? R.color.accent : R.color.on_background_quiet));
            });
        }).start();
    }
}
