package org.lineageos.jelly.passkeys;

/**
 * Protection against a page that reopens the passkey dialog immediately
 * after every cancel (dialog trap). Per tab; plain Java, times from the monotonic clock.
 *
 * <ul>
 *   <li>After every close by the user (cancel, back, close)
 *       the tab opens no dialog for {@link #PAUSE_MILLIS}: toolbar
 *       and tabs stay reachable.</li>
 *   <li>After {@link #MAX_REFUSALS} refusals in the same document, none at all anymore,
 *       until the tab loads a new page ({@link #newDocument}).</li>
 * </ul>
 * Refused requests get NotAllowedError, as after a cancel: the
 * page learns nothing new. The pause also applies across a reload,
 * so that a page that reloads itself does not immediately bypass the counter.
 */
public final class RefusalGate {
    static final long PAUSE_MILLIS = 3_000L;
    static final int MAX_REFUSALS = 3;

    private int mRefusals;
    private boolean mEver;
    private long mLastAt;

    /** The user closed a dialog of this tab. */
    public void refused(long now) {
        if (mRefusals < Integer.MAX_VALUE) {
            mRefusals++;
        }
        mEver = true;
        mLastAt = now;
    }

    /**
     * A dialog of this tab is closed. Only a close by the user counts
     * as a refusal; if the system closes it (window gone, activity finished),
     * everything stays as it was.
     */
    public void closed(long now, boolean byUser) {
        if (byUser) {
            refused(now);
        }
    }

    /** Must no dialog appear right now? */
    public boolean blocked(long now) {
        if (mRefusals >= MAX_REFUSALS) {
            return true;
        }
        // Monotonic clock: now < mLastAt does not occur; if it does, the pause applies.
        return mEver && (now < mLastAt || now - mLastAt < PAUSE_MILLIS);
    }

    /** A new document in the tab: the counter starts over, the pause keeps running. */
    public void newDocument() {
        mRefusals = 0;
    }
}
