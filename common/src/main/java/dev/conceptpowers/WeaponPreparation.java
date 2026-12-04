package dev.conceptpowers;

/** Pure readiness state: an old draw can never cross a toggle or weapon-change boundary. */
final class WeaponPreparation {
    private long epoch;
    private boolean enabled;
    private boolean rangedReady;
    private boolean meleeReady;
    private long useEpoch = -1;
    private boolean restoreThisUse;
    private boolean useRestored;

    long epoch() { return epoch; }
    boolean enabled() { return enabled; }
    boolean rangedReady() { return enabled && rangedReady; }
    boolean meleeReady() { return enabled && meleeReady; }

    boolean setEnabled(boolean value) {
        if (enabled == value) return false;
        enabled = value;
        invalidate();
        return true;
    }

    void invalidate() {
        epoch++;
        rangedReady = false;
        meleeReady = false;
        endUse();
    }

    void beginUse() {
        useEpoch = enabled ? epoch : -1;
        restoreThisUse = enabled && rangedReady;
        useRestored = false;
    }

    boolean eligibleUse() { return enabled && useEpoch == epoch; }
    boolean mayRestoreUse() { return eligibleUse() && restoreThisUse; }
    boolean needsRestore() { return mayRestoreUse() && !useRestored; }
    void markRestored() { if (mayRestoreUse()) useRestored = true; }
    boolean restoredUse() { return eligibleUse() && useRestored; }

    /** Only an unmodified, newly started full preparation may create readiness. */
    boolean finishNaturalUse(boolean fullyPrepared) {
        if (!eligibleUse() || restoreThisUse || !fullyPrepared) return false;
        rangedReady = true;
        return true;
    }

    void endUse() {
        useEpoch = -1;
        restoreThisUse = false;
        useRestored = false;
    }

    /** First partial attacks stay partial; after a natural full attack, resets are permitted. */
    boolean meleeAttack(boolean naturallyPrepared) {
        if (!enabled) return false;
        if (naturallyPrepared) meleeReady = true;
        return meleeReady;
    }
}
