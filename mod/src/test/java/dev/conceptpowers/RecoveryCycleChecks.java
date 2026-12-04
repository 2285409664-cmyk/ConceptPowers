package dev.conceptpowers;

/** Run with plain Java; no Minecraft process or test library is required. */
public final class RecoveryCycleChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        long start = RecoveryCycle.begin(RecoveryCycle.IDLE, 100, false);
        require(start == 100 && RecoveryCycle.waitTicks(start, 100, false) == 3600,
            "first use must start a three-minute countdown");
        start = RecoveryCycle.begin(start, 3500, false);
        require(start == 100 && RecoveryCycle.waitTicks(start, 3500, false) == 200,
            "later use must not push the deadline back");
        require(RecoveryCycle.recover(start, 3699, false, 20, 100, .5) == 20,
            "recovery must not start before the boundary");
        require(RecoveryCycle.recover(start, 3700, false, 20, 100, .5) == 20.5,
            "recovery must start exactly at three minutes");

        // Repeated spending after the deadline never creates a fresh wait.
        double energy = 20;
        for (long tick = 3700; tick < 3800; tick++) {
            if (tick % 10 == 0) {
                energy -= 1;
                start = RecoveryCycle.begin(start, tick, false);
            }
            energy = RecoveryCycle.recover(start, tick, false, energy, 100, .5);
        }
        require(energy == 60 && start == 100,
            "casting while recovering must preserve the active recovery phase");

        energy = RecoveryCycle.recover(start, 4000, false, 99.8, 100, .5);
        require(energy == 100 && RecoveryCycle.finished(start, 4000, false, energy, 100),
            "filling the bar must finish the cycle without overshooting");
        start = RecoveryCycle.begin(RecoveryCycle.IDLE, 4001, false);
        require(start == 4001 && RecoveryCycle.waitTicks(start, 4001, false) == 3600,
            "the next use after recovery must begin a new full countdown");

        // Free recording is still a use: a full bar does not cancel its wait.
        require(!RecoveryCycle.finished(start, 4002, false, 100, 100),
            "a full bar during the wait must not erase a free-use countdown");
        require(RecoveryCycle.finished(start, 7601, false, 100, 100),
            "a free-use countdown may finish when its deadline passes");
        require(RecoveryCycle.waitTicks(RecoveryCycle.IDLE, 50, false) == 0,
            "an unused ability must not display a countdown");
        require(RecoveryCycle.recover(RecoveryCycle.IDLE, 50, false, 100, 200, 1.25) == 101.25,
            "an idle capacity upgrade may refill without inventing an ability use");

        require(RecoveryCycle.begin(4001, 4100, true) == RecoveryCycle.IDLE,
            "tier five must discard any earlier countdown");
        require(RecoveryCycle.waitTicks(4001, 4100, true) == 0
                && RecoveryCycle.recover(4001, 4100, true, 0, 1_000_000, 500_000) == 500_000,
            "tier five must retain its configured immediate recovery speed");
        require(RecoveryCycle.begin(RecoveryCycle.IDLE, 4200, false) == 4200,
            "using a lower tier after tier five must start a fresh cycle");

        require(RecoveryCycle.migrate(2000, true, 500, false, 20, 100) == 500,
            "migration must preserve the available legacy timestamp");
        require(RecoveryCycle.waitTicks(500, 3000, false) == 1100,
            "restoring a persisted start must preserve elapsed time");
        require(RecoveryCycle.migrate(5000, true, 500, false, 20, 100) == 500
                && RecoveryCycle.waitTicks(500, 5000, false) == 0,
            "an already elapsed legacy wait must permit recovery immediately");
        require(RecoveryCycle.migrate(5000, true, 500, false, 100, 100) == RecoveryCycle.IDLE,
            "an old completed full bar must not retain a stale cycle");
        require(RecoveryCycle.migrate(5000, false, 0, false, 100, 100) == RecoveryCycle.IDLE,
            "new players must not acquire a synthetic cycle during migration");
        require(RecoveryCycle.waitTicks(1000, 900, false) == 3600,
            "clock rollback must not produce a wait longer than three minutes");
        System.out.println("PASS: first-use timer, no postponement, exact boundary, casting during recovery, full-bar restart, free records, tier five, migration and persisted clocks");
    }
}
