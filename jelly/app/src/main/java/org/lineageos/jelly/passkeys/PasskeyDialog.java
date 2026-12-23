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

package org.lineageos.jelly.passkeys;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ActionMode;
import android.view.InputDevice;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import org.lineageos.jelly.R;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The passkey dialog: native Android UI outside the page, the only place a
 * passkey passphrase is typed and a passkey use is confirmed.
 *
 * What makes it hard to confirm by anything but the person holding the tablet:
 * - FLAG_SECURE: no screenshots or recordings of it.
 * - Confirm (and an account in the list) acts only on a real touch: ACTION_UP
 *   from a touchscreen input device that exists and is not virtual, with
 *   FLAG_WINDOW_IS_OBSCURED unset, begun inside the button after the dialog
 *   (or its current step) has been visible for a moment. Clicks of any other
 *   kind do nothing: accessibility ACTION_CLICK, keyboard, and events injected
 *   with device id 0 (AccessibilityService.dispatchGesture, UiAutomation).
 *   The shell's `input tap` borrows the touchscreen's device id and cannot be
 *   told apart; it needs adb, which on this userdebug ROM is root anyway.
 * - Overlays: filterTouchesWhenObscured on the confirming buttons and the account rows
 *   (and on the reset field in PasskeysActivity).
 * - The passphrase fields refuse accessibility ACTION_SET_TEXT and
 *   ACTION_PASTE, have no copy/paste menu and are hidden from autofill; text
 *   comes from the keyboard only.
 * The dialog stays readable for screen readers; only those actions are refused.
 *
 * The passphrase is handed on as a char[] that the receiver owns and must zero;
 * the fields are overwritten as it is taken. Main thread only.
 */
public final class PasskeyDialog {

    /** The passphrase step's answer. */
    public interface PassphraseCallback {
        /**
         * The user confirmed with a real touch. The dialog stays open and shows
         * that it is busy; answer with {@link #showError}, {@link #showLocked},
         * {@link #showAccounts}, {@link #showInfo} or {@link #dismiss}.
         * {@code passphrase} belongs to the callee, which must zero it.
         */
        void onPassphrase(PasskeyDialog dialog, char[] passphrase);

        /**
         * Cancel, Back, or Close - or the system took the window away
         * ({@link PasskeyDialog#closedByUser} tells which): the dialog is gone.
         */
        void onCancel();
    }

    public interface AccountCallback {
        void onAccount(int index);
    }

    /** A touch must begin this long after a step appeared (tapjacking, stray taps). */
    private static final long ARM_DELAY_MS = 500;

    private static final AtomicInteger sOpen = new AtomicInteger();

    private final Activity mActivity;
    private final AlertDialog mDialog;
    private final View mRoot;
    private final TextView mAction;
    private final TextView mInfo;
    private final EditText mPass1;
    private final EditText mPass2;
    private final TextView mMessage;
    private final View mProgress;
    private final LinearLayout mAccounts;
    private final Button mCancel;
    private final Button mConfirm;
    private final Handler mMain = new Handler(Looper.getMainLooper());

    private PassphraseCallback mCallback;
    private Runnable mOnClose;
    private boolean mSetNew;
    private boolean mShowing;
    private boolean mGone;
    private boolean mClosedByUser;
    private long mArmedAt;
    private long mLockedUntil;
    private final Runnable mTick = this::tick;

    /**
     * @param domain shown first and large: the site the passkey belongs to
     * @param action what happens, e.g. "Sign in with a passkey"; may be null
     */
    public PasskeyDialog(Activity activity, CharSequence domain, CharSequence action) {
        mActivity = activity;
        mRoot = LayoutInflater.from(activity).inflate(R.layout.passkey_dialog, null);
        ((TextView) mRoot.findViewById(R.id.passkey_domain)).setText(domain);
        mAction = mRoot.findViewById(R.id.passkey_action);
        mInfo = mRoot.findViewById(R.id.passkey_info);
        mPass1 = mRoot.findViewById(R.id.passkey_pass1);
        mPass2 = mRoot.findViewById(R.id.passkey_pass2);
        mMessage = mRoot.findViewById(R.id.passkey_message);
        mProgress = mRoot.findViewById(R.id.passkey_progress);
        mAccounts = mRoot.findViewById(R.id.passkey_accounts);
        mCancel = mRoot.findViewById(R.id.passkey_cancel);
        mConfirm = mRoot.findViewById(R.id.passkey_confirm);
        setText(mAction, action);

        guardField(mPass1);
        guardField(mPass2);
        // No OnClickListener on purpose: only RealTouch can confirm.
        guardButton(mConfirm, this::confirm);
        mCancel.setOnClickListener(v -> cancel());

        mDialog = new AlertDialog.Builder(activity)
                .setView(mRoot)
                .setCancelable(true)
                .create();
        mDialog.setCanceledOnTouchOutside(false);
        mDialog.setOnCancelListener(d -> cancel());
        mDialog.setOnDismissListener(d -> gone());
        if (mDialog.getWindow() != null) {
            mDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            // At the top: in landscape the keyboard takes the lower half, and
            // Confirm must never end up underneath it.
            WindowManager.LayoutParams lp = mDialog.getWindow().getAttributes();
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = Math.round(16 * activity.getResources().getDisplayMetrics().density);
            mDialog.getWindow().setAttributes(lp);
            mDialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    /**
     * Entry from the settings page: a dialog that asks for the passphrase - twice and
     * checked against {@link PassphraseRules} if {@code setNew} - and is shown at once.
     */
    public static PasskeyDialog askPassphrase(Activity a, CharSequence title, boolean setNew,
                                              PassphraseCallback cb) {
        PasskeyDialog d = new PasskeyDialog(a, title, null);
        d.askPassphrase(setNew, cb);
        d.show();
        return d;
    }

    /** True while any passkey dialog of this process is on screen. */
    public static boolean isAnyOpen() {
        return sOpen.get() > 0;
    }

    /** Switches to the passphrase step (before or after show()). */
    public void askPassphrase(boolean setNew, PassphraseCallback cb) {
        mCallback = cb;
        mOnClose = null;
        mSetNew = setNew;
        mInfo.setVisibility(setNew ? View.VISIBLE : View.GONE);
        if (setNew) {
            mInfo.setText(R.string.passkey_passphrase_new_info);
        }
        mPass1.setVisibility(View.VISIBLE);
        mPass2.setVisibility(setNew ? View.VISIBLE : View.GONE);
        mAccounts.setVisibility(View.GONE);
        mConfirm.setVisibility(View.VISIBLE);
        mCancel.setText(R.string.passkey_cancel);
        setBusy(false);
        arm();
    }

    public void show() {
        if (mGone || mShowing) {
            return;
        }
        mShowing = true;
        sOpen.incrementAndGet();
        mDialog.show();
        arm();
        if (mPass1.getVisibility() == View.VISIBLE) {
            mPass1.requestFocus();
        }
    }

    /** Closes the dialog without calling anybody back. */
    public void dismiss() {
        if (mGone) {
            return;
        }
        mCallback = null;
        mOnClose = null;
        wipeFields();
        if (mShowing) {
            hideKeyboard(mRoot);
            mDialog.dismiss();
        } else {
            gone();
        }
    }

    /**
     * Whether the user closed the dialog (Cancel, Back, Close) - false when the
     * system did (window gone, activity destroyed). Valid in the close callbacks.
     */
    public boolean closedByUser() {
        return mClosedByUser;
    }

    public boolean isShowing() {
        return mShowing && !mGone;
    }

    /** Working: fields and Confirm off, a spinner and "Checking…". */
    public void setBusy(boolean busy) {
        mProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            showMessage(mActivity.getText(R.string.passkey_checking), false);
        } else if (mLockedUntil == 0) {
            mMessage.setVisibility(View.GONE);
        }
        updateEnabled(busy);
    }

    /** An error in the passphrase step; the fields are emptied for a new try. */
    public void showError(CharSequence message) {
        mProgress.setVisibility(View.GONE);
        wipeFields();
        showMessage(message, true);
        updateEnabled(false);
        if (mPass1.isEnabled()) {
            mPass1.requestFocus();
        }
    }

    /** Too many wrong passphrases: shows the remaining wait and counts it down. */
    public void showLocked(long waitMillis) {
        mProgress.setVisibility(View.GONE);
        wipeFields();
        mLockedUntil = SystemClock.elapsedRealtime() + Math.max(0L, waitMillis);
        mMain.removeCallbacks(mTick);
        tick();
    }

    /** Only a message and Close; onClose runs when it is closed in any way. */
    public void showInfo(CharSequence message, Runnable onClose) {
        mCallback = null;
        mOnClose = onClose;
        mLockedUntil = 0;
        mMain.removeCallbacks(mTick);
        wipeFields();
        mInfo.setText(message);
        mInfo.setVisibility(View.VISIBLE);
        mPass1.setVisibility(View.GONE);
        mPass2.setVisibility(View.GONE);
        mMessage.setVisibility(View.GONE);
        mProgress.setVisibility(View.GONE);
        mAccounts.setVisibility(View.GONE);
        mConfirm.setVisibility(View.GONE);
        mCancel.setText(R.string.passkey_close);
        mCancel.setEnabled(true);
    }

    /**
     * After the passphrase: the accounts to choose from. A row acts on a real
     * touch only, like Confirm. Cancel still calls the passphrase callback's onCancel.
     */
    public void showAccounts(List<CharSequence> labels, AccountCallback cb) {
        mLockedUntil = 0;
        mMain.removeCallbacks(mTick);
        wipeFields();
        mInfo.setText(R.string.passkey_choose_account);
        mInfo.setVisibility(View.VISIBLE);
        mPass1.setVisibility(View.GONE);
        mPass2.setVisibility(View.GONE);
        mMessage.setVisibility(View.GONE);
        mProgress.setVisibility(View.GONE);
        mConfirm.setVisibility(View.GONE);
        mAccounts.removeAllViews();
        TypedValue bg = new TypedValue();
        mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, bg, true);
        int pad = Math.round(12 * mActivity.getResources().getDisplayMetrics().density);
        for (int i = 0; i < labels.size(); i++) {
            final int index = i;
            TextView row = new TextView(mActivity);
            row.setText(labels.get(i));
            row.setTextAppearance(android.R.style.TextAppearance_Medium);
            row.setPadding(pad, pad, pad, pad);
            row.setBackgroundResource(bg.resourceId);
            row.setFilterTouchesWhenObscured(true);
            row.setClickable(true);
            guardButton(row, () -> {
                if (cb != null && !mGone) {
                    setBusy(true);
                    mAccounts.setVisibility(View.GONE);
                    mInfo.setVisibility(View.GONE);
                    cb.onAccount(index);
                }
            });
            mAccounts.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        mAccounts.setVisibility(View.VISIBLE);
        mCancel.setEnabled(true);
        arm();
    }

    // Steps

    private void confirm() {
        if (mGone || mCallback == null || mLockedUntil != 0
                || mProgress.getVisibility() == View.VISIBLE) {
            return;
        }
        Editable e1 = mPass1.getText();
        if (mSetNew) {
            Editable e2 = mPass2.getText();
            int rule = PassphraseRules.check(e1);
            if (rule != PassphraseRules.OK) {
                showError(mActivity.getText(rule == PassphraseRules.DIGITS_TOO_SHORT
                        ? R.string.passkey_passphrase_digits
                        : R.string.passkey_passphrase_too_short));
                return;
            }
            if (!sameText(e1, e2)) {
                showError(mActivity.getText(R.string.passkey_passphrase_mismatch));
                return;
            }
        } else if (e1.length() == 0) {
            return;
        }
        char[] pass = new char[e1.length()];
        e1.getChars(0, pass.length, pass, 0);
        wipeFields();
        setBusy(true);
        mCallback.onPassphrase(this, pass);
    }

    private void cancel() {
        if (mGone) {
            return;
        }
        mClosedByUser = true;
        PassphraseCallback cb = mCallback;
        Runnable onClose = mOnClose;
        mCallback = null;
        mOnClose = null;
        wipeFields();
        if (mShowing) {
            hideKeyboard(mRoot);
            mDialog.dismiss();
        } else {
            gone();
        }
        if (cb != null) {
            cb.onCancel();
        } else if (onClose != null) {
            onClose.run();
        }
    }

    private void gone() {
        if (mGone) {
            return;
        }
        mGone = true;
        mMain.removeCallbacks(mTick);
        if (mShowing) {
            sOpen.decrementAndGet();
            // The dialog asked for the keyboard (STATE_ALWAYS_VISIBLE); it would
            // stay up over the page. Once focus is back in the activity, close it there too.
            mMain.post(() -> hideKeyboard(mActivity.getWindow().getDecorView()));
        }
        // Dismissed by the system (window gone): ends the request like a cancel,
        // but closedByUser() stays false, so it is no refusal for the loop guard.
        PassphraseCallback cb = mCallback;
        Runnable onClose = mOnClose;
        mCallback = null;
        mOnClose = null;
        if (cb != null) {
            cb.onCancel();
        } else if (onClose != null) {
            onClose.run();
        }
    }

    private void tick() {
        if (mGone || mLockedUntil == 0) {
            return;
        }
        long left = mLockedUntil - SystemClock.elapsedRealtime();
        if (left <= 0) {
            mLockedUntil = 0;
            mMessage.setVisibility(View.GONE);
            updateEnabled(false);
            mPass1.requestFocus();
            arm();
            return;
        }
        long seconds = (left + 999) / 1000;
        showMessage(mActivity.getString(R.string.passkey_locked,
                DateUtils.formatElapsedTime(seconds)), true);
        updateEnabled(false);
        mMain.postDelayed(mTick, Math.min(1000L, left));
    }

    private void updateEnabled(boolean busy) {
        boolean fields = !busy && mLockedUntil == 0;
        mPass1.setEnabled(fields);
        mPass2.setEnabled(fields);
        mConfirm.setEnabled(fields);
        mCancel.setEnabled(true);
    }

    private void showMessage(CharSequence text, boolean error) {
        mMessage.setText(text);
        mMessage.setVisibility(View.VISIBLE);
        if (!error) {
            mMessage.setTextColor(mAction.getCurrentTextColor());
        } else {
            TypedValue v = new TypedValue();
            if (mActivity.getTheme().resolveAttribute(R.attr.colorError, v, true)) {
                mMessage.setTextColor(v.data);
            }
        }
    }

    private void hideKeyboard(View inWindow) {
        if (inWindow == null || inWindow.getWindowToken() == null) {
            return;
        }
        InputMethodManager imm = mActivity.getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(inWindow.getWindowToken(), 0);
        }
    }

    private void arm() {
        mArmedAt = SystemClock.uptimeMillis();
    }

    /** Overwrites what was typed before emptying the fields (best effort). */
    private void wipeFields() {
        wipe(mPass1.getText());
        wipe(mPass2.getText());
    }

    private static void wipe(Editable e) {
        if (e == null || e.length() == 0) {
            return;
        }
        e.replace(0, e.length(), new String(new char[e.length()]));
        e.clear();
    }

    private static boolean sameText(CharSequence a, CharSequence b) {
        if (a.length() != b.length()) {
            return false;
        }
        boolean same = true;
        for (int i = 0; i < a.length(); i++) {
            same &= a.charAt(i) == b.charAt(i);
        }
        return same;
    }

    private static void setText(TextView v, CharSequence text) {
        v.setText(text);
        v.setVisibility(text == null || text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    // Guards

    private static final ActionMode.Callback NO_MENU = new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            return false;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            return false;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
        }
    };

    /**
     * Keyboard only: no accessibility set-text/paste, no paste menu, no learning IME.
     * Also used for the confirmation word of "Delete all passkeys" (PasskeysActivity).
     */
    static void guardField(EditText field) {
        field.setLongClickable(false);
        field.setTextIsSelectable(false);
        field.setCustomSelectionActionModeCallback(NO_MENU);
        field.setCustomInsertionActionModeCallback(NO_MENU);
        field.setImeOptions(field.getImeOptions() | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setAccessibilityDelegate(new Refuse(AccessibilityAction.ACTION_SET_TEXT,
                AccessibilityAction.ACTION_PASTE, AccessibilityAction.ACTION_CUT,
                AccessibilityAction.ACTION_COPY));
    }

    /** When a guarded control may act: the arm time of its step, and whether it is gone. */
    private interface Gate {
        long armedAt();

        boolean closed();
    }

    /** Acts on a real touch only; every other way to click it does nothing. */
    private void guardButton(View button, Runnable action) {
        guard(button, new RealTouch(new Gate() {
            @Override
            public long armedAt() {
                return mArmedAt;
            }

            @Override
            public boolean closed() {
                return mGone;
            }
        }, action));
    }

    /**
     * The same guard for a button outside this dialog (the settings page's
     * Delete buttons): a real touch only, beginning at least {@link #ARM_DELAY_MS}
     * after this call; its click listener is removed, so accessibility clicks,
     * keys and injected gestures do nothing. Call once the button is shown.
     */
    static void guardRealTouch(View button, Runnable action) {
        final long armedAt = SystemClock.uptimeMillis();
        button.setOnClickListener(null);
        guard(button, new RealTouch(new Gate() {
            @Override
            public long armedAt() {
                return armedAt;
            }

            @Override
            public boolean closed() {
                return !button.isAttachedToWindow();
            }
        }, action));
    }

    private static void guard(View button, RealTouch touch) {
        button.setFilterTouchesWhenObscured(true);
        button.setOnTouchListener(touch);
        button.setLongClickable(false);
        button.setAccessibilityDelegate(new Refuse(AccessibilityAction.ACTION_CLICK,
                AccessibilityAction.ACTION_LONG_CLICK));
    }

    /** A touch from the physical touchscreen, not through an overlay. */
    static boolean isRealTouch(MotionEvent e) {
        if ((e.getFlags() & MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0) {
            return false;
        }
        if ((e.getSource() & InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) {
            return false;
        }
        // Accessibility gestures and UiAutomation inject with device id 0, which
        // is no input device here; real touches come from an existing one.
        InputDevice device = InputDevice.getDevice(e.getDeviceId());
        return device != null && !device.isVirtual()
                && device.supportsSource(InputDevice.SOURCE_TOUCHSCREEN);
    }

    private static final class RealTouch implements View.OnTouchListener {
        private final Gate mGate;
        private final Runnable mAction;
        private boolean mDown;

        RealTouch(Gate gate, Runnable action) {
            mGate = gate;
            mAction = action;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDown = v.isEnabled() && isRealTouch(e)
                            && e.getDownTime() >= mGate.armedAt() + ARM_DELAY_MS;
                    v.setPressed(mDown);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (mDown && !inside(v, e)) {
                        mDown = false;
                        v.setPressed(false);
                    }
                    break;
                case MotionEvent.ACTION_UP: {
                    boolean ok = mDown && v.isEnabled() && isRealTouch(e) && inside(v, e)
                            && e.getPointerCount() == 1 && !mGate.closed();
                    mDown = false;
                    v.setPressed(false);
                    if (ok) {
                        mAction.run();
                    }
                    break;
                }
                default:
                    // Cancel, a second finger: no confirmation from this gesture.
                    mDown = false;
                    v.setPressed(false);
            }
            // Consumed in every case: the view's own click handling never runs.
            return true;
        }

        private boolean inside(View v, MotionEvent e) {
            return e.getX() >= 0 && e.getY() >= 0 && e.getX() < v.getWidth()
                    && e.getY() < v.getHeight();
        }
    }

    /** Refuses the given accessibility actions and does not offer them. */
    private static final class Refuse extends View.AccessibilityDelegate {
        private final int[] mIds;

        Refuse(AccessibilityAction... actions) {
            mIds = new int[actions.length];
            for (int i = 0; i < actions.length; i++) {
                mIds[i] = actions[i].getId();
            }
        }

        private boolean refused(int id) {
            for (int r : mIds) {
                if (r == id) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean performAccessibilityAction(View host, int action, Bundle args) {
            if (refused(action)) {
                return false;
            }
            return super.performAccessibilityAction(host, action, args);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            for (AccessibilityAction a : info.getActionList().toArray(new AccessibilityAction[0])) {
                if (refused(a.getId())) {
                    info.removeAction(a);
                }
            }
            if (refused(AccessibilityNodeInfo.ACTION_CLICK)) {
                info.setClickable(false);
                info.setLongClickable(false);
            }
        }
    }
}
