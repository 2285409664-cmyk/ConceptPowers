package dev.conceptpowers;

/** Progress within the server-provided tier interval; never guesses local config defaults. */
public record TierProgress(boolean available, boolean maxed, long earned, long required,
                           long remaining, double fraction) {
    private static final TierProgress UNAVAILABLE = new TierProgress(false, false, 0, 0, 0, 0);

    public static TierProgress unavailable() { return UNAVAILABLE; }

    /** The maximum tier uses next=-1; inconsistent snapshots stay unavailable until refreshed. */
    public static TierProgress of(long xp, long start, long next, int tier) {
        if (tier < 0 || tier > 4 || xp < 0 || start < 0 || xp < start) return unavailable();
        if (tier == 4) {
            return next == -1 ? new TierProgress(true, true, xp - start, 0, 0, 1) : unavailable();
        }
        if (next <= start || xp >= next) return unavailable();
        // Ordered, nonnegative operands make each subtraction safe even at Long.MAX_VALUE.
        long required = next - start;
        long earned = xp - start;
        long remaining = next - xp;
        // A rounded double must not visually claim a completed tier while one XP remains.
        double fraction = Math.min(Math.nextDown(1.0), (double)earned / required);
        return new TierProgress(true, false, earned, required, remaining, fraction);
    }
}
