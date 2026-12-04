package dev.conceptpowers;

/** Required impact speed and speed lost per block, both in blocks per second. */
record MomentumResistance(double breakSpeed, double speedLoss) {
    static final double MIN_BREAK_SPEED = 20;
    static final MomentumResistance UNBREAKABLE =
            new MomentumResistance(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);

    private record Anchor(double hardness, MomentumResistance resistance) {
        Anchor(double hardness, double breakSpeed, double speedLoss) {
            this(hardness, new MomentumResistance(breakSpeed, speedLoss));
        }
    }

    private static final Anchor[] CURVE = {
        new Anchor(0, MIN_BREAK_SPEED, 2),
        new Anchor(0.5, 24, 4),
        new Anchor(1.5, 48, 10),
        new Anchor(5, 90, 18),
        new Anchor(50, 125, 60)
    };

    static MomentumResistance forHardness(double hardness) {
        if (!Double.isFinite(hardness) || hardness < 0) return UNBREAKABLE;
        Anchor lower = CURVE[0];
        if (hardness == lower.hardness) return lower.resistance;
        for (int i = 1; i < CURVE.length; i++) {
            Anchor upper = CURVE[i];
            if (hardness == upper.hardness) return upper.resistance;
            if (hardness < upper.hardness) {
                double t = (hardness - lower.hardness) / (upper.hardness - lower.hardness);
                var a = lower.resistance;
                var b = upper.resistance;
                return new MomentumResistance(a.breakSpeed + t * (b.breakSpeed - a.breakSpeed),
                        a.speedLoss + t * (b.speedLoss - a.speedLoss));
            }
            lower = upper;
        }
        // Beyond the obsidian reference, twice its hardness needs twice the speed and costs twice as much.
        double scale = hardness / lower.hardness;
        return new MomentumResistance(lower.resistance.breakSpeed * scale, lower.resistance.speedLoss * scale);
    }
}
