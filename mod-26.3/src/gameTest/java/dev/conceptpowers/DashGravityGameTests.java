package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class DashGravityGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "dash_gravity_tiers"), DashGravityGameTests::finalGravityTicksAtAllFiveStrengths);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "dash_effective_gravity"), DashGravityGameTests::finalDashScalesEffectiveGravity);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "dash_interrupt_gravity"), DashGravityGameTests::newImpulseRestartsOrEndsDashGravity);
        });
    }

    public static void finalGravityTicksAtAllFiveStrengths(GameTestHelper test) {
        int[] firstReducedTick = {5, 5, 6, 7, 7};
        for (int strength = 0; strength < 5; strength++) {
            FakePlayer player = dash(test, strength);
            int duration = 6 + strength;
            for (int tick = 1; tick <= duration + 1; tick++) {
                boolean coasting = tick <= duration;
                double gravity = coasting && tick >= firstReducedTick[strength] ? .06 : .08;
                travelTick(test, player, gravity, coasting);
            }
            player.discard();
        }
        test.succeed();
    }

    public static void finalDashScalesEffectiveGravity(GameTestHelper test) {
        FakePlayer low = dash(test, 0);
        low.getAttribute(Attributes.GRAVITY).setBaseValue(.04);
        FakePlayer slowFalling = dash(test, 0);
        slowFalling.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 100));
        FakePlayer weightless = dash(test, 0);
        weightless.setNoGravity(true);
        for (int tick = 1; tick <= 7; tick++) {
            double factor = tick == 5 || tick == 6 ? .75 : 1;
            travelTick(test, low, .04 * factor, tick <= 6);
            travelTick(test, slowFalling, .01 * factor, tick <= 6);
            travelTick(test, weightless, 0, tick <= 6);
        }
        low.discard();
        slowFalling.discard();
        weightless.discard();
        test.succeed();
    }

    public static void newImpulseRestartsOrEndsDashGravity(GameTestHelper test) {
        FakePlayer repeated = dash(test, 0);
        FakePlayer light = dash(test, 0);
        FakePlayer restored = dash(test, 0);
        for (int i = 1; i <= 11; i++) {
            int tick = i;
            test.runAfterDelay(tick, () -> {
                travelTick(test, repeated, tick == 5 || tick == 10 ? .06 : .08, tick <= 10);
                travelTick(test, light, tick == 5 ? .06 : .08, tick <= 7);
                travelTick(test, restored, tick == 5 ? .06 : .08, tick <= 5);
                if (tick == 5) {
                    RootServices.action(repeated, Net.CAST_ON, 0);
                    RootServices.action(light, Net.MODE, 0);
                    RootServices.action(light, Net.CAST_ON, 0);
                    RootServices.action(light, Net.LIGHT_MOVE, 1);
                    MomentumService.clearMotionEffects(restored);
                    test.assertTrue(MomentumService.remainingInertia(repeated) == 6 && MomentumService.remainingInertia(light) == 2,
                        "The second self dash and the replacement light push must actually start");
                }
                if (tick == 10) {
                    RootServices.action(repeated, Net.SECONDARY, 0);
                    test.assertTrue(MomentumService.remainingInertia(repeated) == 0, "Emergency braking must interrupt the dash");
                }
                if (tick == 11) {
                    repeated.discard();
                    light.discard();
                    restored.discard();
                    test.succeed();
                }
            });
        }
    }

    private static FakePlayer dash(GameTestHelper test, int strength) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "DashGravity"));
        player.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 40, 1))));
        RootServices.action(player, Net.CHOOSE, Power.MOMENTUM.ordinal());
        State state = State.of(player);
        state.tag().putLong("xp", Balance.XP[4]);
        state.tag().putDouble("energy", 1000);
        state.tag().putInt("strength", strength);
        RootServices.action(player, Net.CAST_ON, 0);
        test.assertTrue(MomentumService.remainingInertia(player) == 6 + strength, "A paid self dash must start");
        return player;
    }

    // Start every sample at the same downward velocity so a fixed upwards impulse, an early
    // reset, a change to horizontal motion, or applying the factor twice is visible.
    static void travelTick(GameTestHelper test, ServerPlayer player, double expectedGravity, boolean coasting) {
        Vec3 initial = new Vec3(.125, -.2, 0);
        player.setDeltaMovement(initial);
        player.setKnownMovement(initial);
        NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
        player.travel(Vec3.ZERO);
        NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(player));
        Vec3 expected = new Vec3(initial.x * (coasting ? 1 : .91F), (initial.y - expectedGravity) * (coasting ? 1 : .98F), 0);
        test.assertTrue(player.getDeltaMovement().distanceToSqr(expected) < 1.0e-12,
            "Travel should finish with velocity " + expected + " for gravity " + expectedGravity + ", got " + player.getDeltaMovement());
    }
}
