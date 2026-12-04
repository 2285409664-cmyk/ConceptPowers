package dev.conceptpowers;

public final class MomentumAimChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static boolean flatten(double pitch, double yaw, double magnitude) {
        double elevation = Math.toRadians(pitch), heading = Math.toRadians(yaw);
        double horizontal = Math.cos(elevation) * magnitude;
        return MomentumAim.flattenDownward(-Math.sin(heading) * horizontal,
            -Math.sin(elevation) * magnitude, Math.cos(heading) * horizontal);
    }

    public static void main(String[] args) {
        for (double yaw : new double[]{-180, -135, -90, -45, 0, 45, 90, 135, 180}) {
            for (double magnitude : new double[]{.01, 1, 100}) {
                for (double pitch : new double[]{.001, 1, 15, 29.999, 30}) {
                    require(flatten(pitch, yaw, magnitude), "shallow aim must be horizontal: " + pitch);
                }
                for (double pitch : new double[]{-90, -30, -.001, 0, 30.001, 45, 89.999, 90}) {
                    require(!flatten(pitch, yaw, magnitude), "intentional vertical aim must survive: " + pitch);
                }
            }
        }
        require(!MomentumAim.flattenDownward(0, -1, 0), "straight down must remain down");
        require(!MomentumAim.flattenDownward(0, 0, 0), "zero direction must not flatten");
        require(!MomentumAim.flattenDownward(Double.NaN, -1, 1), "NaN must not enter the assist");
        require(!MomentumAim.flattenDownward(1, Double.NEGATIVE_INFINITY, 1), "infinity must not enter the assist");
        // Entity#getLookAngle returns components rounded through Mth's float trigonometry.
        require(MomentumAim.flattenDownward(0, -.5f, (float)Math.cos(Math.PI / 6)),
            "the 30-degree boundary must tolerate float look-vector rounding");
        System.out.println("PASS: momentum downward aim boundary, yaw/magnitude independence and deliberate vertical control");
    }
}
