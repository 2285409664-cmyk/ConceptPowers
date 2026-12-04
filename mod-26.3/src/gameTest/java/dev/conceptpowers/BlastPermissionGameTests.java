package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.GameType;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class BlastPermissionGameTests {
    /** A fake player normally drops all incoming damage. Count delivery before native immunity. */
    private static class TestPlayer extends FakePlayer {
        boolean allowPvp;
        int hits;
        TestPlayer(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "Bomb" + UUID.randomUUID().toString().substring(0, 8)));
        }
        @Override public boolean canHarmPlayer(Player player) { return allowPvp; }
        @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
            if (source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) hits++;
            return true;
        }
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry ->
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "bomb_permissions"),
                BlastPermissionGameTests::bombPermissions));
    }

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
        var witness = test.spawn(EntityTypes.COW, local);
        var pve = test.spawn(EntityTypes.COW, local.above(18));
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
        boolean previousPvp = level.isPvpAllowed();
        try {
            level.getGameRules().set(GameRules.PVP, true, level.getServer());
            for (int mode = 0; mode <= 2; mode++) contact(caster, carrier, mode);
            test.assertTrue(state.energy() == 100 && carrier.hits == 0,
                "A protected player must not consume energy or receive an instant or delayed blast");
            caster.allowPvp = true;
            carrier.setGameMode(GameType.CREATIVE);
            test.assertTrue(carrier.isCreative(), "The target must actually be in creative mode");
            contact(caster, carrier, 2);
            test.assertTrue(state.energy() == 100, "Creative protection must still apply when PvP is allowed");
            carrier.setGameMode(GameType.SURVIVAL);
            level.getGameRules().set(GameRules.PVP, false, level.getServer());
            contact(caster, carrier, 1);
            test.assertTrue(state.energy() == 100, "Disabling world PvP must block arming even an opponent");
            level.getGameRules().set(GameRules.PVP, true, level.getServer());
            contact(caster, carrier, 1);
            contact(caster, pve, 2);
        } finally {
            level.getGameRules().set(GameRules.PVP, previousPvp, level.getServer());
        }
        long now = State.now(caster);
        int fuses = 0;
        for (var tag : BombData.get(level).bombs) {
            if (tag instanceof net.minecraft.nbt.CompoundTag bomb && bomb.read("owner", net.minecraft.core.UUIDUtil.CODEC).filter(caster.getUUID()::equals).isPresent()) {
                bomb.putLong("due", now + 1);
                fuses++;
            }
        }
        test.assertTrue(fuses == 2, "Legal PvP and PvE contacts must each arm exactly one fuse (got " + fuses + ")");
        test.runAfterDelay(4, () -> {
            try {
                test.assertTrue(witness.getHealth() == witness.getMaxHealth() && carrier.hits == 0,
                    "An unverified player-bound fuse must disarm without harming nearby mobs (health " + witness.getHealth() + ", hits " + carrier.hits + ")");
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
