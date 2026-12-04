package dev.conceptpowers;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Block resistance, material response and protected terrain changes shared by momentum impacts. */
final class MomentumTerrain {
    private MomentumTerrain() {}

    static boolean tryBreak(ServerLevel level, ServerPlayer caster, Entity impact, BlockPos pos, BlockState expected) {
        return impact.level() == level && RootServices.canBreak(level, caster, pos, expected)
            && impact.level() == level && level.destroyBlock(pos, true, impact);
    }

    static boolean hasProjectileSurface(ServerLevel level, BlockPos pos, BlockState state, CollisionContext context) {
        return !state.getCollisionShape(level, pos, context).isEmpty();
    }

    /** Both a flight-line hit and each connected crater cell use paid speed in blocks/second. */
    static double tryBreakProjectile(ServerLevel level, ServerPlayer caster, Projectile arrow, BlockPos pos,
                                     BlockState state, double effectiveSpeed) {
        return tryBreakProjectile(level, caster, arrow, pos, state, effectiveSpeed, null);
    }

    static double tryBreakProjectile(ServerLevel level, ServerPlayer caster, Projectile arrow, BlockPos pos,
                                     BlockState state, double effectiveSpeed, Set<BlockPos> denied) {
        if (!Double.isFinite(effectiveSpeed) || !level.hasChunkAt(pos) || state.is(BlockTags.WOOL)
                || !hasProjectileSurface(level, pos, state, CollisionContext.of(arrow))) return Double.POSITIVE_INFINITY;
        MomentumResistance resistance = resistance(state, level, pos);
        if (effectiveSpeed + MomentumService.EPS < resistance.breakSpeed()) return Double.POSITIVE_INFINITY;
        if (tryBreak(level, caster, arrow, pos, state)) return resistance.speedLoss();
        if (denied != null) denied.add(pos.immutable());
        return Double.POSITIVE_INFINITY;
    }

    static MomentumResistance resistance(BlockState state, ServerLevel level, BlockPos pos) {
        if (state.is(Blocks.BARRIER) || state.is(Blocks.STRUCTURE_VOID)) return MomentumResistance.UNBREAKABLE;
        return MomentumResistance.forHardness(state.getDestroySpeed(level, pos));
    }

    static double materialFactor(BlockState state) {
        if (state.is(BlockTags.LEAVES)) return .8;
        return state.is(Blocks.HAY_BLOCK) ? .5 : 1;
    }
}
