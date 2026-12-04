package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class ReleaseRegressionGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "zz_blast_ranges"), ReleaseRegressionGameTests::blastRanges);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "zz_multishot_preview"), ReleaseRegressionGameTests::multishotPreview);
        });
    }

    private static FakePlayer player(ServerLevel level) {
        return new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Regression"));
    }

    private static void blastRanges(GameTestHelper test) {
        var level = test.getLevel();
        var caster = player(level);
        var traveler = player(level.getServer().getLevel(Level.NETHER));
        var column = test.absolutePos(BlockPos.ZERO);
        var block = new BlockPos((column.getX() & ~15) + 3, 220, (column.getZ() & ~15) + 6);
        var center = Vec3.atCenterOf(block);
        var witness = EntityTypes.COW.create(level, EntitySpawnReason.COMMAND);
        witness.setPos(center.add(5, -.4, 0));
        test.assertTrue(level.addFreshEntity(witness), "A target five blocks from the center must spawn");
        var previousBlock = level.getBlockState(block);
        double radius = Balance.BLAST_RADIUS[0][0], terrainPower = Balance.BLAST_TERRAIN[0][0];
        boolean[] vetoTarget = {false}, cancelStart = {false};
        int[] detonationCount = {0}, breakEvents = {0}, candidates = {0}, airQueries = {0};
        Consumer<ExplosionEvent.Start> start = event -> {
            if (cancelStart[0] && event.getExplosion().center().equals(center)) event.setCanceled(true);
        };
        Consumer<ExplosionEvent.Detonate> detonate = event -> {
            if (!event.getExplosion().center().equals(center)) return;
            detonationCount[0]++;
            if (event.getAffectedEntities().contains(witness)) candidates[0]++;
            if (vetoTarget[0]) event.getAffectedEntities().remove(witness);
        };
        Consumer<BreakBlockEvent> protect = event -> {
            if (event.getPlayer() == caster || event.getPlayer() == traveler) {
                breakEvents[0]++;
                if (event.getState().isAir()) airQueries[0]++;
                if (event.getPos().equals(block)) event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Start.class, start);
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class, detonate);
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent.class, protect);
        try {
            level.setBlockAndUpdate(block, Blocks.GLASS.defaultBlockState());
            Balance.BLAST_RADIUS[0][0] = 8;
            for (int power : new int[]{1, 0}) for (boolean terrain : new boolean[]{false, true}) {
                Balance.BLAST_TERRAIN[0][0] = power;
                breakEvents[0] = detonationCount[0] = candidates[0] = 0;
                witness.setHealth(witness.getMaxHealth());
                witness.damageCooldownTime = 0;
                ExplosionService.blast(level, caster, center, 0, 0, terrain, false, null);
                test.assertTrue(detonationCount[0] == 1 && candidates[0] == 1 && witness.getHealth() < witness.getMaxHealth(),
                    "Five-block target with terrain=" + terrain + ", power=" + power + ", detonate=" + detonationCount[0]
                    + ", candidates=" + candidates[0] + ", health=" + witness.getHealth() + ", indexed=" + (level.getEntity(witness.getUUID()) == witness));
                test.assertTrue((terrain && power > 0 ? breakEvents[0] > 0 : breakEvents[0] == 0)
                    && airQueries[0] == 0 && level.getBlockState(block).is(Blocks.GLASS), "Only enabled terrain can query break permissions and vetoes must protect glass");
                vetoTarget[0] = true;
                witness.setHealth(witness.getMaxHealth());
                witness.damageCooldownTime = 0;
                ExplosionService.blast(level, caster, center, 0, 0, terrain, false, null);
                test.assertTrue(candidates[0] == 2 && witness.getHealth() == witness.getMaxHealth(),
                    "Detonate listeners may always remove a distant target from the damage pass");
                vetoTarget[0] = false;
            }
            Balance.BLAST_TERRAIN[0][0] = 1;
            breakEvents[0] = 0;
            ExplosionService.blast(level, traveler, center, 0, 0, true, false, null);
            test.assertTrue(breakEvents[0] == 0 && level.getBlockState(block).is(Blocks.GLASS),
                "A delayed blast after the caster changed dimensions cannot query the new world for mining permissions");

            witness.setHealth(witness.getMaxHealth());
            witness.damageCooldownTime = 0;
            cancelStart[0] = true;
            detonationCount[0] = 0;
            ExplosionService.blast(level, caster, center, 0, 0, true, false, null);
            test.assertTrue(detonationCount[0] == 0 && witness.getHealth() == witness.getMaxHealth(), "A canceled Start must suppress the blast");
        } finally {
            NeoForge.EVENT_BUS.unregister(start);
            NeoForge.EVENT_BUS.unregister(detonate);
            NeoForge.EVENT_BUS.unregister(protect);
            Balance.BLAST_RADIUS[0][0] = radius;
            Balance.BLAST_TERRAIN[0][0] = terrainPower;
            level.setBlockAndUpdate(block, previousBlock);
            witness.discard();
            caster.discard();
            traveler.discard();
        }
        test.succeed();
    }

    private static void multishotPreview(GameTestHelper test) {
        var level = test.getLevel();
        var player = player(level);
        player.setPos(test.absoluteVec(new Vec3(3, 3, 3)));
        var crossbow = new ItemStack(Items.CROSSBOW);
        crossbow.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MULTISHOT), 1);
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, crossbow);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW, 8));
        var state = State.of(player);
        state.tag().putInt("power", Power.RESTORATION.ordinal());
        double cost = 3 * Balance.BOW_COST;
        state.tag().putDouble("energy", cost);
        RestorationService.tick(player);
        RestorationService.toggleAttack(player);
        try {
            crossbow.use(level, player, hand);
            RootServices.action(player, Net.DRAW_PREVIEW, 1);
            test.assertTrue(!AbilitySnapshot.forPlayer(player).contains("drawPreviewId"), "The natural first use cannot restore");
            sampleUse(player, crossbow, CrossbowItem.getChargeDuration(crossbow, player));
            player.releaseUsingItem();
            RestorationService.tick(player);
            test.assertTrue(RestorationService.bowReady(player) && state.energy() == cost, "The first natural load is free");
            crossbow.use(level, player, hand); // Fire the naturally loaded volley.
            crossbow.use(level, player, hand);
            RootServices.action(player, Net.DRAW_PREVIEW, 2);
            var quote = AbilitySnapshot.forPlayer(player);
            test.assertTrue(quote.getDoubleOr("currentDrawCost", -1) == cost && !quote.contains("drawPreviewId"),
                "An empty magazine quotes the full multishot load before payment");
            sampleUse(player, crossbow, 1);
            test.assertTrue(state.energy() == 0 && AbilitySnapshot.forPlayer(player).getIntOr("drawPreviewId", 0) == 2,
                "A paid load remains authorized at zero remaining energy");
            player.releaseUsingItem();
            crossbow.use(level, player, hand);
            state.tag().putDouble("energy", cost - 1);
            crossbow.use(level, player, hand);
            test.assertTrue(!AbilitySnapshot.forPlayer(player).contains("drawPreviewId"), "A new use cannot inherit an old authorization");
            RootServices.action(player, Net.DRAW_PREVIEW, 3);
            sampleUse(player, crossbow, 1);
            test.assertTrue(!AbilitySnapshot.forPlayer(player).contains("drawPreviewId") && state.energy() == cost - 1,
                "A player one point short receives neither an instant preview nor a charge");
        } finally {
            player.stopUsingItem();
            state.tag().putInt("power", Power.NONE.ordinal());
            RestorationService.tick(player);
            ShotVolley.invalidate(player);
            level.getEntitiesOfClass(Projectile.class, player.getBoundingBox().inflate(5),
                shot -> shot.getOwner() == player).forEach(Projectile::discard);
            player.discard();
        }
        test.succeed();
    }

    private static void sampleUse(FakePlayer player, ItemStack weapon, int elapsed) {
        player.useItemRemaining = weapon.getUseDuration(player) - elapsed;
        var tick = new LivingEntityUseItemEvent.Tick(player, weapon, player.getUseItemRemainingTicks());
        NeoForge.EVENT_BUS.post(tick);
        player.useItemRemaining = tick.getDuration();
    }
}
