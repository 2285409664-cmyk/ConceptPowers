package dev.conceptpowers;

/** Snapshot-relative countdown: the same ten fracture stages cover either fuse duration. */
final class BombFuseVisual {
    private BombFuseVisual() {}

    static float progress(int remaining, int duration, float elapsed) {
        if (duration <= 0 || remaining <= 0 || !Float.isFinite(elapsed)) return -1;
        float left = remaining - Math.max(0, elapsed);
        return left <= 0 ? -1 : Math.max(0, Math.min(1, 1 - left / duration));
    }

    static int stage(float progress) {
        return Math.max(0, Math.min(9, (int)(progress * 10)));
    }
}
