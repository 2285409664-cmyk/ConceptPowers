package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.GameType;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class PlayerLifecycleGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> registry.register(
            Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "restoration_lifecycle"),
            PlayerLifecycleGameTests::testRestorationLifecycle));
    }

    public static void testRestorationLifecycle(GameTestHelper test) {
        var profile = new GameProfile(UUID.randomUUID(), "Memory");
        var player = new FakePlayer(test.getLevel(), profile);
        var replacement = new FakePlayer(test.getLevel(), profile);
        try {
            RootServices.action(player, Net.CHOOSE, Power.RESTORATION.ordinal());
            State state = State.of(player);
            state.addXp(321);
            RestorationService.recordTarget(player, player);
            var tag = state.tag();
            var records = tag.get("records").copy();
            var target = tag.get("restoreTarget").copy();
            var refill = tag.get("recordRefillAt").copy();
            test.assertTrue(tag.contains("restoreTargetName"), "Saving health must bind a target and its visible name");

            for (boolean death : new boolean[] {false, true}) {
                prime(tag);
                NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(replacement, player, death));
                var copy = State.of(replacement).tag();
                assertIdle(test, copy);
                test.assertTrue(copy.getLongOr("xp", 0L) == 321 && refill.equals(copy.get("recordRefillAt"))
                    && State.of(replacement).power() == Power.RESTORATION, "Replacement must retain progression and recording budget");
                if (death) {
                    test.assertTrue(!copy.contains("records") && !copy.contains("restoreTarget") && !copy.contains("restoreTargetName"),
                        "Death must unbind the old target along with its records");
                } else {
                    test.assertTrue(records.equals(copy.get("records")) && target.equals(copy.get("restoreTarget")) && copy.contains("restoreTargetName"),
                        "A living replacement must keep the recorded state and its target together");
                }
            }

            prime(tag);
            player.setGameMode(GameType.SPECTATOR);
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(player));
            assertIdle(test, tag);
            RestorationService.recordTarget(player, player);
            test.assertTrue(player.isSpectator() && player.getAbilities().flying,
                "Spectators must retain vanilla flight");
            test.assertTrue(records.equals(tag.get("records")) && target.equals(tag.get("restoreTarget")) && refill.equals(tag.get("recordRefillAt")),
                "Spectating must preserve existing records and reject new recording contacts");
            player.setGameMode(GameType.SURVIVAL);
            RestorationService.recordTarget(player, player);
            test.assertTrue(!records.equals(tag.get("records")), "Recording must resume normally on return to survival");
        } finally {
            player.discard();
            replacement.discard();
        }
        var pilot = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "Pilot"));
        try {
            RootServices.action(pilot, Net.CHOOSE, Power.MOMENTUM.ordinal());
            pilot.setItemInHand(InteractionHand.OFF_HAND, RocketItem.full(40));
            pilot.startFallFlying();
            RocketService.use(pilot);
            test.assertTrue(RocketService.isActive(pilot), "The survival rocket must start before switching modes");
            int fuel = RocketItem.remaining(pilot.getOffhandItem());
            double energy = State.of(pilot).energy();
            pilot.setGameMode(GameType.SPECTATOR);
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(pilot));
            test.assertTrue(!RocketService.isActive(pilot) && pilot.getAbilities().flying,
                "Switching to spectator must stop the engine and preserve native flight");
            test.assertTrue(fuel == RocketItem.remaining(pilot.getOffhandItem()) && energy == State.of(pilot).energy(),
                "An inactive engine must not consume rocket fuel or ability energy");
        } finally {
            RocketService.clear(pilot);
            pilot.discard();
        }
        test.succeed();
    }

    private static void prime(CompoundTag tag) {
        tag.putBoolean("castHeld", true);
        tag.putBoolean("attackRestore", true);
        for (String key : new String[] {"heldArrowId", "arrowRepeatAt", "blastPendingUntil", "pendingImpulse",
            "pendingImpulseUntil", "restorePending", "lastProjectile", "instantBlastVolley", "heldNetheriteVolley", "netheriteVolley"}) {
            tag.putLong(key, 1);
        }
    }

    private static void assertIdle(GameTestHelper test, CompoundTag tag) {
        test.assertTrue(!tag.getBooleanOr("castHeld", false) && !tag.getBooleanOr("attackRestore", false), "Held cast and weapon restoration must stop");
        for (String key : new String[] {"heldArrowId", "arrowRepeatAt", "blastPendingUntil", "pendingImpulse",
            "pendingImpulseUntil", "restorePending", "lastProjectile", "instantBlastVolley", "heldNetheriteVolley", "netheriteVolley"}) {
            test.assertTrue(!tag.contains(key), "Stale player action survived: " + key);
        }
    }
}
