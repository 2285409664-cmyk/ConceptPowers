package dev.conceptpowers;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;

/** Local propagation from the blocks a propelled body actually broke in one sweep. */
final class MomentumImpactSpread {
    private static final double BLOCK_TRANSFER = .20;
    private static final double DAMAGE_TRANSFER = .15;
    private static final double MIN_DAMAGE = 1;
    private static final int MAX_STEPS = 8;
    private static final int MAX_CELLS = 4096;

    record Contact(BlockPos pos, double speed, double damage) {}

    // Retain each recipient's native fly-into-wall immunities without consuming the
    // recipient's own pending collision in MomentumService.onIncomingDamage.
    static final class Damage extends DamageSource {
        private Damage(Entity body, ServerPlayer caster) {
            super(body.damageSources().flyIntoWall().typeHolder(), body, caster);
        }
    }

    private record Hit(Entity hitPart, double amount) {}

    private record Wave(double speed, double damage) {
        Wave outward() { return new Wave(speed * BLOCK_TRANSFER, damage * DAMAGE_TRANSFER); }
        boolean reachesCell() { return speed + 1e-6 >= MomentumResistance.MIN_BREAK_SPEED || damage >= MIN_DAMAGE; }
        boolean covers(Wave other) { return speed >= other.speed && damage >= other.damage; }
        Wave strongest(Wave other) { return new Wave(Math.max(speed, other.speed), Math.max(damage, other.damage)); }
    }

    static void apply(Entity body, ServerPlayer caster, List<Contact> contacts, int remainingBreaks) {
        if (!(body.level() instanceof ServerLevel level) || caster == null || caster.level() != level) return;
        Map<BlockPos, Wave> frontier = new LinkedHashMap<>();
        Map<Entity, Hit> victims = new LinkedHashMap<>();
        for (Contact contact : contacts) {
            Wave origin = new Wave(contact.speed(), contact.damage());
            if (!origin.outward().reachesCell()) continue;
            frontier.merge(contact.pos(), origin, Wave::strongest);
            // A bystander's bounding box can overlap the block just broken.
            collectHits(level, body, contact.pos(), origin.damage() * DAMAGE_TRANSFER, victims);
        }
        if (frontier.isEmpty()) return;
        Map<BlockPos, Wave> reached = new LinkedHashMap<>(frontier);
        Set<BlockPos> denied = new HashSet<>();
        for (int step = 1; step <= MAX_STEPS && !frontier.isEmpty(); step++) {
            Map<BlockPos, Wave> neighbors = new LinkedHashMap<>();
            for (var origin : frontier.entrySet()) {
                Wave outward = origin.getValue().outward();
                if (!outward.reachesCell()) continue;
                for (Direction direction : Direction.values()) {
                    BlockPos pos = origin.getKey().relative(direction);
                    Wave previous = reached.get(pos);
                    if (denied.contains(pos) || previous != null && previous.covers(outward)) continue;
                    if (neighbors.size() < MAX_CELLS || neighbors.containsKey(pos)) {
                        neighbors.merge(pos, outward, Wave::strongest);
                    }
                }
            }
            frontier.clear();
            for (var entry : neighbors.entrySet()) {
                BlockPos pos = entry.getKey();
                if ((!reached.containsKey(pos) && reached.size() >= MAX_CELLS) || !level.hasChunkAt(pos)) continue;
                Wave wave = entry.getValue();
                BlockState state = level.getBlockState(pos);
                if (!state.getCollisionShape(level, pos).isEmpty()) {
                    double speed = wave.speed() * MomentumTerrain.materialFactor(state);
                    if (remainingBreaks == 0 || state.is(BlockTags.WOOL)
                            || speed + 1e-6 < MomentumTerrain.resistance(state, level, pos).breakSpeed()) continue;
                    if (!MomentumTerrain.tryBreak(level, caster, body, pos, state)) {
                        denied.add(pos);
                        continue;
                    }
                    remainingBreaks--;
                    wave = new Wave(speed, wave.damage());
                }
                // A side block's fracture only lets the attenuated wave pass. It
                // never becomes an additional full-strength origin or pays damage twice.
                reached.merge(pos, wave, Wave::strongest);
                frontier.put(pos, wave);
                collectHits(level, body, pos, wave.damage(), victims);
            }
        }
        if (victims.isEmpty()) return;
        Damage source = new Damage(body, caster);
        for (var entry : victims.entrySet()) {
            Hit hit = entry.getValue();
            if (entry.getKey() instanceof ServerPlayer player
                    && (player.isCreative() || !CombatPermissions.canAffectPlayer(caster, player))) continue;
            if (entry.getKey().isAlive() && hit.hitPart().isAlive()) {
                hit.hitPart().hurtServer(level, source, (float) hit.amount());
            }
        }
    }

    private static void collectHits(ServerLevel level, Entity body, BlockPos pos,
                                    double amount, Map<Entity, Hit> victims) {
        if (amount < MIN_DAMAGE) return;
        for (Entity entity : level.getEntities(body, new AABB(pos), e -> e.isAlive() && !e.isSpectator()
                && (e instanceof LivingEntity || MultipartTargets.activePart(e)))) {
            Entity root = MultipartTargets.root(entity);
            if (!(root instanceof LivingEntity) || !root.isAlive() || root.isSpectator() || root == body) continue;
            Hit previous = victims.get(root);
            if (previous == null || amount > previous.amount() || amount == previous.amount()
                    && entity instanceof PartEntity<?> && previous.hitPart() == root) {
                victims.put(root, new Hit(entity, amount));
            }
        }
    }
}
