package dev.conceptpowers;

/** Preparation authorization checks; runs without a Minecraft process. */
public final class WeaponPreparationChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static WeaponPreparation enabled() {
        WeaponPreparation state = new WeaponPreparation();
        state.setEnabled(true);
        return state;
    }

    public static void main(String[] args) {
        WeaponPreparation state = new WeaponPreparation();
        state.beginUse();
        state.setEnabled(true);
        require(!state.finishNaturalUse(true) && !state.rangedReady(),
            "a draw started before enabling must not prime at its full release");
        state.beginUse();
        require(state.finishNaturalUse(true) && state.rangedReady() && !state.mayRestoreUse(),
            "the next fresh full draw primes without restoring or charging that first release");
        state.endUse();
        state.beginUse();
        require(state.needsRestore(), "only a subsequent fresh use may restore");
        state.markRestored();
        require(state.restoredUse() && !state.needsRestore(),
            "held load ticks must not pay again after the first native restoration");

        long oldEpoch = state.epoch();
        state.setEnabled(false);
        require(state.epoch() > oldEpoch && !state.rangedReady() && !state.meleeReady(),
            "disabling must invalidate every prepared state and active use");
        state.beginUse();
        require(!state.finishNaturalUse(true) && !state.meleeAttack(true),
            "full preparation while disabled cannot be cached");
        state.setEnabled(true);
        require(!state.rangedReady() && !state.meleeReady(), "enabling cannot recover off-state readiness");

        state.beginUse();
        state.finishNaturalUse(true);
        oldEpoch = state.epoch();
        state.invalidate(); // switch to another weapon
        state.invalidate(); // switch back
        require(state.epoch() > oldEpoch && !state.rangedReady(),
            "switching away and back must lose the earlier weapon preparation");
        state.beginUse();
        require(!state.mayRestoreUse() && !state.finishNaturalUse(false),
            "a partial first draw after a weapon change must remain partial");

        for (int full : new int[] {10, 20, 40}) {
            WeaponPreparation weapon = enabled();
            weapon.beginUse();
            require(!weapon.finishNaturalUse((full - 1) >= full),
                "preparation must not become ready one tick before the native " + full + "-tick threshold");
            weapon.endUse();
            weapon.beginUse();
            require(weapon.finishNaturalUse(full >= full) && !weapon.needsRestore(),
                "the native full threshold should prime without paying");
            weapon.endUse();
            weapon.beginUse();
            require(weapon.needsRestore(), "the next release may restore a native " + full + "-tick weapon");
        }

        WeaponPreparation melee = enabled();
        require(!melee.meleeAttack(false) && !melee.meleeReady(),
            "first partial melee damage must not be upgraded to a full attack");
        require(melee.meleeAttack(true) && melee.meleeReady(),
            "a naturally full melee attack may prime its following cooldown reset");
        require(melee.meleeAttack(false), "later attacks may consume a prepared melee reset");
        melee.setEnabled(false);
        melee.setEnabled(true);
        require(!melee.meleeAttack(false), "reenabling requires fresh native melee preparation");

        System.out.println("PASS: toggle during draw, disabled preparation, weapon swap back, first partial use, native thresholds, one payment per load and melee readiness");
    }
}
