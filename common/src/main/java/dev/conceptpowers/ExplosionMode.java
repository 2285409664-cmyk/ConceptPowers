package dev.conceptpowers;

final class ExplosionMode {
    static final int SELF_DESTRUCT = 3;

    private ExplosionMode() {}

    static boolean canArmTarget(int mode) {
        return mode >= 0 && mode < SELF_DESTRUCT;
    }
}
