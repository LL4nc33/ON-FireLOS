package org.lineageos.jelly.passkeys;

/**
 * Lockout after failed attempts: from 5 consecutive failures on,
 * 30 s * 2^(failures - 5), at most 1 h, measured from the last failure.
 * A success resets the counter (the caller's job).
 *
 * <p>Time is measured with the monotonic clock since boot ({@code elapsedRealtime})
 * together with a boot ID ({@code Settings.Global.BOOT_COUNT}), never with
 * the wall clock: without a screen lock anyone can change that in the settings.
 * After a reboot (different ID) or if the monotonic clock is
 * lower than at the failure, the full wait time applies from now; the caller
 * then sets the anchor again ({@link #needsAnchor}) so that it runs down from there.
 *
 * <p>If the boot ID is missing ({@link #UNKNOWN_BOOT}), a reboot cannot
 * be detected: a failure with an unknown ID therefore always counts as from
 * a different boot. The anchor set then carries the marker
 * {@link #anchorBoot}, so that the wait time runs down from it (by the
 * monotonic clock only) instead of starting over on every query.
 */
public final class Lockout {
    /** Boot ID when {@code BOOT_COUNT} is missing. */
    public static final int UNKNOWN_BOOT = -1;
    /** Anchor, set when the boot ID is unknown (not a real value of BOOT_COUNT). */
    static final int ANCHORED_UNKNOWN = Integer.MIN_VALUE;

    static final int FREE_FAILURES = 5;
    static final long BASE_MILLIS = 30_000L;
    static final long MAX_MILLIS = 3_600_000L;

    private Lockout() {
    }

    /** A point in time: boot ID and monotonic time since boot (ms). */
    public static final class Clock {
        public final int boot;
        public final long elapsed;

        public Clock(int boot, long elapsed) {
            this.boot = boot;
            this.elapsed = elapsed;
        }
    }

    /** Full wait time for this number of failures, without overflow. */
    static long fullWait(int failures) {
        if (failures < FREE_FAILURES) {
            return 0L;
        }
        int shift = failures - FREE_FAILURES;
        // 30 000 << 7 is already above the upper limit; never compute larger shifts.
        if (shift >= 7) {
            return MAX_MILLIS;
        }
        return Math.min(BASE_MILLIS << shift, MAX_MILLIS);
    }

    /** Does the stored anchor not count in this boot (reboot, clock went backwards)? */
    static boolean foreign(int failBoot, long failElapsed, Clock now) {
        if (now.elapsed < failElapsed) {
            return true;
        }
        if (now.boot < 0) {
            // ID unknown: only an anchor set by ourselves counts.
            return failBoot != ANCHORED_UNKNOWN;
        }
        return now.boot != failBoot;
    }

    /** The boot ID under which a new anchor for {@code now} is stored. */
    public static int anchorBoot(Clock now) {
        return now.boot < 0 ? ANCHORED_UNKNOWN : now.boot;
    }

    /**
     * Remaining wait time in ms, 0 if an attempt is allowed.
     * {@code failBoot}/{@code failElapsed}: anchor of the last failure.
     */
    public static long waitMillis(int failures, int failBoot, long failElapsed, Clock now) {
        long wait = fullWait(failures);
        if (wait == 0L) {
            return 0L;
        }
        if (foreign(failBoot, failElapsed, now)) {
            return wait;
        }
        long since = now.elapsed - failElapsed;
        if (since < 0L) {
            // Overflow: actual distance > Long.MAX_VALUE.
            return 0L;
        }
        return since >= wait ? 0L : wait - since;
    }

    /**
     * Must the anchor be set to {@code now}? Yes, if a lockout
     * applies and the stored point comes from a different boot: otherwise
     * the full wait time would never run out.
     */
    public static boolean needsAnchor(int failures, int failBoot, long failElapsed, Clock now) {
        return fullWait(failures) > 0L && foreign(failBoot, failElapsed, now);
    }
}
