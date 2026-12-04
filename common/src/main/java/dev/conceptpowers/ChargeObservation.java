package dev.conceptpowers;

import java.util.function.IntUnaryOperator;

/**
 * One natural-use observation. Adjacent samples work without interpolation. A separately
 * verified elapsed-state rule may fill a bounded skipped interval, but elapsed holding time
 * or release time by themselves never establish the full-charge threshold.
 */
final class ChargeObservation {
    private static final int MAX_DURATION = 72_000;
    private static final int MAX_VERIFIED_GAP = 256;
    private int fullTicks = -1;
    private int previousElapsed = -1;
    private int previousState = -1;
    private boolean invalid;

    int fullTicks() { return fullTicks; }

    /** States: -1 unknown, 0 not full, 1 full. True only when this call learns a threshold. */
    boolean observe(int elapsed, int state) {
        if (fullTicks > 0 || invalid) return false;
        if (elapsed < 0 || (state != 0 && state != 1)) {
            invalid = true;
            return false;
        }
        if (previousElapsed < 0) {
            // Already full gives no evidence of when preparation first completed.
            if (state == 1) invalid = true;
            else {
                previousElapsed = elapsed;
                previousState = state;
            }
            return false;
        }
        if (elapsed == previousElapsed && state == previousState) return false;
        if ((long) elapsed - previousElapsed != 1) {
            invalid = true;
            return false;
        }
        if (previousState == 0 && state == 1) {
            fullTicks = elapsed;
            return true;
        }
        previousElapsed = elapsed;
        previousState = state;
        return false;
    }

    /**
     * Observe an actual native sample when the caller already trusts a pure elapsed-state rule.
     * Accelerated counters may skip ticks; inspect every integer in that bounded interval so a
     * temporary full stage followed by a decline cannot be mistaken for final preparation.
     * The predicate is not evidence that an arbitrary weapon really uses the native timer.
     */
    boolean observe(int elapsed, int state, IntUnaryOperator verifiedStateAt) {
        if (fullTicks > 0 || invalid) return false;
        if (verifiedStateAt == null || elapsed < 0 || (state != 0 && state != 1)) {
            invalid = true;
            return false;
        }
        try {
            if (previousElapsed < 0) {
                if (state != 0 || verifiedStateAt.applyAsInt(elapsed) != 0) {
                    invalid = true;
                } else {
                    previousElapsed = elapsed;
                    previousState = state;
                }
                return false;
            }
            long difference = (long)elapsed - previousElapsed;
            if (difference < 0 || difference > MAX_VERIFIED_GAP
                    || verifiedStateAt.applyAsInt(previousElapsed) != previousState
                    || verifiedStateAt.applyAsInt(elapsed) != state) {
                invalid = true;
                return false;
            }
            if (difference == 0) {
                // Paused counters are valid only while their observed and current states agree.
                if (state != previousState) invalid = true;
                return false;
            }
            int transition = -1;
            for (long tick = (long)previousElapsed + 1; tick <= elapsed; tick++) {
                int at = verifiedStateAt.applyAsInt((int)tick);
                if ((at != 0 && at != 1) || at == 0 && transition >= 0) {
                    invalid = true;
                    return false;
                }
                if (at == 1 && transition < 0) transition = (int)tick;
            }
            if (transition >= 0) {
                // Re-read the actual end points too: a changing rule cannot validate itself
                // against one set of observations and then authorize a different boundary.
                if (state != 1 || verifiedStateAt.applyAsInt(previousElapsed) != 0
                        || verifiedStateAt.applyAsInt(elapsed) != 1
                        || !boundaryMatches(verifiedStateAt, transition)) {
                    invalid = true;
                    return false;
                }
                fullTicks = transition;
                return true;
            }
            if (state != 0) {
                invalid = true;
                return false;
            }
            previousElapsed = elapsed;
            previousState = state;
            return false;
        } catch (RuntimeException | LinkageError error) {
            // A broken optional reader invalidates this use; fatal VM failures still propagate.
            invalid = true;
            return false;
        }
    }

    void reset() {
        fullTicks = -1;
        previousElapsed = -1;
        previousState = -1;
        invalid = false;
    }

    /** Native use limits are upper bounds, never a substitute for the full-charge threshold. */
    static boolean validDuration(int ticks, int maxUse) {
        return ticks >= 1 && ticks <= MAX_DURATION && ticks <= maxUse;
    }

    /** Validate a captured threshold against the weapon's current native rule. */
    static boolean boundaryMatches(IntUnaryOperator stateAt, int full) {
        return validDuration(full, MAX_DURATION)
            && stateAt.applyAsInt(0) == 0
            && stateAt.applyAsInt(full - 1) == 0
            && stateAt.applyAsInt(full) == 1;
    }
}
