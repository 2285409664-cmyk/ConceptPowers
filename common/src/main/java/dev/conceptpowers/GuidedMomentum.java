package dev.conceptpowers;

/** Paid-speed compensation only; native projectile code remains responsible for choosing direction. */
final class GuidedMomentum {
    record Result(double x, double y, double z, double grant) {}

    private GuidedMomentum() {}

    static Result compensate(double before, double x, double y, double z, double paid, boolean powered) {
        double nativeSpeed = Math.sqrt(x*x + y*y + z*z);
        if (!Double.isFinite(nativeSpeed) || !Double.isFinite(before) || !Double.isFinite(paid))
            return new Result(0, 0, 0, 0);
        if (nativeSpeed < 1e-8 || before <= 0 || paid <= 0)
            return new Result(x, y, z, 0);
        paid = Math.min(paid, before);
        // Cursed sandstorms damp by .9 every tick. Phantom arrows apply .625 only
        // while actively seeking; ordinary .99 air drag must remain after losing a target.
        double damping = powered ? .1 : nativeSpeed < before*.9 ? .375 : 0;
        double replaced = Math.min(Math.max(0, before-nativeSpeed), paid*damping);
        double speed = nativeSpeed + replaced;
        double scale = speed/nativeSpeed;
        return new Result(x*scale, y*scale, z*scale, Math.min(paid, speed));
    }
}
