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
import android.os.Handler;
import android.os.Looper;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * The assistant's state, apart from any window: what was said and answered, what it is doing,
 * the voice and the microphone. The sheet only shows it, so a change of design (which rebuilds
 * every window) or an app a tool opened does not cut an answer short.
 */
final class Session implements Agent.Callback, Listening.Callback, Speaker.Callback {

    enum State { IDLE, LISTENING, THINKING, ANSWERING }

    static final int USER = 0;
    static final int ANSWER = 1;
    static final int NOTE = 2;
    static final int SETUP = 3;
    static final int CONFIRM = 4;
    /** An answer card: text holds its JSON. */
    static final int CARD = 5;

    static final class Item {
        final int type;
        String text;

        Item(int type, String text) {
            this.type = type;
            this.text = text;
        }
    }

    interface Ui {
        /** Something changed; whole tells that items came or went, not just the last text. */
        void onSessionChanged(boolean whole);

        /** The sheet should close (the user is done). */
        void onSessionClosed();
    }

    private static Session sInstance;

    /**
     * What a tool started that should wait for the answer to be said (a video, a station):
     * first "Okay, hier ist ...", then the sound - not both at once.
     */
    private static Runnable sAfterAnswer;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable AFTER_ANSWER_LATEST = Session::runAfterAnswer;

    /** Any thread. Runs after the answer has been said, or after 12 s at the latest. */
    static void afterAnswer(Runnable what) {
        MAIN.post(() -> {
            sAfterAnswer = what;
            MAIN.removeCallbacks(AFTER_ANSWER_LATEST);
            MAIN.postDelayed(AFTER_ANSWER_LATEST, 12_000);
        });
    }

    private static void runAfterAnswer() {
        MAIN.removeCallbacks(AFTER_ANSWER_LATEST);
        final Runnable what = sAfterAnswer;
        sAfterAnswer = null;
        if (what != null) {
            // Its own sound starts at full volume, not turned down with the rest.
            Duck.upNow();
            what.run();
        }
    }

    /** Whatever else plays is quieter while ON-FireAI listens, thinks or speaks. */
    private void duck() {
        Duck.set(mContext, state != State.IDLE || mSpeaker.speaking(), 180_000);
    }

    /** Whether ON-FireAI is at an answer: thinking, writing or saying it. */
    static boolean working() {
        final Session s = sInstance;
        return s != null && s.state != State.LISTENING && s.busy();
    }

    /** Whether ON-FireAI's voice is speaking right now. */
    static boolean speaking() {
        final Session s = sInstance;
        return s != null && s.mSpeaker.speaking();
    }

    /** Any thread. Milliseconds since ON-FireAI's voice last stopped; 0 while it speaks. */
    static long quietFor() {
        final Session s = sInstance;
        return s == null ? Long.MAX_VALUE : s.mSpeaker.quietFor();
    }

    /** Main thread. The word was heard: its voice stops at once, not once the sheet is up. */
    static void hush() {
        final Session s = sInstance;
        if (s != null && s.mSpeaker.speaking()) {
            // Only an answer that is in the conversation already (written to its end).
            if (s.state == State.IDLE) {
                Agent.noteInterrupted(s.mSpeaker.lastSaid());
            }
            s.mSpeaker.stop();
        }
    }

    /** Whether ON-FireAI is listening right now (the wake word leaves the microphone to it). */
    static boolean listening() {
        final Session s = sInstance;
        return s != null && s.state == State.LISTENING;
    }

    static synchronized Session get(Context context) {
        if (sInstance == null) {
            sInstance = new Session(context.getApplicationContext());
        }
        return sInstance;
    }

    private final Context mContext;
    private final Agent mAgent;
    private Speaker mSpeaker;
    private final SpeechInput mGoogle;
    private final WhisperInput mWhisper;
    private Listening mListening;

    final List<Item> items = new ArrayList<>();
    final List<String> chips = new ArrayList<>();
    State state = State.IDLE;
    /** A line under the conversation: listening, thinking, a problem. */
    String status = "";

    private Ui mUi;
    private boolean mVisible;
    private boolean mVoiceTurn;
    private boolean mFollowUp;
    /** This recording began while ON-FireAI spoke (the word or a voice said into it). */
    private boolean mOverVoice;
    private Item mLive;

    /** The words of a question still being spoken (shown paler until they are final). */
    boolean isLive(Item item) {
        return item != null && item == mLive;
    }
    private Item mAnswer;
    private final StringBuilder mAnswerText = new StringBuilder();
    private java.util.function.Consumer<Boolean> mPendingConfirm;
    private Item mConfirmItem;
    /** When something last happened, so a conversation long gone starts afresh on screen. */
    private long mLastChange;
    /** The sheet was last shown at the lock screen. */
    private boolean mShownLocked;
    private static final long QUIET = 30 * 60 * 1000;

    private Session(Context context) {
        mContext = context;
        mAgent = new Agent(context, this);
        mSpeaker = new Speaker(context, this);
        mGoogle = new SpeechInput(context, this);
        mWhisper = new WhisperInput(context, this);
        mListening = mGoogle;
    }

    // ---------------------------------------------------------------- the sheet

    void attach(Ui ui) {
        mUi = ui;
        // At the lock screen the sheet does not show what was said while unlocked.
        final boolean locked = Tools.locked(mContext);
        if (locked && !mShownLocked && !busy()) {
            items.clear();
            chips.clear();
            status = "";
        }
        mShownLocked = locked;
        // A conversation that went quiet long ago starts afresh on screen too.
        if (state == State.IDLE && !mSpeaker.speaking()
                && System.currentTimeMillis() - mLastChange > QUIET) {
            items.clear();
            chips.clear();
            status = "";
        }
    }

    void detach(Ui ui) {
        if (mUi == ui) {
            mUi = null;
        }
    }

    /** The sheet is on screen (or not: another app came up, or it is being rebuilt). */
    void setVisible(boolean visible) {
        mVisible = visible;
        // Shown again over the lock screen (it locked while the sheet was open): what was
        // said while unlocked is not for whoever stands there now.
        if (visible && !mShownLocked && Tools.locked(mContext)) {
            if (mPendingConfirm != null) {
                answerConfirm(false);
            }
            mAgent.cancel();
            mSpeaker.stop();
            items.clear();
            chips.clear();
            status = "";
            state = State.IDLE;
            mShownLocked = true;
            changed(true);
        }
        if (visible && ScreenAgent.get() != null) {
            ScreenAgent.get().hidePill();
        }
        if (!visible && state == State.LISTENING) {
            mListening.cancel();
            dropLive();
            setState(State.IDLE);
        }
    }

    boolean busy() {
        // A question of the agent still open counts too: its work goes on after the answer.
        return state != State.IDLE || mSpeaker.speaking() || mPendingConfirm != null;
    }

    /** The pill outside the sheet, when the screen agent can show one. */
    private void pill(CharSequence text) {
        final ScreenAgent agent = ScreenAgent.get();
        if (agent != null && !mVisible && text != null && text.length() > 0) {
            agent.showPill(text);
        }
    }

    @Override
    public void onStep(String tool, String detail) {
        final String text;
        switch (tool) {
            case "weather": text = mContext.getString(R.string.step_weather); break;
            case "calculate": text = mContext.getString(R.string.step_calculate); break;
            case "convert_currency": text = mContext.getString(R.string.step_currency); break;
            case "holidays": text = mContext.getString(R.string.step_holidays); break;
            case "show_images": text = mContext.getString(R.string.step_images); break;
            case "show_info": text = mContext.getString(R.string.step_info); break;
            case "web_search": text = mContext.getString(R.string.step_search); break;
            case "youtube_search": text = mContext.getString(R.string.step_videos); break;
            case "recall": text = mContext.getString(R.string.step_recall); break;
            case "notifications": text = mContext.getString(R.string.step_notifications); break;
            case "add_to_list": text = mContext.getString(R.string.step_list_add); break;
            case "show_list": text = mContext.getString(R.string.step_list_show); break;
            case "check_off": text = mContext.getString(R.string.step_list_check); break;
            case "clear_list": text = mContext.getString(R.string.step_list_clear); break;
            case "set_reminder": text = mContext.getString(R.string.step_reminder); break;
            case "list_reminders":
            case "cancel_reminder": text = mContext.getString(R.string.step_reminders); break;
            case "calendar_events": text = mContext.getString(R.string.step_calendar); break;
            case "add_event": text = mContext.getString(R.string.step_event); break;
            case "set_timer":
            case "timers":
            case "timer_control": text = mContext.getString(R.string.step_timers); break;
            case "set_alarm":
            case "alarms":
            case "alarm_control": text = mContext.getString(R.string.step_alarms); break;
            case "remember": text = mContext.getString(R.string.step_remember); break;
            case "home_state": text = mContext.getString(R.string.step_home_state); break;
            case "play_radio": text = mContext.getString(R.string.step_radio); break;
            case "news": text = mContext.getString(R.string.step_news); break;
            case "home_control": text = mContext.getString(R.string.step_home_control); break;
            case "create_routine":
            case "list_routines":
            case "delete_routine": text = mContext.getString(R.string.step_routine); break;
            case "play_music":
            case "media":
            case "now_playing": text = mContext.getString(R.string.step_music); break;
            case "screen_read": text = mContext.getString(R.string.step_read); break;
            case "screen_tap": text = mContext.getString(R.string.step_tap, detail); break;
            case "screen_type": text = mContext.getString(R.string.step_type, detail); break;
            case "screen_scroll": text = mContext.getString(R.string.step_scroll); break;
            case "screen_key": text = mContext.getString(R.string.step_key, detail); break;
            case "open_app": text = mContext.getString(R.string.step_open, detail); break;
            case "browser_open": text = mContext.getString(R.string.step_open, detail); break;
            case "browser_read": text = mContext.getString(R.string.step_read_page); break;
            case "browser_tabs": text = mContext.getString(R.string.step_tabs); break;
            case "browser_media": text = mContext.getString(R.string.step_music); break;
            case "browser_act": text = detail.isEmpty()
                    ? mContext.getString(R.string.step_page)
                    : mContext.getString(R.string.step_tap, detail); break;
            default: text = Agent.readable(tool) + "…";
        }
        if (mVisible) {
            // In the sheet the line under the conversation says what goes on.
            if (state == State.THINKING) {
                status = text;
                changed(false);
            }
            return;
        }
        pill(text);
    }

    /** The voice was changed in the settings: the next sentence uses the new one. */
    void voiceChanged() {
        mSpeaker.shutdown();
        mSpeaker = new Speaker(mContext, this);
    }

    /** Said aloud without a question, after a soft chime (a reminder that is due). */
    void announce(String text) {
        Chime.play();
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> mSpeaker.say(text), 550);
    }

    /** The user closed the sheet: everything stops. */
    void close() {
        final ScreenAgent agent = ScreenAgent.get();
        if (agent != null) {
            agent.hidePill();
        }
        answerConfirm(false);
        mAgent.cancel();
        mListening.cancel();
        mSpeaker.stop();
        dropLive();
        setState(State.IDLE);
    }

    /** The cross on the pill: everything stops and the sheet behind the app is done. */
    void stopFromPill() {
        close();
        WakeWord.setPaused(false);
        if (mUi != null) {
            mUi.onSessionClosed();
        }
    }

    /** The way through a conversation, for adb logcat with log.tag.ONFireAI set to DEBUG. */
    private static void trace(String what) {
        if (Log.isLoggable("ONFireAI", Log.DEBUG)) {
            Log.d("ONFireAI", "session: " + what);
        }
    }

    private void changed(boolean whole) {
        mLastChange = System.currentTimeMillis();
        // Every change of state passes here: whatever else plays follows it.
        duck();
        if (mUi != null) {
            mUi.onSessionChanged(whole);
        }
    }

    private void setState(State s) {
        state = s;
        switch (s) {
            case LISTENING:
                status = mContext.getString(R.string.listening);
                break;
            case THINKING:
                status = mContext.getString(R.string.thinking);
                break;
            default:
                status = "";
                break;
        }
        changed(false);
    }

    private void setStatus(int text) {
        status = text == 0 ? "" : mContext.getString(text);
        changed(false);
    }

    // ---------------------------------------------------------------- actions

    void newConversation() {
        close();
        Agent.newConversation();
        items.clear();
        chips.clear();
        status = "";
        changed(true);
    }

    /**
     * The wake word while the sheet is up: whatever it says or thinks stops, and it listens -
     * for an answer to its question if one is open, else for something new.
     */
    void bargeIn() {
        mSpeaker.stop();
        if (mPendingConfirm == null) {
            mAgent.cancel();
            setState(State.IDLE);
        }
        startListening(mPendingConfirm != null);
    }

    void micPressed() {
        switch (state) {
            case LISTENING:
                mListening.stop();
                break;
            case THINKING:
            case ANSWERING:
                if (mPendingConfirm != null) {
                    // Waiting for a yes or no: the microphone is for the answer.
                    mSpeaker.stop();
                    startListening(true);
                    break;
                }
                mAgent.cancel();
                mSpeaker.stop();
                setState(State.IDLE);
                break;
            default:
                mSpeaker.stop();
                startListening(false);
        }
    }

    /** The user went to type: the microphone closes. */
    void typing() {
        Log.i("ONFireAI", "typing: listening " + (state == State.LISTENING ? "stopped" : "not on"));
        if (state == State.LISTENING) {
            mListening.cancel();
            dropLive();
            setState(State.IDLE);
        }
    }

    /**
     * Whether listening can work at all: a Whisper server, or Google's recognition with
     * Google's services there (without them it cannot connect, see docs). Without either the
     * microphone opens only when pressed, so the sheet does not keep saying so.
     */
    boolean canListen() {
        if (useWhisper()) {
            return true;
        }
        try {
            mContext.getPackageManager().getPackageInfo("com.google.android.gms", 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** The tablet's own recording (to a server, or read here), rather than Android's. */
    private boolean useWhisper() {
        final String mode = Prefs.get(mContext).getString(Prefs.STT_MODE, "auto");
        return "server".equals(mode) || WhisperInput.local(mContext)
                || ("auto".equals(mode) && WhisperInput.configured(mContext));
    }

    /** The caller has made sure of the microphone permission. */
    void startListening(boolean followUp) {
        trace("listen followUp=" + followUp + " visible=" + mVisible);
        // With an app in front, the conversation goes on in the pill: only to go on with
        // one, never to start one there.
        if (!mVisible && !(followUp && ScreenAgent.get() != null)) {
            return;
        }
        // Listening for the answer to a question of the agent must not end its work.
        if (mPendingConfirm == null) {
            mAgent.cancel();
        }
        // Begun into its own voice: the recording may hold some of it.
        mOverVoice = mSpeaker.speaking() || WakeWord.overVoice();
        if (mSpeaker.speaking() && state == State.IDLE) {
            Agent.noteInterrupted(mSpeaker.lastSaid());
        }
        mSpeaker.stop();
        mFollowUp = followUp;
        mListening = useWhisper() ? mWhisper : mGoogle;
        if (mListening == mGoogle) {
            WakeWord.dropHandoff();
        }
        if (!mListening.start(followUp)) {
            setup(R.string.recognizer_missing);
            setState(State.IDLE);
            return;
        }
        if (!followUp) {
            chips.clear();
        }
        setState(State.LISTENING);
        pill(mContext.getString(R.string.listening));
    }

    /** The conversation in the pill is over (nothing more was said): as with the sheet. */
    private void endInPill() {
        final ScreenAgent agent = ScreenAgent.get();
        if (agent != null) {
            agent.hidePillLater(1500);
        }
        WakeWord.setPaused(false);
        if (mUi != null) {
            mUi.onSessionClosed();
        }
    }

    /** Music, a video or the radio playing (ON-FireAI's own voice aside). */
    private boolean mediaPlaying() {
        final android.media.AudioManager audio =
                mContext.getSystemService(android.media.AudioManager.class);
        if (audio == null || !audio.isMusicActive()) {
            return false;
        }
        for (android.media.AudioPlaybackConfiguration c
                : audio.getActivePlaybackConfigurations()) {
            final int usage = c.getAudioAttributes().getUsage();
            if (c.getPlayerState() == android.media.AudioPlaybackConfiguration.PLAYER_STATE_STARTED
                    && (usage == android.media.AudioAttributes.USAGE_MEDIA
                    || usage == android.media.AudioAttributes.USAGE_GAME
                    || usage == android.media.AudioAttributes.USAGE_UNKNOWN)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a follow-up may be listened for now: asked by voice, or a question is open. */
    private boolean followUpNow() {
        return (mVoiceTurn || mPendingConfirm != null)
                && (state == State.IDLE || mPendingConfirm != null)
                // Over music a follow-up would hear the music: then only by the wake word.
                && (mPendingConfirm != null || !mediaPlaying())
                && Prefs.flag(mContext, Prefs.FOLLOW_UP) && canListen()
                && mContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    void submitTyped(String text) {
        mListening.cancel();
        dropLive();
        if (mPendingConfirm != null) {
            items.add(new Item(USER, text));
            answerConfirm(isYes(text));
            return;
        }
        items.add(new Item(USER, text));
        ask(text, false);
    }

    private void ask(String text, boolean voice) {
        mVoiceTurn = voice;
        chips.clear();
        mAnswerText.setLength(0);
        mAnswer = null;
        // A new question replaces one still being answered; one still being said was heard
        // only so far.
        if (mSpeaker.speaking() && state == State.IDLE) {
            Agent.noteInterrupted(mSpeaker.lastSaid());
        }
        mSpeaker.stop();
        mSpeaker.begin();
        status = mContext.getString(R.string.thinking);
        state = State.THINKING;
        changed(true);
        // Asked from the pill over an app: the screen tools are at hand ("scroll down").
        Router.sAppInFront = !mVisible && ScreenAgent.get() != null;
        mAgent.ask(text);
    }

    private void setup(int message) {
        // The same hint once in a conversation is enough.
        final String text = mContext.getString(message);
        for (Item i : items) {
            if (i.type == SETUP && i.text.equals(text)) {
                status = "";
                changed(false);
                return;
            }
        }
        items.add(new Item(SETUP, text));
        changed(true);
    }

    private void dropLive() {
        if (mLive != null) {
            items.remove(mLive);
            mLive = null;
            changed(true);
        }
    }

    // ---------------------------------------------------------------- listening

    @Override
    public void onReadyForSpeech() {
    }

    @Override
    public void onPartial(String text) {
        if (!mVisible && !"…".equals(text)) {
            // In the pill: the words as they come.
            pill(text);
        }
        if ("…".equals(text)) {
            // The recording is on its way to the Whisper server.
            status = mContext.getString(R.string.transcribing);
            if (mLive != null && !"…".equals(mLive.text)) {
                // The live words stay until the final ones replace them.
                changed(false);
                return;
            }
        }
        if (mLive == null) {
            mLive = new Item(USER, text);
            items.add(mLive);
            changed(true);
        } else {
            mLive.text = text;
            changed(false);
        }
    }

    @Override
    public void onFinal(String heard) {
        final Item live = mLive;
        mLive = null;
        // Its own words, still in the room or under the user's, are not the user's: after an
        // answer its last ones; begun while it spoke, any of them.
        final String answer = mAnswerText.toString();
        String text = mOverVoice ? withoutOwnWords(heard, answer, false)
                : mFollowUp ? withoutOwnWords(heard, answer, true) : heard;
        // A follow-up nobody may have meant: a few words that are no request, after an answer
        // that asked nothing. Left alone, as a word from the room, rather than asked about.
        if (mFollowUp && mPendingConfirm == null && !answer.trim().endsWith("?")
                && Router.fragment(text.toLowerCase(java.util.Locale.ROOT))) {
            Log.i("ONFireAI", "follow-up left alone: not meant, it seems");
            text = "";
        }
        if (Prefs.flag(mContext, Prefs.SOUNDS)) {
            Chime.close();
        }
        if (!text.equals(heard)) {
            trace("own words left out of what was heard");
            Log.i("ONFireAI", "own words left out: " + heard.length() + " characters heard, "
                    + text.length() + " left");
        }
        if (text.isEmpty()) {
            if (live != null) {
                items.remove(live);
            }
            status = mFollowUp || !heard.isEmpty() ? ""
                    : mContext.getString(R.string.not_understood);
            state = State.IDLE;
            changed(true);
            if (!mVisible) {
                endInPill();
            }
            return;
        }
        if (!mVisible) {
            pill(text);
        }
        if (live != null) {
            live.text = text;
        } else {
            items.add(new Item(USER, text));
        }
        if (mPendingConfirm != null) {
            answerConfirm(isYes(text));
            return;
        }
        ask(text, true);
    }

    @Override
    public void onError(int error) {
        trace("listening error " + error);
        if (Prefs.flag(mContext, Prefs.SOUNDS)) {
            Chime.close();
        }
        dropLive();
        state = State.IDLE;
        if (!mVisible) {
            // In the pill there is no place for a message: it simply ends.
            changed(false);
            endInPill();
            return;
        }
        int message = 0;
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                message = mFollowUp ? 0 : R.string.not_understood;
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                message = R.string.recognizer_no_mic;
                break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                message = R.string.recognizer_busy;
                break;
            case SpeechRecognizer.ERROR_AUDIO:
                message = R.string.mic_busy;
                break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
            case 13: // ERROR_LANGUAGE_UNAVAILABLE (Android 12): no offline pack
                if (mListening == mGoogle) {
                    // Google's recognition needs Google's services, or its offline pack,
                    // which cannot be downloaded without them.
                    status = "";
                    setup(R.string.stt_google_unavailable);
                    return;
                }
                message = WhisperInput.local(mContext) ? R.string.stt_local_error
                        : R.string.stt_server_error;
                break;
            default:
                break;
        }
        setStatus(message);
    }

    @Override
    public void onLevel(float rmsDb) {
        if (mUi instanceof AssistActivity) {
            ((AssistActivity) mUi).showLevel(rmsDb);
        }
    }

    // ---------------------------------------------------------------- answering

    @Override
    public void onText(String piece) {
        if (mAnswer == null) {
            mAnswer = new Item(ANSWER, "");
            items.add(mAnswer);
            mAnswerText.append(piece);
            mAnswer.text = Agent.displayable(mAnswerText.toString()).trim();
            state = State.ANSWERING;
            status = "";
            changed(true);
            return;
        }
        mAnswerText.append(piece);
        mAnswer.text = Agent.displayable(mAnswerText.toString()).trim();
        if (state == State.THINKING) {
            state = State.ANSWERING;
            status = "";
        }
        changed(false);
    }

    @Override
    public void onSentence(String sentence) {
        if (Prefs.flag(mContext, Prefs.SPEAK)) {
            mSpeaker.say(sentence);
        }
    }

    @Override
    public void onCard(String card) {
        // Before the words about it, which come after the tool round.
        items.add(new Item(CARD, card));
        changed(true);
    }

    @Override
    public void onChip(String chip) {
        chips.add(chip);
        changed(false);
    }

    @Override
    public void onToolRound() {
        if (mAnswerText.length() > 0 && !mAnswerText.toString().endsWith("\n")) {
            mAnswerText.append('\n');
        }
    }

    @Override
    public void onDone(String answer) {
        setState(State.IDLE);
        mSpeaker.end();
        // Nothing to be said aloud: it starts at once.
        if (!Prefs.flag(mContext, Prefs.SPEAK)) {
            runAfterAnswer();
        }
        if (!mVisible && !answer.isEmpty()) {
            pill(answer);
            final ScreenAgent agent = ScreenAgent.get();
            if (agent != null) {
                // Long enough to read; longer answers stay longer.
                agent.hidePillLater(Math.min(20000, 5000 + answer.length() * 60L));
            }
        }
    }

    @Override
    public void onError(String message, boolean needsSetup) {
        state = State.IDLE;
        status = "";
        items.add(new Item(needsSetup ? SETUP : NOTE, message));
        changed(true);
        if (mVoiceTurn && Prefs.flag(mContext, Prefs.SPEAK)) {
            mSpeaker.say(message);
        }
        mVoiceTurn = false;
        mSpeaker.end();
    }

    // ---------------------------------------------------------------- asking back

    @Override
    public void onConfirm(String question, java.util.function.Consumer<Boolean> answer) {
        mPendingConfirm = answer;
        mConfirmItem = new Item(CONFIRM, question);
        items.add(mConfirmItem);
        status = "";
        changed(true);
        // The sheet is away while the work goes on in an app: the pill asks.
        final ScreenAgent agent = ScreenAgent.get();
        if (!mVisible && agent != null) {
            agent.showConfirm(question, this::answerConfirm);
        }
        if (Prefs.flag(mContext, Prefs.SPEAK)) {
            mSpeaker.say(question);
            // Reported as spoken when done, so the microphone opens for the answer.
            mSpeaker.end();
        }
    }

    /** From the pills, or from what was said or typed. */
    void answerConfirm(boolean yes) {
        final java.util.function.Consumer<Boolean> pending = mPendingConfirm;
        mPendingConfirm = null;
        if (mConfirmItem != null) {
            settleConfirm(mContext.getString(yes ? R.string.yes : R.string.no));
            state = State.THINKING;
            status = mContext.getString(R.string.thinking);
            changed(true);
        }
        if (pending != null) {
            pending.accept(yes);
        }
    }

    /** Answered or gone: the question is shown as a plain line from now on. */
    private void settleConfirm(String suffix) {
        final String text = mConfirmItem.text + (suffix.isEmpty() ? "" : "  " + suffix);
        final int at = items.indexOf(mConfirmItem);
        if (at >= 0) {
            items.set(at, new Item(NOTE, text));
        }
        mConfirmItem = null;
    }

    /** The agent stopped waiting (no answer within a minute, or it was cancelled). */
    @Override
    public void onConfirmEnded(java.util.function.Consumer<Boolean> answer) {
        if (mPendingConfirm == null || mPendingConfirm != answer) {
            return;
        }
        mPendingConfirm = null;
        final ScreenAgent agent = ScreenAgent.get();
        if (agent != null) {
            agent.clearConfirm();
        }
        if (mConfirmItem != null) {
            settleConfirm("");
            changed(true);
        }
    }

    boolean confirming() {
        return mPendingConfirm != null;
    }

    /**
     * A yes, said or typed: a short answer that starts with one. Anything with a no in it is
     * not one ("bitte nicht", "ja, kein Problem" is too unclear for a risky step).
     */
    static boolean isYes(String text) {
        final String t = text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L} ]", " ")
                .replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || t.split(" ").length > 4) {
            return false;
        }
        // Only a yes, maybe with "bitte" or "mach das": "bitte lösch alles" is no answer.
        if (t.matches(".*\\b(nicht|nein|nee|nö|kein\\w*|niemals|nie|ohne|später|warte|halt"
                + "|abbrechen|stop|stopp|no|not|nope|never|don t|dont|cancel|wait)\\b.*")) {
            return false;
        }
        return t.matches("((ja|jo|jep|jawohl|klar|ok|okay|gerne|gern|passt|genau|yes|yeah"
                + "|yep|sure)( (ja|bitte|gerne|gern|klar|genau|passt|ok|okay|mach (das|es|ruhig)|mach|los"
                + "|please|do it|go ahead))*|bitte|mach (das|es|ruhig)|mach|los|leg los"
                + "|do it|go ahead)");
    }

    /** The answer has been said: the microphone opens for a follow-up, like a conversation. */
    @Override
    public void onSpoken() {
        trace("spoken visible=" + mVisible + " state=" + state + " confirm="
                + (mPendingConfirm != null) + " voice=" + mVoiceTurn);
        duck();
        // Said: now what was waiting for it starts (the video, the station); no follow-up
        // listening over it.
        final boolean started = sAfterAnswer != null && state == State.IDLE;
        if (started) {
            runAfterAnswer();
        }
        if (!mVisible) {
            // Said while another app is in front: the conversation goes on in the pill, so
            // one can keep going by voice in the app ("scroll down", "the second one").
            if (!started && followUpNow() && ScreenAgent.get() != null) {
                listenAfterVoice();
                return;
            }
            if (state == State.IDLE && mPendingConfirm == null) {
                WakeWord.setPaused(false);
                if (mUi != null) {
                    mUi.onSessionClosed();
                }
            }
            return;
        }
        if (started) {
            return;
        }
        // The same rule as in the pill: no follow-up over music, only with the microphone.
        if (followUpNow()) {
            if (mUi instanceof AssistActivity && ((AssistActivity) mUi).haveMic()) {
                listenAfterVoice();
            }
        }
    }

    /**
     * The follow-up once the voice is out of the speaker too: "spoken" comes as the last
     * sound is handed over, and its last syllables would be heard as the user's.
     */
    private void listenAfterVoice() {
        MAIN.postDelayed(() -> {
            if (state == State.IDLE || mPendingConfirm != null) {
                startListening(true);
            }
        }, 350);
    }

    /**
     * What was heard, without ON-FireAI's own words it starts with. atEnd: only the answer's
     * last words (still in the room as the microphone opened after it); otherwise any stretch
     * of it, again and again (the microphone was open while it spoke). At least 2 words in a
     * row, allowing for mishearing; "" when nothing else was said.
     */
    static String withoutOwnWords(String heard, String answer, boolean atEnd) {
        final String[] a = words(answer);
        final String[] tokens = heard.trim().split("\\s+");
        // The heard words to compare, and which token each one is.
        final java.util.List<String> h = new java.util.ArrayList<>();
        final java.util.List<Integer> at = new java.util.ArrayList<>();
        for (int i = 0; i < tokens.length; i++) {
            final String[] w = words(tokens[i]);
            if (w.length > 0) {
                h.add(String.join("", w));
                at.add(i);
            }
        }
        int from = 0;
        while (from < h.size()) {
            final int k = ownRun(h, from, a, atEnd);
            if (k == 0) {
                break;
            }
            from += k;
            if (atEnd) {
                break;
            }
        }
        if (from == 0) {
            return heard;
        }
        final StringBuilder rest = new StringBuilder();
        for (int i = from < h.size() ? at.get(from) : tokens.length; i < tokens.length; i++) {
            rest.append(rest.length() == 0 ? "" : " ").append(tokens[i]);
        }
        return rest.toString().trim();
    }

    /** How many heard words from "from" on the answer says too, in a row (2 at least). */
    private static int ownRun(java.util.List<String> h, int from, String[] a, boolean atEnd) {
        int best = 0;
        for (int s = 0; s < a.length; s++) {
            int k = 0;
            while (from + k < h.size() && s + k < a.length
                    && similar(h.get(from + k), a[s + k])) {
                k++;
            }
            // After the answer: only a stretch that ends it.
            if (k >= 2 && (!atEnd || s + k == a.length) && k > best) {
                best = k;
            }
        }
        return best;
    }

    private static String[] words(String text) {
        final String t = text.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim();
        return t.isEmpty() ? new String[0] : t.split("\\s+");
    }

    /** The same word, or misheard into nearly the same (one letter in four may differ). */
    private static boolean similar(String x, String y) {
        if (x.equals(y)) {
            return true;
        }
        final int[] row = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j++) {
            row[j] = j;
        }
        for (int i = 1; i <= x.length(); i++) {
            int prev = row[0];
            row[0] = i;
            for (int j = 1; j <= y.length(); j++) {
                final int keep = row[j];
                row[j] = Math.min(Math.min(row[j] + 1, row[j - 1] + 1),
                        prev + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1));
                prev = keep;
            }
        }
        return row[y.length()] * 4 <= Math.max(x.length(), y.length());
    }
}
