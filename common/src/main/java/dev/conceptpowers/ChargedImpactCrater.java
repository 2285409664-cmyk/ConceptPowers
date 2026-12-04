package dev.conceptpowers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** A widening entrance followed by narrower penetration along the actual incoming velocity. */
record ChargedImpactCrater(double radius, double mouthDepth, double boreRadius, double boreDepth,
                           int mouthBudget, int boreBudget) {
    private static final double FULL_WIDTH_AT = .75;
    private record Cell(BlockPos pos, double axial, double radialSquared) {}
    private record Front(Cell cell, double speed) {}
    record Loss(double materialFactor, double cost) {
        static final Loss NONE = new Loss(1, 0);
        double remaining(double incoming) { return Math.max(0, incoming * materialFactor - cost); }
        Loss followedBy(Loss next) {
            return new Loss(materialFactor * next.materialFactor, cost * next.materialFactor + next.cost);
        }
    }

    static ChargedImpactCrater forCharge(int strength, boolean strong, double charge) {
        double width = Math.min(1, charge / FULL_WIDTH_AT);
        double penetration = Mth.clamp((charge - FULL_WIDTH_AT) / (1 - FULL_WIDTH_AT), 0, 1);
        double radius = Mth.clamp(Balance.CHARGE_SHATTER_RADIUS[strength] * (strong ? 1 : .65), 0, 6) * width;
        double mouthDepth = Math.max(.75, radius * .75);
        double boreRadius = Math.min(radius, Math.max(.88, radius * .38));
        double boreDepth = mouthDepth + Math.max(2, radius * 1.25) * penetration;
        int total = Mth.clamp((int) (Balance.CHARGE_SHATTER_BUDGET[strength] * (strong ? 1 : .5)), 0, 512);
        int entranceLimit = (int) Math.ceil(total * .65);
        return new ChargedImpactCrater(radius, mouthDepth, boreRadius, boreDepth,
            (int) (entranceLimit * width * width), (int) Math.ceil((total - entranceLimit) * penetration));
    }

    static ChargedImpactCrater forImpact(int strength, boolean strong, double fraction, double materialFactor) {
        var crater = forCharge(strength, strong, fraction * materialFactor);
        // A buffered impact already owns the native hit. Soft material can shrink its
        // extra volume to zero, but the contact block still gets the normal penetration test.
        if (materialFactor == 1 || crater.mouthBudget > 0 || crater.radius <= 0
                || forCharge(strength, strong, fraction).mouthBudget == 0) return crater;
        return new ChargedImpactCrater(crater.radius, crater.mouthDepth, crater.boreRadius, crater.boreDepth, 1, crater.boreBudget);
    }

    /** Damp both actual and paid speed independently, charging only blocks on the arrow line. */
    Loss carve(ServerLevel level, ServerPlayer caster, Projectile arrow, Vec3 origin, Vec3 direction,
               BlockHitResult blockHit, double impactSpeed) {
        if (mouthBudget == 0 || radius <= 0 || direction.lengthSqr() < .5
                || !Double.isFinite(impactSpeed) || impactSpeed + MomentumService.EPS < MomentumResistance.MIN_BREAK_SPEED) return Loss.NONE;
        BlockPos seed = blockHit == null ? nearestTerrain(level, arrow, origin, direction) : blockHit.getBlockPos();
        if (seed == null) return Loss.NONE;
        // Once the crater is carved the original collision shapes are gone.
        List<BlockPos> line = blockHit == null ? List.of() : flightLine(level, arrow, seed, origin, direction);
        Map<BlockPos, Loss> removed = new HashMap<>();
        Set<BlockPos> denied = new HashSet<>();
        carveStage(level, caster, arrow, origin, direction, seed, impactSpeed, false, mouthBudget, removed, denied);
        if (boreBudget > 0 && !removed.isEmpty())
            carveStage(level, caster, arrow, origin, direction, seed, impactSpeed, true, boreBudget, removed, denied);
        Loss combined = Loss.NONE;
        for (BlockPos pos : line) {
            Loss loss = removed.get(pos);
            if (loss == null) break;
            combined = combined.followedBy(loss);
        }
        return combined;
    }

    private List<BlockPos> flightLine(ServerLevel level, Projectile arrow, BlockPos seed, Vec3 origin, Vec3 direction) {
        List<BlockPos> line = new ArrayList<>();
        line.add(seed); // Native hit is authoritative, including a grazing contact.
        Vec3 from = origin.add(direction.scale(.0001));
        Vec3 to = origin.add(direction.scale(boreDepth + 2));
        var context = CollisionContext.of(arrow);
        BlockGetter.traverseBlocks(from, to, line, (path, pos) -> {
            if (!level.hasChunkAt(pos)) return Boolean.TRUE;
            if (!pos.equals(seed) && level.getBlockState(pos).getCollisionShape(level, pos, context)
                    .clip(from, to, pos) != null) path.add(pos.immutable());
            return null;
        }, path -> Boolean.FALSE);
        return line;
    }

    // An entity hit has no contact block. Its terrain effect starts at the nearest surface
    // in the entrance volume. A block hit always starts at the exact block in the native hit.
    private BlockPos nearestTerrain(ServerLevel level, Projectile arrow, Vec3 origin, Vec3 direction) {
        BlockPos base = BlockPos.containing(origin), nearest = null;
        int extent = Mth.ceil(radius + 1);
        double shortest = Double.POSITIVE_INFINITY;
        var context = CollisionContext.of(arrow);
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-extent,-extent,-extent), base.offset(extent,extent,extent))) {
            if (!level.hasChunkAt(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            Cell candidate = project(pos, origin, direction);
            double distance = candidate.radialSquared + candidate.axial * candidate.axial;
            // A protected or resistant surface still blocks the impact. Only ignore cells
            // the projectile cannot physically hit, such as water or short grass.
            if (distance < shortest && contains(candidate, false)
                    && MomentumTerrain.hasProjectileSurface(level, pos, state, context)) {
                nearest = pos.immutable();
                shortest = distance;
            }
        }
        return nearest;
    }

    private static Cell project(BlockPos pos, Vec3 origin, Vec3 direction) {
        Vec3 offset = Vec3.atCenterOf(pos).subtract(origin);
        double axial = offset.dot(direction);
        return new Cell(pos, axial, Math.max(0, offset.lengthSqr() - axial * axial));
    }

    private boolean contains(Cell cell, boolean bore) {
        // Half a voxel of tolerance admits the near face of obliquely struck terrain.
        if (cell.axial < -.5) return false;
        if (bore) return cell.axial <= boreDepth && cell.radialSquared <= boreRadius * boreRadius;
        double depth = Math.max(0, cell.axial) / mouthDepth;
        return depth * depth + cell.radialSquared / (radius * radius) <= 1;
    }

    private void carveStage(ServerLevel level, ServerPlayer caster, Projectile arrow, Vec3 origin, Vec3 direction,
                            BlockPos seed, double impactSpeed, boolean bore, int budget, Map<BlockPos, Loss> removed,
                            Set<BlockPos> denied) {
        Set<BlockPos> visited = new HashSet<>();
        // The strongest incoming path reaches a cell first. Costs never increase speed.
        PriorityQueue<Front> frontier = new PriorityQueue<>(Comparator.comparingDouble(Front::speed).reversed()
            .thenComparingDouble(f -> f.cell.axial).thenComparingDouble(f -> f.cell.radialSquared)
            .thenComparingLong(f -> f.cell.pos.asLong()));
        frontier.add(new Front(project(seed, origin, direction), impactSpeed));
        int broken = 0;
        while (broken < budget && !frontier.isEmpty()) {
            Front front = frontier.remove();
            BlockPos pos = front.cell.pos;
            if (!visited.add(pos) || denied.contains(pos) || !level.hasChunkAt(pos)) continue;
            Loss loss = removed.get(pos);
            if (loss == null) {
                BlockState state = level.getBlockState(pos);
                double factor = MomentumTerrain.materialFactor(state);
                double cost = MomentumTerrain.tryBreakProjectile(level, caster, arrow, pos, state, front.speed * factor, denied);
                if (!Double.isFinite(cost)) continue;
                if ((removed.size() & 7) == 0) level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state),
                    pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5, 5, .4, .4, .4, .12);
                loss = new Loss(factor, cost);
                removed.put(pos, loss);
                broken++;
            }
            // Replaying an entrance cell in the deeper stage charges its original material
            // along this path without destroying it again or charging another path for it.
            double remaining = loss.remaining(front.speed);
            if (remaining + MomentumService.EPS < MomentumResistance.MIN_BREAK_SPEED) continue;
            for (Direction face : Direction.values()) {
                BlockPos neighbor = pos.relative(face);
                if (visited.contains(neighbor)) continue;
                Cell cell = project(neighbor, origin, direction);
                if (contains(cell, bore)) frontier.add(new Front(cell, remaining));
            }
        }
    }

    void damageSurface(ServerLevel level, ServerPlayer caster, Projectile carrier, BlockHitResult hit, double minimumDamage) {
        ChargedSurfaceDamage.apply(radius, level, caster, carrier, hit, minimumDamage);
    }
}
