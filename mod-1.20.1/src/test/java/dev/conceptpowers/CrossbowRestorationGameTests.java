package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class CrossbowRestorationGameTests {
    @GameTest(template = "volley_empty")
    public static void restoredCrossbowChargesForWholeVolley(GameTestHelper test) {
        checkReload(test, false, 8, false);
        checkReload(test, true, 24, false);
        checkReload(test, true, 24, true);
        checkReload(test, true, 23, false);
        checkReload(test, true, 16, false);
        test.succeed();
    }

    private static void checkReload(GameTestHelper test, boolean multishot, int budget, boolean releaseBetweenTicks) {
        var level = test.getLevel();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "CrossbowCost"));
        player.setPos(test.absoluteVec(new Vec3(2, 3, 2)));
        var crossbow = new ItemStack(Items.CROSSBOW);
        if (multishot) crossbow.enchant(Enchantments.MULTISHOT, 1);
        var ammo = new ItemStack(Items.ARROW, 2);
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, crossbow);
        player.setItemInHand(InteractionHand.OFF_HAND, ammo);
        var state = State.of(player);
        state.tag().putInt("power", Power.RESTORATION.ordinal());
        state.tag().putDouble("energy", budget);
        RestorationService.toggleAttack(player);
        int volley = multishot ? 3 : 1;
        try {
            crossbow.use(level, player, hand);
            // FakePlayer isn't world-ticked. Give its first native use exactly the regular draw duration.
            player.useItemRemaining = crossbow.getUseDuration() - CrossbowItem.getChargeDuration(crossbow);
            player.releaseUsingItem();
            RestorationService.tick(player);
            test.assertTrue(RestorationService.bowReady(player) && loaded(crossbow) == volley
                    && state.energy() == budget && ammo.getCount() == 1,
                "The first native load must prepare the crossbow and use one ammo without spending power");
            crossbow.use(level, player, hand);
            test.assertTrue(!CrossbowItem.isCharged(crossbow) && loaded(crossbow) == 0,
                "Firing the initial volley must leave an empty magazine for the paid reload");

            crossbow.use(level, player, hand);
            RootServices.action(player, Net.DRAW_PREVIEW, 17);
            var pending = AbilitySnapshot.forPlayer(player);
            test.assertTrue(pending.getDouble("currentDrawCost") == volley * 8 && !pending.contains("drawPreviewId"),
                "A loading crossbow must report the full volley price and wait until it has paid");
            if (!releaseBetweenTicks) {
                var tick = new LivingEntityUseItemEvent.Tick(player, crossbow, player.getUseItemRemainingTicks());
                MinecraftForge.EVENT_BUS.post(tick);
                player.useItemRemaining = tick.getDuration();
                var snapshot = AbilitySnapshot.forPlayer(player);
                test.assertTrue(snapshot.getInt("drawPreviewId") == (budget >= volley * 8 ? 17 : 0),
                    "Only a paid load should display full draw, even when payment spent the remaining energy");
            }
            player.releaseUsingItem();
            RestorationService.tick(player);
            test.assertTrue(!AbilitySnapshot.forPlayer(player).contains("drawPreviewId"),
                "Releasing the crossbow must clear the completed draw's preview");
            if (budget >= volley * 8) {
                test.assertTrue(CrossbowItem.isCharged(crossbow) && loaded(crossbow) == volley && ammo.isEmpty()
                                && state.energy() == budget - volley * 8,
                    "Expected " + volley + " projectiles at eight power each, got " + loaded(crossbow)
                        + " loaded and " + state.energy() + " of " + budget + " energy left (between ticks: "
                        + releaseBetweenTicks + ")");
            } else {
                test.assertTrue(!CrossbowItem.isCharged(crossbow) && loaded(crossbow) == 0
                                && ammo.getCount() == 1 && state.energy() == budget,
                    "Insufficient power must not restore a three-projectile load or spend power or ammunition on an early release");
            }
        } finally {
            player.stopUsingItem();
            state.tag().putInt("power", Power.NONE.ordinal());
            RestorationService.tick(player);
            ShotVolley.invalidate(player);
            level.getEntitiesOfClass(Projectile.class, player.getBoundingBox().inflate(5),
                shot -> shot.getOwner() == player).forEach(Projectile::discard);
            player.discard();
        }
    }

    private static int loaded(ItemStack crossbow) {
        return crossbow.getOrCreateTag().getList("ChargedProjectiles", Tag.TAG_COMPOUND).size();
    }
}
