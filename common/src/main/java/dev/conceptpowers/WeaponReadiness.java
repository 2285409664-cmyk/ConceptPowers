package dev.conceptpowers;

/** Immutable view of the equipment state already observed by the server. */
record WeaponReadiness(long epoch, boolean bowReady, boolean meleeReady, int fullDrawTicks,
                       String weaponId, boolean canRestoreDraw, double drawCost, int paidPreviewId) {
    private static final WeaponReadiness UNOBSERVED = new WeaponReadiness(0, false, false, -1, "", false, 0, 0);

    static WeaponReadiness empty(long epoch) {
        return epoch == 0 ? UNOBSERVED : new WeaponReadiness(epoch, false, false, -1, "", false, 0, 0);
    }
}
