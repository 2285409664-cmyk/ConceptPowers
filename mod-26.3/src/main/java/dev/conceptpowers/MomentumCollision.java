package dev.conceptpowers;

import static dev.conceptpowers.MomentumService.EPS;
import static dev.conceptpowers.MomentumService.caster;
import static dev.conceptpowers.MomentumService.data;
import static dev.conceptpowers.MomentumService.grantKey;
import static dev.conceptpowers.MomentumService.now;
import static dev.conceptpowers.MomentumService.physicalVelocity;
import static dev.conceptpowers.MomentumService.reduceFall;
import static dev.conceptpowers.MomentumService.remainingLightStep;
import static dev.conceptpowers.MomentumService.setMotion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import dev.conceptpowers.mixin.EntityStepAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Swept body contacts, projectile penetration and wool rebounds for an active impulse. */
final class MomentumCollision {
    private static final int MAX_PATH_BLOCKS = 4096;
    private static final int MAX_BREAKS_PER_TICK = 64;

    private MomentumCollision() {}

    static double normalBudget(Entity entity, Vec3 velocity, Direction.Axis axis) {
        double grant = data(entity).getDoubleOr(grantKey(axis), 0.0);
        double actual = velocity.get(axis) * 20;
        return grant * actual <= 0 ? 0 : Math.min(Math.abs(grant), Math.abs(actual));
    }

    private static void consumeBudget(Entity entity, Direction.Axis axis, double loss) {
        CompoundTag tag = data(entity);
        String key = grantKey(axis);
        double before = tag.getDoubleOr(key, 0.0);
        tag.putDouble(key, Math.copySign(Math.max(0, Math.abs(before) - loss), before));
        if (entity instanceof Projectile) tag.putDouble("granted", Math.max(0, tag.getDoubleOr("granted", 0.0) - loss));
    }

    private static void reflectBudget(Entity entity, Direction.Axis axis, double factor) {
        CompoundTag tag = data(entity);
        String key = grantKey(axis);
        tag.putDouble(key, tag.getDoubleOr(key, 0.0) * factor);
    }

    private static void pendingBounce(Entity entity, Vec3 velocity, Vec3 position) {
        CompoundTag tag = data(entity);
        tag.putDouble("bounceX", velocity.x);
        tag.putDouble("bounceY", velocity.y);
        tag.putDouble("bounceZ", velocity.z);
        tag.putDouble("bouncePosX", position.x);
        tag.putDouble("bouncePosY", position.y);
        tag.putDouble("bouncePosZ", position.z);
        if (velocity.y > 0) tag.putLong("softLandingUntil", now(entity) + 1);
    }

    /** One material application per occupied block, rather than once every tick. */
    private static Vec3 damp(Entity entity, BlockPos pos, BlockState state, Direction.Axis axis, Vec3 velocity) {
        CompoundTag tag = data(entity);
        double factor = MomentumTerrain.materialFactor(state);
        if (factor == 1) return velocity;
        if (tag.contains("dampPos") && tag.getLongOr("dampPos", 0L) == pos.asLong()
                && now(entity) - tag.getLongOr("dampTick", 0L) <= 1) {
            tag.putLong("dampTick", now(entity));
            return velocity;
        }
        tag.putLong("dampPos", pos.asLong());
        tag.putLong("dampTick", now(entity));
        return dampMotion(entity, axis, velocity, factor);
    }

    static Vec3 dampMotion(Entity entity, Direction.Axis axis, Vec3 velocity, double factor) {
        if (factor == 1) return velocity;
        Vec3 after = velocity.with(axis, velocity.get(axis) * factor);
        reduceFall(entity, velocity, after);
        reflectBudget(entity, axis, factor);
        if (entity instanceof Projectile) {
            var tag = data(entity);
            tag.putDouble("granted", tag.getDoubleOr("granted", 0.0) * factor);
        }
        return after;
    }

    /** Body sweep uses the full bounding box, so a two-block-high body pays for both blocks. */
    static void bodyPath(Entity entity) {
        ServerLevel level = (ServerLevel)entity.level();
        Vec3 initial = physicalVelocity(entity);
        AABB start = entity.getBoundingBox();
        double stepRise = lightStepRise(entity, start, initial);
        boolean stepping = stepRise > EPS;
        if (stepping) start = start.move(0, stepRise, 0);
        Vec3 sweepVelocity = stepping ? new Vec3(initial.x, 0, initial.z) : initial;
        AABB swept = start.expandTowards(sweepVelocity).inflate(.001);
        int minX = Mth.floor(swept.minX), maxX = Mth.floor(swept.maxX);
        int minY = Mth.floor(swept.minY), maxY = Mth.floor(swept.maxY);
        int minZ = Mth.floor(swept.minZ), maxZ = Mth.floor(swept.maxZ);
        long count = (long)(maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        // Very large modded entities need their own shape adapter; do not traverse huge boxes.
        if (count > MAX_PATH_BLOCKS || count <= 0) return;
        ArrayList<Surface> surfaces = new ArrayList<>();
        for (BlockPos cursor : BlockPos.betweenClosed(minX, minY, minZ, maxX, maxY, maxZ)) {
            if (!level.hasChunkAt(cursor)) continue;
            BlockState state = level.getBlockState(cursor);
            if (state.isAir()) continue;
            Surface nearest = null;
            for (AABB local : state.getCollisionShape(level, cursor).toAabbs()) {
                Surface hit = sweep(start, sweepVelocity, local.move(cursor), cursor.immutable());
                if (hit != null && (nearest == null || hit.time < nearest.time)) nearest = hit;
            }
            if (nearest != null) surfaces.add(nearest);
        }
        surfaces.sort(Comparator.comparingDouble(Surface::time));
        Vec3 velocity = initial;
        var broken = new ArrayList<MomentumImpactSpread.Contact>();
        Set<BlockPos> handled = new HashSet<>();
        Set<Direction.Axis> stopped = new HashSet<>();
        for (Surface surface : surfaces) {
            if (!handled.add(surface.pos) || stopped.contains(surface.axis)) continue;
            // Recheck the reduced path. Earlier penetration consumes actual velocity.
            BlockState state = level.getBlockState(surface.pos);
            if (state.isAir()) continue;
            Surface actual = null;
            for (AABB box : state.getCollisionShape(level, surface.pos).toAabbs()) {
                actual = sweep(start, stepping ? new Vec3(velocity.x, 0, velocity.z) : velocity, box.move(surface.pos), surface.pos);
                if (actual != null) break;
            }
            if (actual == null) continue;
            Direction.Axis axis = actual.axis;
            double incoming = Math.abs(velocity.get(axis)) * 20;
            if (incoming <= EPS) continue;
            if (state.is(BlockTags.WOOL)) {
                CompoundTag tag = data(entity);
                Vec3 pending = tag.contains("bounceX") ? new Vec3(tag.getDoubleOr("bounceX", 0.0),
                        tag.getDoubleOr("bounceY", 0.0), tag.getDoubleOr("bounceZ", 0.0)) : velocity;
                pendingBounce(entity, pending.with(axis, -.8 * pending.get(axis)), entity.position());
                reflectBudget(entity, axis, -.8);
                stopped.add(axis);
                continue;
            }
            velocity = damp(entity, surface.pos, state, axis, velocity);
            double speed = Math.abs(velocity.get(axis)) * 20;
            double budget = normalBudget(entity, velocity, axis);
            double impactSpeed = Math.min(speed, budget);
            double wallDamage = queueImpact(entity, impactSpeed);
            var resistance = MomentumTerrain.resistance(state, level, surface.pos);
            if (broken.size() < MAX_BREAKS_PER_TICK && impactSpeed + EPS >= resistance.breakSpeed()
                    && MomentumTerrain.tryBreak(level, caster(entity), entity, surface.pos, state)) {
                broken.add(new MomentumImpactSpread.Contact(surface.pos, impactSpeed, wallDamage));
                data(entity).putBoolean("brokeWall", true);
                double current = velocity.get(axis);
                velocity = velocity.with(axis, Math.copySign(Math.max(0, Math.abs(current) - resistance.speedLoss() / 20), current));
                consumeBudget(entity, axis, resistance.speedLoss());
            } else stopped.add(axis);
        }
        if (velocity.distanceToSqr(initial) > EPS * EPS) setMotion(entity, velocity);
        if (!broken.isEmpty()) {
            MomentumImpactSpread.apply(entity, caster(entity), broken, MAX_BREAKS_PER_TICK - broken.size());
        }
    }

    /** Reuse native headroom/step resolution before deciding whether a ledge is a wall impact. */
    private static double lightStepRise(Entity entity, AABB start, Vec3 velocity) {
        if (remainingLightStep(entity) == 0 || velocity.horizontalDistanceSqr() < EPS) return 0;
        Vec3 stepped = ((EntityStepAccess)entity).conceptpowers$collide(velocity);
        if (stepped.y <= EPS) return 0;
        var collisions = entity.level().getEntityCollisions(entity, start.expandTowards(velocity));
        Vec3 flat = Entity.collideBoundingBox(entity, velocity, start, entity.level(), collisions);
        if (stepped.horizontalDistanceSqr() <= flat.horizontalDistanceSqr() + EPS) return 0;
        Vec3 rise = new Vec3(0, stepped.y, 0);
        Vec3 clearRise = Entity.collideBoundingBox(entity, rise, start, entity.level(),
            entity.level().getEntityCollisions(entity, start.expandTowards(rise)));
        return Math.abs(clearRise.y - rise.y) < EPS ? rise.y : 0;
    }

    private static double queueImpact(Entity entity, double normalSpeed) {
        CompoundTag tag = data(entity);
        int strength = Mth.clamp(tag.getIntOr("strength", 0), 0, 4);
        double damage = Math.min(Balance.IMPACT_CAP[strength], Balance.IMPACT_SLOPE * Math.max(0, normalSpeed - 8));
        if (entity instanceof LivingEntity && damage > 0 && !tag.getBooleanOr("impactUsed", false)) {
            tag.putDouble("impactDamage", Math.max(tag.getDoubleOr("impactDamage", 0.0), damage));
        }
        return damage;
    }

    /** Finite slab intersection for a swept body against a block collision cuboid. */
    private static Surface sweep(AABB moving, Vec3 velocity, AABB obstacle, BlockPos pos) {
        double enter = -Double.MAX_VALUE, exit = Double.MAX_VALUE;
        Direction.Axis normal = null;
        for (Direction.Axis axis : Direction.Axis.values()) {
            double v = velocity.get(axis);
            double aMin = axis.choose(moving.minX, moving.minY, moving.minZ);
            double aMax = axis.choose(moving.maxX, moving.maxY, moving.maxZ);
            double bMin = axis.choose(obstacle.minX, obstacle.minY, obstacle.minZ);
            double bMax = axis.choose(obstacle.maxX, obstacle.maxY, obstacle.maxZ);
            if (Math.abs(v) < EPS) {
                if (aMax <= bMin + EPS || aMin >= bMax - EPS) return null;
                continue;
            }
            double t1 = (bMin - aMax) / v, t2 = (bMax - aMin) / v;
            double axisEnter = Math.min(t1, t2), axisExit = Math.max(t1, t2);
            if (axisEnter > enter) { enter = axisEnter; normal = axis; }
            exit = Math.min(exit, axisExit);
            if (enter > exit + EPS) return null;
        }
        if (normal == null || enter < -EPS || enter > 1 + EPS || exit < 0) return null;
        return new Surface(pos, normal, Math.max(0, enter));
    }

    private record Surface(BlockPos pos, Direction.Axis axis, double time) {}

    /** Ray trace each remaining wall after each successful break, preventing endpoint tunnelling. */
    static void projectilePath(Projectile arrow) {
        ServerLevel level = (ServerLevel)arrow.level();
        CompoundTag tag = data(arrow);
        if (tag.contains("landedX") && arrow.position().distanceToSqr(new Vec3(tag.getDoubleOr("landedX", 0.0),
                tag.getDoubleOr("landedY", 0.0), tag.getDoubleOr("landedZ", 0.0))) < .01) return;
        Vec3 velocity = arrow.getDeltaMovement();
        Vec3 original = velocity;
        Set<BlockPos> damped = new HashSet<>();
        for (int i = 0; i < MAX_BREAKS_PER_TICK; i++) {
            Vec3 start = arrow.position(), end = start.add(velocity);
            if (!loadedPath(level, start, end)) break;
            BlockHitResult block = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, arrow));
            if (block.getType() == HitResult.Type.MISS || !level.hasChunkAt(block.getBlockPos())) break;
            EntityHitResult entity = ProjectileUtil.getEntityHitResult(level, arrow, start, end,
                    arrow.getBoundingBox().expandTowards(velocity).inflate(1),
                    candidate -> candidate != arrow.getOwner() && candidate.isAlive()
                            && !candidate.isSpectator() && candidate.isPickable());
            // Native on-hit decides piercing/entity behaviour; don't pre-break a wall behind a victim.
            if (entity != null && entity.getLocation().distanceToSqr(start) < block.getLocation().distanceToSqr(start)) break;
            BlockPos pos = block.getBlockPos();
            BlockState state = level.getBlockState(pos);
            Direction.Axis axis = block.getDirection().getAxis();
            if (state.is(BlockTags.WOOL)) break; // Actual impact event performs the bounce at contact.
            if (damped.add(pos)) velocity = damp(arrow, pos, state, axis, velocity);
            double cost = MomentumTerrain.tryBreakProjectile(level, caster(arrow), arrow, pos, state,
                    normalBudget(arrow, velocity, axis));
            if (!Double.isFinite(cost)) break;
            if (arrow instanceof AbstractArrow) tag.putBoolean("syncArrowFlight", true);
            velocity = afterPenetration(arrow, velocity, axis, cost);
        }
        if (velocity.distanceToSqr(original) > EPS * EPS) setMotion(arrow, velocity);
    }

    static Vec3 afterPenetration(Projectile arrow, Vec3 velocity, Direction.Axis axis, double cost) {
        consumeBudget(arrow, axis, cost);
        double value = velocity.get(axis);
        return velocity.with(axis, Math.copySign(Math.max(0, Math.abs(value) - cost / 20), value));
    }

    private static boolean loadedPath(ServerLevel level, Vec3 start, Vec3 end) {
        // Do not force chunk loads or traverse arbitrarily long paths supplied by another mod.
        if (start.distanceToSqr(end) > 16 * 16) return false;
        int minX = Mth.floor(Math.min(start.x, end.x)) >> 4;
        int maxX = Mth.floor(Math.max(start.x, end.x)) >> 4;
        int minZ = Mth.floor(Math.min(start.z, end.z)) >> 4;
        int maxZ = Mth.floor(Math.max(start.z, end.z)) >> 4;
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            if (!level.hasChunkAt(new BlockPos(x << 4, Mth.floor(start.y), z << 4))) return false;
        }
        return true;
    }

    static void bounceProjectile(Projectile arrow, BlockHitResult hit) {
        Vec3 before = arrow.getDeltaMovement();
        Direction.Axis axis = hit.getDirection().getAxis();
        Vec3 after = before.with(axis, -.8 * before.get(axis));
        Vec3 normal = hit.getDirection().getUnitVec3();
        pendingBounce(arrow, after, hit.getLocation().add(normal.scale(.03)));
        reflectBudget(arrow, axis, -.8);
        data(arrow).putDouble("granted", data(arrow).getDoubleOr("granted", 0.0) * .8);
    }
}
