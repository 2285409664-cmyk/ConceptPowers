package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class BlastRadiusGameTests {
    @GameTest(template = "volley_empty")
    public static void damageRadiusIgnoresTerrainPower(GameTestHelper test) {
        double oldRadius = Balance.BLAST_RADIUS[0][0];
        double oldPower = Balance.BLAST_TERRAIN[0][0];
        try {
            Balance.BLAST_RADIUS[0][0] = 8;
            Balance.BLAST_TERRAIN[0][0] = 1;
            float withoutTerrain = castAtGlass(test, false);
            float withTerrain = castAtGlass(test, true);
            test.assertTrue(withoutTerrain == withTerrain, "The terrain switch must not change damage at five blocks");
        } finally {
            Balance.BLAST_RADIUS[0][0] = oldRadius;
            Balance.BLAST_TERRAIN[0][0] = oldPower;
        }
        test.succeed();
    }

    private static float castAtGlass(GameTestHelper test, boolean terrain) {
        var level = test.getLevel();
        // Keep the blast and every test subject in the chunk held by this GameTest.
        BlockPos origin = test.absolutePos(BlockPos.ZERO);
        BlockPos source = new BlockPos((origin.getX() & ~15) + 3, Math.max(220, origin.getY() + 45), (origin.getZ() & ~15) + 6);
        Vec3 center = Vec3.atCenterOf(source);
        var caster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BlastRange"));
        caster.setPos(center.x, center.y - caster.getEyeHeight(), center.z - 2);
        caster.setYRot(0);
        caster.setXRot(0);
        var state = State.of(caster).tag();
        state.putInt("power", Power.EXPLOSION.ordinal());
        state.putInt("route", 1);
        state.putDouble("energy", 100);
        state.putBoolean("terrain", terrain);

        var inside = EntityType.PIG.create(level);
        var outside = EntityType.PIG.create(level);
        var protectedMob = EntityType.PIG.create(level);
        var shielded = EntityType.PIG.create(level);
        inside.setPos(center.add(5, -.5, 0));
        outside.setPos(center.add(9, -.5, 0));
        protectedMob.setPos(center.add(0, -.5, 5));
        shielded.setPos(center.add(0, 4.5, 0));
        boolean[] removedByProtection = {false};
        int[] breakEvents = {0};
        boolean[] offeredTerrain = {false};
        Consumer<BlockEvent.BreakEvent> countBreaks = event -> {
            if (event.getPlayer() == caster) breakEvents[0]++;
        };
        Consumer<ExplosionEvent.Detonate> filter = event -> {
            if (event.getExplosion().getDirectSourceEntity() != caster) return;
            removedByProtection[0] = event.getAffectedEntities().remove(protectedMob);
            offeredTerrain[0] = event.getAffectedBlocks().contains(source);
            if (!terrain) event.getAffectedBlocks().add(source); // A listener cannot enable disabled terrain damage.
        };
        var originalBlock = level.getBlockState(source);
        var originalShield = level.getBlockState(source.above(2));
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, ExplosionEvent.Detonate.class, filter);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, countBreaks);
        try {
            level.setBlockAndUpdate(source, Blocks.GLASS.defaultBlockState());
            level.setBlockAndUpdate(source.above(2), Blocks.OBSIDIAN.defaultBlockState());
            test.assertTrue(level.addFreshEntity(inside) && level.addFreshEntity(outside)
                    && level.addFreshEntity(protectedMob) && level.addFreshEntity(shielded),
                "The blast subjects must enter the world's entity index");
            var hit = Targeting.hit(caster);
            test.assertTrue(hit instanceof BlockHitResult block && block.getBlockPos().equals(source),
                "The caster must be aiming at the glass source: " + hit);
            ExplosionService.cast(caster);
            float damage = inside.getMaxHealth() - inside.getHealth();
            test.assertTrue(damage > 0, "An exposed mob five blocks away must take damage with terrain=" + terrain);
            test.assertTrue(outside.getHealth() == outside.getMaxHealth(), "A mob nine blocks away must be outside the damage sphere");
            test.assertTrue(shielded.getHealth() == shielded.getMaxHealth(), "Solid cover must shield a mob inside the damage sphere");
            test.assertTrue(removedByProtection[0] && protectedMob.getHealth() == protectedMob.getMaxHealth(),
                "Protection listeners must be able to exclude a mob five blocks away");
            test.assertTrue(terrain ? level.isEmptyBlock(source) : level.getBlockState(source).is(Blocks.GLASS),
                "Only a terrain-enabled explosion should destroy the glass source block");
            test.assertTrue(terrain == offeredTerrain[0], "Only terrain-enabled blasts may offer blocks for destruction");
            test.assertTrue(terrain ? breakEvents[0] > 0 : breakEvents[0] == 0,
                "Only terrain-enabled blasts may emit block break events");
            return damage;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(countBreaks);
            MinecraftForge.EVENT_BUS.unregister(filter);
            level.setBlockAndUpdate(source, originalBlock);
            level.setBlockAndUpdate(source.above(2), originalShield);
            inside.discard();
            outside.discard();
            protectedMob.discard();
            shielded.discard();
            caster.discard();
        }
    }
}
