package dev.conceptpowers;

import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A charged shot reserves its first native impact instead of pre-drilling the approach.
 * Snapshot motion at contact. The event listener rechecks cancellation and player protection
 * at tick end before calling resolve, when vanilla may already have embedded the arrow.
 */
record ChargedTerrainImpact(ServerLevel level, Projectile carrier, Vec3 point, Vec3 velocity,
                           BlockContact blockContact, double impactSpeed) {
    private record BlockContact(BlockHitResult hit, Block block, BlockEntity blockEntity, VoxelShape shape) {
        static BlockContact capture(ServerLevel level, Projectile carrier, BlockHitResult hit) {
            var pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            return new BlockContact(hit, state.getBlock(), state.hasBlockEntity() ? level.getBlockEntity(pos) : null,
                    state.getCollisionShape(level, pos, CollisionContext.of(carrier)));
        }

        BlockState currentState(ServerLevel level, Projectile carrier) {
            var pos = hit.getBlockPos();
            if (!level.hasChunkAt(pos)) return null;
            var state = level.getBlockState(pos);
            if (state.getBlock() != block) return null;
            if ((state.hasBlockEntity() ? level.getBlockEntity(pos) : null) != blockEntity) return null;

            var currentShape = state.getCollisionShape(level, pos, CollisionContext.of(carrier));
            if (currentShape == shape) return state; // Includes normal target power changes.
            // Compare solid volume on both sides of the native contact, in block-local coordinates.
            // Changes elsewhere on e.g. a slab or fence do not invalidate a face the arrow still touches.
            Vec3 local = hit.getLocation().subtract(pos.getX(), pos.getY(), pos.getZ());
            var patch = Shapes.create(new AABB(local, local).inflate(1.0 / 1024));
            var before = Shapes.joinUnoptimized(shape, patch, BooleanOp.AND);
            var after = Shapes.joinUnoptimized(currentShape, patch, BooleanOp.AND);
            return !before.isEmpty() && !Shapes.joinIsNotEmpty(before, after, BooleanOp.NOT_SAME) ? state : null;
        }
    }

    static ChargedTerrainImpact capture(ServerLevel level, Projectile carrier, HitResult hit) {
        Vec3 velocity = carrier.getDeltaMovement();
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block) {
            double speed = MomentumCollision.normalBudget(carrier, velocity, block.getDirection().getAxis());
            return new ChargedTerrainImpact(level, carrier, hit.getLocation(), velocity,
                    BlockContact.capture(level, carrier, block), speed);
        }
        if (!(hit instanceof EntityHitResult)) return null;
        // An entity has no block face: use only the portion of the incoming motion paid for.
        double speed = new Vec3(MomentumCollision.normalBudget(carrier, velocity, Direction.Axis.X),
                MomentumCollision.normalBudget(carrier, velocity, Direction.Axis.Y),
                MomentumCollision.normalBudget(carrier, velocity, Direction.Axis.Z)).length();
        return new ChargedTerrainImpact(level, carrier, hit.getLocation(), velocity, null, speed);
    }

    void resolve(ServerPlayer caster, int strength, double fraction, boolean strong, double minimumDamage,
                 SoundEvent explosionSound) {
        BlockHitResult blockHit = blockContact == null ? null : blockContact.hit();
        double materialFactor = 1;
        if (blockContact != null) {
            var state = blockContact.currentState(level, carrier);
            if (state == null) return;
            materialFactor = MomentumTerrain.materialFactor(state);
        }
        var crater = ChargedImpactCrater.forImpact(strength, strong, Mth.clamp(fraction, 0, 1), materialFactor);
        if (blockContact != null) {
            crater.damageSurface(level, caster, carrier, blockHit, minimumDamage * materialFactor * materialFactor);
            // A synchronous damage listener may replace the block before terrain destruction.
            if (blockContact.currentState(level, carrier) == null) return;
        }

        Vec3 direction = velocity.normalize();
        if (direction.lengthSqr() < .5 && blockHit != null) {
            Direction inward = blockHit.getDirection().getOpposite();
            direction = new Vec3(inward.getStepX(), inward.getStepY(), inward.getStepZ());
        }
        var loss = crater.carve(level, caster, carrier, point, direction, blockHit, impactSpeed);
        if (blockHit != null && loss.cost() > 0) resumeArrowAtClearedFace(blockHit, loss);

        double radius = crater.radius();
        double charge = Mth.clamp(fraction * materialFactor, 0, 1);
        boolean heavy = charge >= .8 && strength >= 3;
        level.sendParticles(heavy ? ParticleTypes.EXPLOSION_EMITTER : ParticleTypes.CLOUD,
                point.x, point.y, point.z, heavy ? 1 : 8, .15 + radius * .3, .15 + radius * .3, .15 + radius * .3, .04);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, point.x, point.y, point.z, 8 + (int)(charge * 20),
                .3 + radius * .4, .3 + radius * .4, .3 + radius * .4, .15);
        level.playSound(null, point.x, point.y, point.z, heavy ? explosionSound : SoundEvents.TRIDENT_HIT_GROUND,
                SoundSource.PLAYERS, (float)(.6 + charge * 1.4), (float)(1.2 - charge * .4));
    }

    private void resumeArrowAtClearedFace(BlockHitResult blockHit, ChargedImpactCrater.Loss loss) {
        if (!(carrier instanceof ArrowFlightAccess flight) || !carrier.isAlive()
                || !flight.conceptpowers$canResumeFlight() || carrier.level() != level
                || velocity.lengthSqr() < 1e-8 || carrier.position().distanceToSqr(point) > .01) return;
        var block = blockHit.getBlockPos();
        if (MomentumTerrain.hasProjectileSurface(level, block, level.getBlockState(block), CollisionContext.of(carrier))) return;

        var axis = blockHit.getDirection().getAxis();
        Vec3 damped = MomentumCollision.dampMotion(carrier, axis, velocity, loss.materialFactor());
        Vec3 remaining = MomentumCollision.afterPenetration(carrier, damped, axis, loss.cost());
        flight.conceptpowers$setEmbedded(false);
        carrier.setPos(point);
        MomentumService.setMotion(carrier, remaining);
        var motion = MomentumService.data(carrier);
        motion.remove("landedX");
        motion.remove("landedY");
        motion.remove("landedZ");
        motion.putBoolean("syncArrowFlight", true);
    }
}
