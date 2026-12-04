package dev.conceptpowers;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;

/** Native projectile damage and steering during a paid momentum impulse. */
final class MomentumProjectileFlight {
    private static final Map<Projectile, GuidanceFrame> GUIDANCE = new HashMap<>();
    private static final Map<Projectile, ProjectileImpactEvent> FIXED_IMPACTS = new HashMap<>();
    private static final double EPS_SQUARED = MomentumService.EPS * MomentumService.EPS;

    private record GuidanceFrame(double speed, double budget, boolean powered) {}

    private MomentumProjectileFlight() {}

    static void clearFrames() {
        GUIDANCE.clear();
        FIXED_IMPACTS.clear();
    }

    static void clear(Projectile arrow) {
        restoreFixedDamage(arrow);
        GUIDANCE.remove(arrow);
        FIXED_IMPACTS.remove(arrow);
    }

    static void beforeTick(Projectile arrow) {
        GUIDANCE.remove(arrow);
        if (!MomentumService.active(arrow) || !RangedCompatibility.projectileActive(arrow)) restoreFixedDamage(arrow);
    }

    static void beforeMove(Projectile arrow, CompoundTag tag) {
        // Leave the first face intact for a charged shot's native impact and tick-end crater.
        if (!ChargedProjectileService.waitingForImpact(arrow)) MomentumCollision.projectilePath(arrow);

        // Guidance uses the paid motion left after any direct penetration.
        if (!RangedCompatibility.needsGuidanceCompensation(arrow)) return;
        boolean powered = RangedCompatibility.guidancePower(arrow).lengthSqr() > EPS_SQUARED;
        GUIDANCE.put(arrow, new GuidanceFrame(arrow.getDeltaMovement().length(), remainingGrant(tag), powered));
    }

    static void afterTick(Projectile arrow) {
        ProjectileImpactEvent impact = FIXED_IMPACTS.remove(arrow);
        if (impact != null && !impact.isCanceled()) restoreFixedDamage(arrow);
        finishGuidance(arrow);
    }

    static void updateFixedDamage(Projectile arrow, Vec3 velocity) {
        if (!RangedCompatibility.hasMutableDamage(arrow) || RangedCompatibility.speedScaledDamage(arrow)
                || ChargedProjectileService.hasDamageBudget(arrow)) return;
        CompoundTag tag = MomentumService.data(arrow);
        if (!tag.contains("originalFixedDamage")) {
            tag.putDouble("originalFixedDamage", RangedCompatibility.baseDamage(arrow));
        }
        // Some guided projectiles spawn at rest. Their initial reference is only a divisor.
        double reference = Math.max(20, tag.getDoubleOr("reference", 0.0));
        double extra = Math.min(velocity.length() * 20, Math.max(0, tag.getDoubleOr("granted", 0.0)));
        double multiplier = Math.min(4, 1 + extra / reference);
        RangedCompatibility.setBaseDamage(arrow, tag.getDoubleOr("originalFixedDamage", 0.0) * multiplier);
    }

    static void restoreFixedDamage(Projectile arrow) {
        CompoundTag tag = MomentumService.data(arrow);
        if (tag.contains("originalFixedDamage")) {
            RangedCompatibility.setBaseDamage(arrow, tag.getDoubleOr("originalFixedDamage", 0.0));
            tag.remove("originalFixedDamage");
        }
    }

    static void rememberImpact(ProjectileImpactEvent event) {
        Projectile arrow = event.getProjectile();
        if (arrow.level().isClientSide() || !MomentumService.active(arrow)
                || event.getRayTraceResult().getType() == HitResult.Type.MISS) return;
        CompoundTag tag = MomentumService.data(arrow);
        if (!event.isCanceled() || tag.contains("bounceX")) {
            tag.putLong("guidanceImpactTick", MomentumService.now(arrow));
        }
        boolean acceptsHit = !(event.getRayTraceResult() instanceof EntityHitResult)
            || RangedCompatibility.acceptsEntityImpact(arrow);
        if (!event.isCanceled() && acceptsHit && tag.contains("originalFixedDamage")) {
            FIXED_IMPACTS.putIfAbsent(arrow, event);
        }
    }

    private static double remainingGrant(CompoundTag tag) {
        return new Vec3(tag.getDoubleOr("grantx", 0.0), tag.getDoubleOr("granty", 0.0), tag.getDoubleOr("grantz", 0.0)).length() / 20;
    }

    private static void finishGuidance(Projectile arrow) {
        GuidanceFrame frame = GUIDANCE.remove(arrow);
        if (frame == null || !MomentumService.active(arrow) || !RangedCompatibility.projectileActive(arrow)) return;
        CompoundTag tag = MomentumService.data(arrow);
        if (tag.contains("bounceX") || (tag.contains("guidanceImpactTick")
                && tag.getLongOr("guidanceImpactTick", 0L) == MomentumService.now(arrow))) return;

        Vec3 nativeVelocity = arrow.getDeltaMovement();
        GuidedMomentum.Result result = GuidedMomentum.compensate(frame.speed(), nativeVelocity.x, nativeVelocity.y,
            nativeVelocity.z, Math.min(frame.budget(), remainingGrant(tag)), frame.powered());
        Vec3 after = new Vec3(result.x(), result.y(), result.z());
        if (after.distanceToSqr(nativeVelocity) > EPS_SQUARED) MomentumService.setMotion(arrow, after);

        // Follow native steering while rotating only the remaining paid grant.
        double grantedSpeed = result.grant() * 20;
        Vec3 grant = after.lengthSqr() > EPS_SQUARED ? after.normalize().scale(grantedSpeed) : Vec3.ZERO;
        tag.putDouble("grantx", grant.x);
        tag.putDouble("granty", grant.y);
        tag.putDouble("grantz", grant.z);
        tag.putDouble("granted", Math.min(tag.getDoubleOr("granted", 0.0), grantedSpeed));
    }
}
