package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class LightStepGameTests {
    private LightStepGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void nativeMoveStepsOntoStoneAndWoolWithoutImpactAtBothSpeedLimits(GameTestHelper helper) {
        for (Block material : new Block[]{Blocks.STONE, Blocks.WHITE_WOOL, Blocks.DIRT}) {
            for (int strength : new int[]{0, 4}) {
                try (Probe p = new Probe(helper, 120)) {
                    p.platform(material);
                    p.state().putLong("xp", Balance.XP[strength]);
                    p.state().putInt("strength", strength);
                    p.motion(new Vec3(0, 0, (Balance.LIGHT_CAP[strength] - Balance.LIGHT_DELTA[strength]) / 20));
                    p.light();
                    double speed = Balance.LIGHT_CAP[strength] / 20;
                    p.closeTo(p.player.getDeltaMovement().z, speed, "the paid light push reaches its selected speed cap");
                    Vec3 start = p.player.position();
                    float health = p.player.getHealth();
                    p.move(true);
                    p.closeTo(p.player.getY(), start.y + 1, "native collision must climb a full block");
                    p.closeTo(p.player.getZ(), start.z + speed, "stepping must retain the full horizontal displacement");
                    p.closeTo(p.player.getDeltaMovement().z, speed, "stepping must neither bounce nor cancel horizontal velocity");
                    p.closeTo(p.player.getHealth(), health, "a passable step must not apply wall-impact damage");
                    for (int x = -1; x <= 1; x++) for (int z = 1; z <= 5; z++) {
                        helper.assertTrue(p.level.getBlockState(p.origin.offset(x, 0, z)).is(material),
                            "the step surface must survive, including tier-five speed and wool reflection material");
                    }
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void lowCeilingAndTwoBlockWallStillUseNativeCollision(GameTestHelper helper) {
        for (boolean ceiling : new boolean[]{false, true}) {
            try (Probe p = new Probe(helper, 145)) {
                if (ceiling) {
                    p.platform(Blocks.BEDROCK);
                    for (int x = -1; x <= 1; x++) for (int z = 0; z <= 5; z++)
                        p.block(p.origin.offset(x, 2, z), Blocks.BEDROCK);
                } else {
                    for (int x = -1; x <= 1; x++) for (int y = 0; y <= 1; y++)
                        p.block(p.origin.offset(x, y, 1), Blocks.BEDROCK);
                }
                p.light();
                Vec3 start = p.player.position();
                float health = p.player.getHealth();
                p.move(false);
                p.closeTo(p.player.getY(), start.y, "step assist cannot teleport into a low ceiling or over a two-block wall");
                helper.assertTrue(p.player.getZ() - start.z < .3,
                    "a blocked player must stop at the front face instead of receiving the full push displacement");
                helper.assertTrue(p.level.getBlockState(p.origin.south()).is(Blocks.BEDROCK),
                    "an impassable wall must remain intact");
                helper.assertTrue(p.player.getHealth() < health,
                    "the control wall must genuinely damage this player so safe-step health checks cannot pass through fake-player immunity");
            }
        }
        try (Probe p = new Probe(helper, 145)) {
            // Stone's threshold is 48 blocks/s, above the 44 blocks/s light cap.
            // Dirt can actually break at this speed: this control makes its intact
            // one-block platform in the other test evidence of the bypassed sweep.
            for (int y = 0; y <= 1; y++) p.block(p.origin.offset(0, y, 1), Blocks.DIRT);
            p.state().putLong("xp", Balance.XP[4]);
            p.state().putInt("strength", 4);
            p.motion(new Vec3(0, 0, (Balance.LIGHT_CAP[4] - Balance.LIGHT_DELTA[4]) / 20));
            p.light();
            p.move(false);
            helper.assertTrue(p.level.isEmptyBlock(p.origin.south()),
                "the same tier-five impulse must really break dirt when a two-block wall cannot be stepped over");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void brakingStrongImpulseAndRestorationClearOnlyTheTemporaryAssist(GameTestHelper helper) {
        try (Probe p = new Probe(helper, 170)) {
            p.state().putDouble("energy", 0);
            p.action(Net.CAST_ON, 0);
            p.action(Net.LIGHT_MOVE, 1);
            p.noAssist("an unaffordable push");
            p.state().putDouble("energy", 100);
            AttributeInstance attribute = p.player.getAttribute(Attributes.STEP_HEIGHT);
            double nativeBase = attribute.getBaseValue();
            ResourceLocation modifierId = ResourceLocation.fromNamespaceAndPath("conceptpowers", "test_step_modifier");
            attribute.addTransientModifier(new AttributeModifier(modifierId, .2, AttributeModifier.Operation.ADD_VALUE));
            double nativeModified = attribute.getValue();
            p.light();
            p.closeTo(attribute.getValue(), nativeModified, "light assist must not rewrite the native attribute or its modifier");
            p.closeTo(p.player.maxUpStep(), 1, "a small native modifier must still allow exactly one-block light stepping");
            p.state().remove("lastImpulse");
            p.action(Net.SECONDARY, 0);
            p.noAssist("emergency braking");
            p.closeTo(p.player.maxUpStep(), nativeModified, "braking must reveal the original modified step height");

            p.reset();
            p.light();
            Vec3 staleVelocity = p.player.getDeltaMovement();
            Set<Entity> queuedMotion = p.queuedMotion();
            helper.assertTrue(staleVelocity.lengthSqr() > 0 && queuedMotion.contains(p.player),
                "the fixture must start with a real light push and its queued velocity update");
            // Model a client-reported stop after the earlier motion packet was sent.
            // Remove only this fixture, leaving other concurrently running tests intact.
            queuedMotion.remove(p.player);
            p.player.setKnownMovement(Vec3.ZERO);
            p.state().remove("lastImpulse");
            double energyAtStop = State.of(p.player).energy();
            p.action(Net.SECONDARY, 0);
            p.noAssist("braking after movement has already stopped");
            helper.assertFalse(queuedMotion.contains(p.player),
                "clearing step state must not queue stale deltaMovement as a new full-speed motion update");
            p.closeTo(p.player.getKnownMovement().lengthSqr(), 0, "braking a stopped player must keep accepted movement zero");
            p.closeTo(p.player.getDeltaMovement().distanceToSqr(staleVelocity), 0,
                "the regression fixture must retain the stale velocity that a new motion packet would wrongly replay");
            p.closeTo(State.of(p.player).energy(), energyAtStop, "braking an already stopped player must be free");

            p.reset();
            p.light();
            p.state().remove("lastImpulse");
            p.action(Net.MODE, 1);
            p.action(Net.CAST_ON, 0);
            p.noAssist("a subsequent strong impulse");

            p.reset();
            attribute.setBaseValue(1.4);
            double highNative = attribute.getValue();
            p.light();
            p.closeTo(p.player.maxUpStep(), highNative, "a higher native step height must not be lowered to one block");
            MomentumService.clearMotionEffects(p.player);
            p.noAssist("position-restoration motion cleanup");
            p.closeTo(attribute.getValue(), highNative, "motion cleanup must retain another mod's base value and modifier");
            helper.assertTrue(attribute.getModifier(modifierId) != null, "another modifier must remain registered after cleanup");

            p.reset();
            p.light();
            p.player.setHealth(0);
            p.noAssist("death");
            attribute.removeModifier(modifierId);
            attribute.setBaseValue(nativeBase);
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 35)
    public static void stepAssistExpiresAfterTenWorldTicks(GameTestHelper helper) {
        Probe p = new Probe(helper, 195);
        try {
            p.light();
            helper.assertTrue(MomentumService.remainingLightStep(p.player) == 10,
                "a successful self light push must initially grant ten ticks");
            helper.runAfterDelay(11, () -> {
                try (p) {
                    p.noAssist("natural expiry");
                    p.closeTo(p.player.maxUpStep(), p.player.getAttributeValue(Attributes.STEP_HEIGHT),
                        "expiry must restore the native step-height result without another action");
                }
                helper.succeed();
            });
        } catch (RuntimeException | Error failure) {
            p.close();
            throw failure;
        }
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void anotherPlayersLightPushRemovesRatherThanGrantsStepAssist(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        boolean previousPvp = server.isPvpAllowed();
        server.setPvpAllowed(true);
        try (Probe target = new Probe(helper, 220); Probe caster = new Probe(helper, 230)) {
            target.light();
            target.motion(Vec3.ZERO);
            helper.assertTrue(target.level.addFreshEntity(target.player), "the contacted player must enter the real target index");
            caster.player.setPos(target.player.position().add(0, 0, -2));
            caster.action(Net.ROUTE, 1);
            caster.action(Net.CAST_ON, 0);
            target.closeTo(target.player.getDeltaMovement().z, Balance.LIGHT_DELTA[0] / 20,
                "the second player's real contact action must push the target");
            target.noAssist("a light push received from someone else");
            caster.noAssist("pushing someone else");
        } finally {
            server.setPvpAllowed(previousPvp);
        }
        helper.succeed();
    }

    private static final class HurtablePlayer extends FakePlayer {
        HurtablePlayer(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "light-step-test"));
            try {
                Field spawn = ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
                spawn.setAccessible(true);
                spawn.setInt(this, 0);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }
        @Override public boolean isInvulnerableTo(DamageSource source) { return false; }
        @Override public boolean canHarmPlayer(Player player) { return true; }
    }

    private static final class Probe implements AutoCloseable {
        final GameTestHelper helper;
        final ServerLevel level;
        final BlockPos origin;
        final ServerPlayer player;
        final Map<BlockPos, BlockState> original = new HashMap<>();
        final Map<UUID, ServerPlayer> players;

        @SuppressWarnings("unchecked")
        Probe(GameTestHelper helper, int height) {
            this.helper = helper;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(3, height, 3));
            player = new HurtablePlayer(level);
            // Impact and block-break authorization must resolve a real caster, or a bad
            // high-speed sweep could appear safe merely because permissions fail closed.
            try {
                Field field = PlayerList.class.getDeclaredField("playersByUUID");
                field.setAccessible(true);
                players = (Map<UUID, ServerPlayer>)field.get(level.getServer().getPlayerList());
                players.put(player.getUUID(), player);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 6; z++) for (int y = -1; y <= 3; y++)
                block(origin.offset(x, y, z), y == -1 ? Blocks.STONE : Blocks.AIR);
            player.setNoGravity(true);
            state().putInt("power", Power.MOMENTUM.ordinal());
            state().putLong("xp", 0);
            state().putInt("strength", 0);
            state().putDouble("energy", 100);
            reset();
        }

        CompoundTag state() { return State.of(player).tag(); }
        void action(int action, int value) { RootServices.action(player, action, value); }
        void light() {
            action(Net.CAST_ON, 0);
            action(Net.LIGHT_MOVE, 1);
            helper.assertTrue(MomentumService.remainingLightStep(player) > 0,
                "successful self light push must enable native stepping");
        }
        void reset() {
            state().remove("lastImpulse");
            state().putInt("mode", 0);
            state().putInt("route", 0);
            player.setPos(Vec3.atBottomCenterOf(origin));
            player.setYRot(0);
            player.setXRot(0);
            player.setOnGround(true);
            motion(Vec3.ZERO);
        }
        void motion(Vec3 velocity) {
            player.setDeltaMovement(velocity);
            player.setKnownMovement(velocity);
        }
        void platform(Block material) {
            for (int x = -1; x <= 1; x++) for (int z = 1; z <= 5; z++)
                block(origin.offset(x, 0, z), material);
        }
        void move(boolean expectSafeStep) {
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
            if (expectSafeStep) {
                CompoundTag motion = player.getPersistentData().getCompound("conceptpowers_momentum");
                helper.assertTrue(motion.getDouble("impactDamage") <= 0,
                    "a passable step must never queue wall-impact damage before native movement");
                helper.assertFalse(motion.contains("bounceX"),
                    "a passable wool step must never queue a reflection before native movement");
            }
            player.move(MoverType.SELF, player.getDeltaMovement());
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(player));
        }
        void block(BlockPos pos, Block block) {
            original.putIfAbsent(pos, level.getBlockState(pos));
            level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        void noAssist(String cause) {
            helper.assertTrue(MomentumService.remainingLightStep(player) == 0, cause + " must leave no light step assist");
        }
        @SuppressWarnings("unchecked")
        Set<Entity> queuedMotion() {
            try {
                Field field = MomentumService.class.getDeclaredField("MOTION_CHANGED");
                field.setAccessible(true);
                return (Set<Entity>)field.get(null);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }
        void closeTo(double actual, double expected, String message) {
            helper.assertTrue(Math.abs(actual - expected) < .00001, message + "; actual=" + actual + ", expected=" + expected);
        }
        @Override public void close() {
            MomentumService.cancelSelfLight(player);
            MomentumService.clearMotionEffects(player);
            players.remove(player.getUUID(), player);
            player.discard();
            level.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(Vec3.atCenterOf(origin), 12, 12, 18)).forEach(ItemEntity::discard);
            original.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
        }
    }
}
