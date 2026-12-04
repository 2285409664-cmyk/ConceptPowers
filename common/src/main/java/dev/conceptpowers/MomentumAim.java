package dev.conceptpowers;

/** Aim assistance for pushing another body; angles are measured below the horizon. */
final class MomentumAim {
    static final double DOWNWARD_TOLERANCE_DEGREES = 30;
    private static final double MAX_SLOPE = Math.tan(Math.toRadians(DOWNWARD_TOLERANCE_DEGREES));

    private MomentumAim() {}

    static boolean flattenDownward(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || y >= 0) return false;
        double horizontal = Math.hypot(x, z);
        // Tolerance only absorbs the float rounding of Minecraft's look vector at 30°.
        return horizontal > 1.0e-6 && -y <= horizontal * (MAX_SLOPE + 1.0e-7);
    }
}
