package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.GameType;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class BlastPermissionGameTests {
    /** A fake player normally drops all incoming damage. Count delivery before native immunity. */
    private static class TestPlayer extends FakePlayer {
        boolean allowPvp;
        int hits;
        TestPlayer(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "Bomb" + UUID.randomUUID().toString().substring(0, 8)));
        }
        @Override public boolean canHarmPlayer(Player player) { return allowPvp; }
        @Override public boolean hurt(DamageSource source, float amount) {
            if (source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) hits++;
            return true;
        }
    }

    @GameTest(template = "volley_empty")
    public static void bombPermissions(GameTestHelper test) {
        var level = test.getLevel();
        // The caster can use abilities normally but has no online player-list entry when fuses resolve.
        var caster = new TestPlayer(level);
        var carrier = new TestPlayer(level);
        var bystander = new TestPlayer(level);
        // Stay inside the chunk held by this test. In legacy GameTestHelper, relativePos
        // rotates world coordinates by 180 degrees for an unrotated structure.
        BlockPos origin = test.absolutePos(BlockPos.ZERO);
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING, origin.getX(), origin.getZ());
        int y = Math.max(190, surface + 8);
        BlockPos local = new BlockPos(0, y - origin.getY(), 0);
        var witness = test.spawn(EntityType.COW, local);
        var pve = test.spawn(EntityType.COW, local.above(18));
        double towardChunkCenter = (origin.getX() & 15) < 8 ? 0.75 : -0.75;
        witness.setNoGravity(true);
        pve.setNoGravity(true);
        witness.setNoAi(true);
        pve.setNoAi(true);
        carrier.setPos(witness.position().add(towardChunkCenter, 0, 0));
        bystander.setPos(pve.position().add(towardChunkCenter, 0, 0));
        carrier.setNoGravity(true);
        bystander.setNoGravity(true);
        level.addNewPlayer(carrier);
        level.addNewPlayer(bystander);
        test.assertTrue(pve.blockPosition().equals(test.absolutePos(local.above(18)))
            && level.getEntity(pve.getUUID()) == pve && level.getEntity(witness.getUUID()) == witness
            && level.getEntity(carrier.getUUID()) == carrier && level.getEntity(bystander.getUUID()) == bystander,
            "Both blast sites and their protected players must be indexed in the test's loaded chunk");
        State state = State.of(caster);
        state.tag().putInt("power", Power.EXPLOSION.ordinal());
        state.tag().putDouble("energy", 100);
        state.tag().putBoolean("terrain", false);
        boolean previousPvp = level.getServer().isPvpAllowed();
        try {
            level.getServer().setPvpAllowed(true);
            for (int mode = 0; mode <= 2; mode++) contact(caster, carrier, mode);
            test.assertTrue(state.energy() == 100 && carrier.hits == 0,
                "A protected player must not consume energy or receive an instant or delayed blast");
            caster.allowPvp = true;
            carrier.setGameMode(GameType.CREATIVE);
            test.assertTrue(carrier.isCreative(), "The target must actually be in creative mode");
            contact(caster, carrier, 2);
            test.assertTrue(state.energy() == 100, "Creative protection must still apply when PvP is allowed");
            carrier.setGameMode(GameType.SURVIVAL);
            level.getServer().setPvpAllowed(false);
            contact(caster, carrier, 1);
            test.assertTrue(state.energy() == 100, "Disabling world PvP must block arming even an opponent");
            level.getServer().setPvpAllowed(true);
            contact(caster, carrier, 1);
            contact(caster, pve, 2);
        } finally {
            level.getServer().setPvpAllowed(previousPvp);
        }
        long now = State.now(caster);
        int fuses = 0;
        for (var tag : BombData.get(level).bombs) {
            if (tag instanceof net.minecraft.nbt.CompoundTag bomb && bomb.hasUUID("owner") && caster.getUUID().equals(bomb.getUUID("owner"))) {
                bomb.putLong("due", now + 1);
                fuses++;
            }
        }
        test.assertTrue(fuses == 2, "Legal PvP and PvE contacts must each arm exactly one fuse (got " + fuses + ")");
        test.runAfterDelay(4, () -> {
            try {
                test.assertTrue(witness.getHealth() == witness.getMaxHealth() && carrier.hits == 0,
                    "An unverified player-bound fuse must disarm without harming nearby mobs (health " + witness.getHealth() + ", source " + witness.getLastDamageSource() + ", hits " + carrier.hits + ")");
                test.assertTrue(pve.getHealth() < pve.getMaxHealth() && bystander.hits == 0,
                    "An unowned pending PvE blast must still affect its mob, while protecting nearby players (health " + pve.getHealth() + ", hits " + bystander.hits + ")");
            } finally {
                caster.discard();
                carrier.discard();
                bystander.discard();
                witness.discard();
                pve.discard();
            }
            test.succeed();
        });
    }

    private static void contact(TestPlayer caster, Entity target, int mode) {
        var state = State.of(caster).tag();
        state.putInt("mode", mode);
        state.putLong("blastPendingUntil", State.now(caster) + 200);
        new ExplosionService().melee(new AttackEntityEvent(caster, target));
    }
}
