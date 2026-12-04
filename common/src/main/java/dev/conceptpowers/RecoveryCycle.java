package dev.conceptpowers;

/** Pure timing rules shared by persistent player state and the regression checks. */
final class RecoveryCycle {
    static final long DELAY_TICKS = 3 * 60 * 20;
    static final long IDLE = -1;

    private RecoveryCycle() {}

    static long begin(long startedAt, long now, boolean instant) {
        if (instant) return IDLE;
        return startedAt == IDLE ? Math.max(0, now) : startedAt;
    }

    static long waitTicks(long startedAt, long now, boolean instant) {
        if (instant || startedAt == IDLE) return 0;
        // Clamp the displayed wait after a restored world clock and avoid
        // computing a deadline sum that could overflow.
        long elapsed = Math.max(0, now - startedAt);
        return Math.max(0, DELAY_TICKS - elapsed);
    }

    static double recover(long startedAt, long now, boolean instant,
                          double energy, double capacity, double perTick) {
        return waitTicks(startedAt, now, instant) == 0
            ? Math.min(capacity, energy + perTick) : energy;
    }

    static boolean finished(long startedAt, long now, boolean instant,
                            double energy, double capacity) {
        return instant || startedAt != IDLE
            && waitTicks(startedAt, now, false) == 0 && energy >= capacity;
    }

    static long migrate(long now, boolean hasLegacyUse, long legacyUse,
                        boolean instant, double energy, double capacity) {
        if (instant || !hasLegacyUse) return IDLE;
        long startedAt = Math.max(0, Math.min(now, legacyUse));
        return finished(startedAt, now, false, energy, capacity) ? IDLE : startedAt;
    }
}
