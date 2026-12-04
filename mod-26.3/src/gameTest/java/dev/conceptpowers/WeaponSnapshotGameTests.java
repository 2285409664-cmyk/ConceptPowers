package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class WeaponSnapshotGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> registry.register(
            Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "hud_reads_weapon_state"),
            WeaponSnapshotGameTests::hudReadsWeaponState));
    }

    public static void hudReadsWeaponState(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "WeaponHud"));
        var state = State.of(player);
        try {
            state.tag().putInt("power", Power.RESTORATION.ordinal());
            state.tag().putBoolean("attackRestore", true);
            state.tag().putDouble("energy", 100);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            player.attackStrengthTicker = 17;
            var first = AbilitySnapshot.forPlayer(player);
            test.assertTrue(first.getLongOr("preparationEpoch", -1L) == 0 && player.attackStrengthTicker == 17,
                "A HUD read before the first tick must not initialize equipment or reset attack cooldown");

            RestorationService.tick(player);
            long equipped = RestorationService.preparationEpoch(player);
            test.assertTrue(equipped > 0 && player.attackStrengthTicker == 0,
                "The gameplay tick must initialize weapon preparation");
            player.attackStrengthTicker = 100;
            RestorationService.emptySwing(player);
            test.assertTrue(RestorationService.meleeReady(player), "The first full swing prepares the equipped weapon");
            double energy = state.energy();

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
            player.attackStrengthTicker = 17;
            var afterSwap = AbilitySnapshot.forPlayer(player);
            var again = AbilitySnapshot.forPlayer(player);
            test.assertTrue(afterSwap.getLongOr("preparationEpoch", -1L) == equipped && again.getLongOr("preparationEpoch", -1L) == equipped
                && player.attackStrengthTicker == 17 && !RestorationService.meleeReady(player) && state.energy() == energy,
                "Repeated HUD reads must hide stale readiness without advancing the epoch, spending, or resetting cooldown");

            RestorationService.emptySwing(player);
            test.assertTrue(RestorationService.preparationEpoch(player) > equipped && player.attackStrengthTicker == 0
                && !RestorationService.meleeReady(player) && state.energy() == energy,
                "A real swing before the next equipment tick must enforce the new weapon's native preparation");
        } finally {
            WeaponRestorationService.clear(player.getUUID());
            player.discard();
        }
        test.succeed();
    }
}
