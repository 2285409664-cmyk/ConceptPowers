package dev.conceptpowers;

/** Server-threshold interval, stale snapshot and large cumulative-XP scenarios. */
public final class TierProgressChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        long[] defaults = {0, 500, 4020, 20000, 200000};
        for (int tier = 0; tier < 4; tier++) {
            long start = defaults[tier], next = defaults[tier + 1];
            var first = TierProgress.of(start, start, next, tier);
            require(first.available() && !first.maxed() && first.earned() == 0
                && first.required() == next - start && first.remaining() == next - start
                && first.fraction() == 0, "new tier did not begin at zero progress");
            var last = TierProgress.of(next - 1, start, next, tier);
            require(last.available() && last.remaining() == 1 && last.earned() == last.required() - 1
                && last.fraction() > 0 && last.fraction() < 1, "last XP of tier incorrect");
            require(!TierProgress.of(next, start, next, tier).available(), "stale old-tier snapshot accepted");
        }
        var second = TierProgress.of(1000, 500, 4020, 1);
        require(second.earned() == 500 && second.required() == 3520 && second.remaining() == 3020,
            "progress used all-time XP instead of the current tier interval");
        var custom = TierProgress.of(175, 100, 200, 2);
        require(custom.available() && custom.earned() == 75 && custom.remaining() == 25
            && custom.fraction() == .75, "custom server thresholds were replaced by default values");
        var maxed = TierProgress.of(200000, 200000, -1, 4);
        require(maxed.available() && maxed.maxed() && maxed.remaining() == 0 && maxed.fraction() == 1,
            "maximum tier should be full with no next-level requirement");
        require(TierProgress.of(Long.MAX_VALUE, 200000, -1, 4).maxed(), "maximum cumulative XP overflowed");
        var nearLimit = TierProgress.of(Long.MAX_VALUE - 1, Long.MAX_VALUE - 3, Long.MAX_VALUE, 3);
        require(nearLimit.available() && nearLimit.earned() == 2 && nearLimit.required() == 3
            && nearLimit.remaining() == 1 && Math.abs(nearLimit.fraction() - 2.0 / 3.0) < 1e-12,
            "large custom interval lost integer precision");
        var wideInterval = TierProgress.of(Long.MAX_VALUE - 1, 0, Long.MAX_VALUE, 0);
        require(wideInterval.available() && wideInterval.remaining() == 1 && wideInterval.fraction() < 1,
            "double rounding incorrectly completed a wide interval");
        for (long[] invalid : new long[][]{
            {-1, 0, 500, 0}, {10, -1, 500, 0}, {10, 20, 500, 0},
            {20, 20, 20, 0}, {20, 20, 19, 0}, {500, 0, 500, 0},
            {0, 0, 500, -1}, {0, 0, 500, 5}, {200000, 200000, 0, 4},
            {199999, 200000, -1, 4}
        }) require(!TierProgress.of(invalid[0], invalid[1], invalid[2], (int)invalid[3]).available(),
            "invalid or inconsistent snapshot accepted");
        require(!TierProgress.unavailable().available() && TierProgress.unavailable().fraction() == 0,
            "missing sync should not invent progress");
        System.out.println("PASS: tier boundaries, current-interval XP, custom thresholds, max tier, stale snapshots and long limits");
    }
}
