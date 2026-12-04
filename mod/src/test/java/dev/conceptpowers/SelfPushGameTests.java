package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the same server actions used by the client, with native target selection and collision support. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class SelfPushGameTests {
    private SelfPushGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void horizontalPushWaitsForOneValidMovementAndNormalizesDiagonals(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 120)) {
            p.ground();
            double energy = p.energy();
            p.action(Net.CAST_ON, 0);
            p.velocity(Vec3.ZERO, "R must prepare a shallow self push without moving");
            p.closeTo(p.energy(), energy, "waiting for a movement key must be free");
            p.action(Net.CAST_OFF, 0);
            p.action(Net.LIGHT_MOVE, 16);
            p.action(Net.LIGHT_MOVE, 3);
            p.velocity(Vec3.ZERO, "invalid bits and opposite directions must not trigger a push");
            p.player.setYRot(90);
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(new Vec3(-p.delta(), 0, 0), "the next direction uses current yaw, even after R release");
            p.closeTo(p.energy(), energy - Balance.LIGHT_COST[0], "one valid direction pays exactly once");
            p.action(Net.LIGHT_MOVE, 4);
            p.velocity(new Vec3(-p.delta(), 0, 0), "a repeated direction packet cannot spend the same preparation twice");
            p.closeTo(p.energy(), energy - Balance.LIGHT_COST[0], "a duplicate packet must not charge again");

            p.resetMotion();
            p.player.setYRot(0);
            p.push(1 | 4);
            double diagonal = p.delta() / Math.sqrt(2);
            p.velocity(new Vec3(diagonal, 0, diagonal), "W+A must produce a normalized diagonal");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void seventyDegreeBoundarySeparatesMovementFromImmediateAim(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 140)) {
            p.ground();
            for (float pitch : new float[]{70, -70}) {
                p.resetMotion();
                p.player.setXRot(pitch);
                p.action(Net.CAST_ON, 0);
                p.velocity(Vec3.ZERO, "exactly seventy degrees must still wait for movement");
                p.action(Net.LIGHT_MOVE, 1);
                p.velocity(new Vec3(0, 0, p.delta()), "a shallow directional push must be horizontal at either pitch boundary");
            }
            for (float pitch : new float[]{70.1f, -70.1f}) {
                p.resetMotion();
                p.player.setXRot(pitch);
                Vec3 expected = p.player.getLookAngle().normalize().scale(p.delta());
                p.action(Net.CAST_ON, 0);
                p.velocity(expected, "steep upward and downward aim must push immediately along the crosshair");
                double energy = p.energy();
                p.action(Net.LIGHT_MOVE, 4);
                p.velocity(expected, "an aimed push must not also leave a pending horizontal push");
                p.closeTo(p.energy(), energy, "an aimed push cannot charge a second time from a later key");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void failedPushesPreserveTheAirUseAndSuccessfulPushConsumesIt(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 160)) {
            p.air();
            p.state().putDouble("energy", 0);
            p.push(1);
            p.velocity(Vec3.ZERO, "insufficient energy must prevent movement");
            p.state().putDouble("energy", 100);
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "a failed valid trigger must require a new R preparation");

            p.action(Net.CAST_ON, 0);
            p.state().putLong("lastImpulse", State.now(p.player));
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "cooldown must be checked again when movement actually triggers");
            p.resetMotion();
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "a cooldown failure must also consume its pending movement request");

            p.resetMotion();
            Vec3 capped = new Vec3(0, 0, Balance.LIGHT_CAP[0] / 20);
            p.player.setDeltaMovement(capped);
            p.player.setKnownMovement(capped);
            p.push(1);
            p.closeTo(p.energy(), 100, "a push with no remaining speed gain must not charge");
            p.resetMotion();
            p.push(1);
            p.velocity(new Vec3(0, 0, p.delta()), "resource and speed failures must leave the first air use available");
            p.closeTo(p.energy(), 100 - Balance.LIGHT_COST[0], "only the successful air push costs energy");

            p.resetMotion();
            p.player.setXRot(-85);
            p.action(Net.CAST_ON, 0);
            p.velocity(Vec3.ZERO, "steep aim must obey the same exhausted air quota");
            p.closeTo(p.energy(), 100 - Balance.LIGHT_COST[0], "exhausted air use must not charge");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void earnedTierSetsAirQuotaEvenWhenCastingAtLowerStrength(GameTestHelper helper) {
        for (int tier = 0; tier < 5; tier++) {
            try (Probe p = new Probe(helper, 180)) {
                p.state().putLong("xp", Balance.XP[tier]);
                p.state().putInt("strength", 0);
                p.air();
                int allowed = tier < 3 ? 1 : 3;
                for (int use = 0; use < allowed; use++) {
                    p.resetMotion();
                    p.push(1);
                    p.velocity(new Vec3(0, 0, p.delta()), "earned tier " + (tier + 1) + " must permit air use " + (use + 1));
                }
                double remainingEnergy = p.energy();
                p.resetMotion();
                p.push(1);
                p.velocity(Vec3.ZERO, "earned tier " + (tier + 1) + " must reject an extra air use");
                p.closeTo(remainingEnergy, 100 - allowed * Balance.LIGHT_COST[0], "lower casting strength still pays its own light cost");
                p.closeTo(p.energy(), remainingEnergy, "the denied extra use cannot spend energy");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void realLandingAndDeathResetQuotaButAirLifecycleChangesDoNot(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 200)) {
            p.air();
            p.push(1);
            p.resetMotion();
            p.player.setOnGround(true);
            MomentumService.tick(p.player);
            p.player.setOnGround(false);
            p.push(1);
            p.velocity(Vec3.ZERO, "a claimed onGround flag without a supporting block cannot refill the air quota");

            p.ground();
            MomentumService.tick(p.player);
            p.air();
            p.resetMotion();
            p.push(1);
            p.velocity(new Vec3(0, 0, p.delta()), "a real stone-supported landing must replenish the air quota");
            p.resetMotion();
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p.player));
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(p.player));
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerChangedDimensionEvent(p.player, Level.OVERWORLD, Level.NETHER));
            p.push(1);
            p.velocity(Vec3.ZERO, "logout, login and dimension events while airborne must not refill the saved quota");

            try (Probe returned = new Probe(helper, 220)) {
                NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(returned.player, p.player, false));
                returned.air();
                returned.resetMotion();
                returned.push(1);
                returned.velocity(Vec3.ZERO, "a nondeath player replacement must retain the spent air quota");
            }
            try (Probe reborn = new Probe(helper, 220)) {
                NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(reborn.player, p.player, true));
                reborn.air();
                reborn.resetMotion();
                reborn.push(1);
                reborn.velocity(new Vec3(0, 0, reborn.delta()), "a death clone must start with a fresh air quota after state copying");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void modeChangesCancelWaitingButContactStrongAndProjectileRoutesRemainImmediate(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 240)) {
            p.air();
            p.action(Net.CAST_ON, 0);
            p.action(Net.MODE, 1);
            p.action(Net.MODE, 0);
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "switching modes must discard a pending direction");
            p.action(Net.CAST_ON, 0);
            p.action(Net.ROUTE, 1);
            p.action(Net.ROUTE, 0);
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "switching targets must discard a pending direction");
            p.action(Net.CAST_ON, 0);
            p.action(Net.LIGHT_CANCEL, 0);
            p.action(Net.LIGHT_MOVE, 1);
            p.velocity(Vec3.ZERO, "explicit cancellation must discard a pending direction");
            p.push(1);
            p.resetMotion();

            Pig pig = new Pig(EntityType.PIG, p.level);
            pig.setNoAi(true);
            pig.setNoGravity(true);
            pig.setPos(p.player.getEyePosition().add(0, -.4, 2));
            p.add(pig);
            p.action(Net.ROUTE, 1);
            p.action(Net.CAST_ON, 0);
            p.vector(pig.getDeltaMovement(), new Vec3(0, 0, p.delta()),
                "contacted creatures must receive immediate aim-based light push after the caster exhausts air use");
            pig.discard();

            p.resetMotion();
            p.action(Net.ROUTE, 0);
            p.action(Net.MODE, 1);
            p.player.setXRot(-40);
            Vec3 strong = p.player.getLookAngle().normalize().scale(Balance.STRONG_DELTA[0] / 20);
            p.action(Net.CAST_ON, 0);
            p.velocity(strong, "strong self impulse must remain immediate and unrestricted by the light quota");

            p.resetMotion();
            p.player.setXRot(0);
            p.action(Net.MODE, 0);
            p.action(Net.ROUTE, 2);
            Arrow arrow = new Arrow(EntityType.ARROW, p.level);
            arrow.setOwner(p.player);
            arrow.setNoGravity(true);
            arrow.setPos(p.player.getEyePosition().add(0, 0, 2));
            p.add(arrow);
            p.state().putUUID("lastProjectile", arrow.getUUID());
            p.action(Net.CAST_ON, 0);
            p.vector(arrow.getDeltaMovement(), new Vec3(0, 0, p.delta()),
                "an owned projectile must still receive immediate light impulse after the caster exhausts air use");
        }
        helper.succeed();
    }

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final ServerPlayer player;
        private final Vec3 feet;
        private final Map<BlockPos, BlockState> replaced = new HashMap<>();
        private final List<Entity> entities = new ArrayList<>();

        private Probe(GameTestHelper helper, int height) {
            this.helper = helper;
            level = helper.getLevel();
            feet = helper.absoluteVec(new Vec3(3.5, height, 3.5));
            player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "self-push-test"));
            player.setNoGravity(true);
            player.setPos(feet);
            player.setYRot(0);
            player.setXRot(0);
            state().putInt("power", Power.MOMENTUM.ordinal());
            state().putInt("mode", 0);
            state().putInt("route", 0);
            state().putInt("strength", 0);
            state().putLong("xp", 0);
            state().putDouble("energy", 100);
            air();
            resetMotion();
        }

        private CompoundTag state() { return State.of(player).tag(); }
        private double energy() { return State.of(player).energy(); }
        private double delta() { return Balance.LIGHT_DELTA[0] / 20; }
        private void action(int action, int value) { RootServices.action(player, action, value); }
        private void push(int movement) {
            action(Net.CAST_ON, 0);
            action(Net.LIGHT_MOVE, movement);
        }
        private void resetMotion() {
            state().remove("lastImpulse");
            player.setDeltaMovement(Vec3.ZERO);
            player.setKnownMovement(Vec3.ZERO);
        }
        private void air() {
            player.setPos(feet.add(0, 3, 0));
            player.setOnGround(false);
        }
        private void ground() {
            BlockPos support = BlockPos.containing(feet).below();
            replaced.putIfAbsent(support, level.getBlockState(support));
            level.setBlock(support, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.setPos(feet);
            player.setOnGround(true);
        }
        private void add(Entity entity) {
            entities.add(entity);
            helper.assertTrue(level.addFreshEntity(entity), "the contacted target must enter the real entity index");
        }
        private void velocity(Vec3 expected, String message) {
            vector(player.getDeltaMovement(), expected, message);
            vector(player.getKnownMovement(), expected, message + " (server movement)");
        }
        private void vector(Vec3 actual, Vec3 expected, String message) {
            helper.assertTrue(actual.distanceToSqr(expected) < 1e-10,
                message + "; actual=" + actual + ", expected=" + expected);
        }
        private void closeTo(double actual, double expected, String message) {
            helper.assertTrue(Math.abs(actual - expected) < 1e-7,
                message + "; actual=" + actual + ", expected=" + expected);
        }
        @Override public void close() {
            action(Net.LIGHT_CANCEL, 0);
            entities.forEach(Entity::discard);
            replaced.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
            player.discard();
        }
    }
}
