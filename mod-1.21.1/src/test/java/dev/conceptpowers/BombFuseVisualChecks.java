package dev.conceptpowers;

public final class BombFuseVisualChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        for (int duration : new int[]{60, 160}) {
            require(BombFuseVisual.stage(BombFuseVisual.progress(duration, duration, 0)) == 0, "new bomb starts with fine cracks");
            require(BombFuseVisual.stage(BombFuseVisual.progress(duration / 2, duration, 0)) == 5, "both fuse lengths share halfway appearance");
            require(BombFuseVisual.stage(BombFuseVisual.progress(1, duration, .9F)) == 9, "last tick has strongest cracks");
            require(BombFuseVisual.progress(1, duration, 1) == -1, "expiry clears surface even before next network snapshot");
            for (int tick = 0; tick < duration - 5; tick++) {
                float before = BombFuseVisual.progress(duration - tick, duration, 5.25F);
                float refreshed = BombFuseVisual.progress(duration - tick - 5, duration, .25F);
                require(Math.abs(before - refreshed) < .00001F, "snapshot refresh cannot restart animation");
            }
        }
        require(BombFuseVisual.progress(30, 60, Float.NaN) < 0, "invalid time hidden");
        require(BombFuseVisual.progress(30, 0, 0) < 0, "invalid duration hidden");
        System.out.println("PASS: 3s/8s surface progression, final-stage visibility, expiration and snapshot continuity");
    }
}
