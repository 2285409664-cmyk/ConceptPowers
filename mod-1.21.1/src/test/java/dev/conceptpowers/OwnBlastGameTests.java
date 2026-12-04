package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Own blast immunity through real native damage and the actual ability entry points. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class OwnBlastGameTests {
    private OwnBlastGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void ownBlastCannotConsumeHealthAbsorptionOrArmor(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 80, false)) {
            ItemStack armor = new ItemStack(Items.DIAMOND_CHESTPLATE);
            probe.player.setItemSlot(EquipmentSlot.CHEST, armor);
            probe.player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(8);
            probe.player.setAbsorptionAmount(8);
            DamageSource own = probe.level.damageSources().explosion(probe.player, probe.player);
            helper.assertFalse(probe.player.hurt(own, 40), "an owner's real explosion hit must be canceled");
            // A real TNT carrier has a different direct entity but retains its igniter.
            PrimedTnt tnt = new PrimedTnt(probe.level, probe.player.getX(), probe.player.getY(),
                probe.player.getZ(), probe.player);
            helper.assertFalse(probe.player.hurt(probe.level.damageSources().explosion(tnt, tnt.getOwner()), 40),
                "an indirect explosion must use its owner rather than its carrier identity");
            probe.health(100, "own blasts must not remove health");
            probe.closeTo(probe.player.getAbsorptionAmount(), 8, "own blasts must not consume absorption");
            helper.assertTrue(armor.getDamageValue() == 0 && probe.player.invulnerableTime == 0,
                "cancellation must precede armor wear and hurt protection creation");
            helper.assertTrue(probe.ownDamageAttempts == 2,
                "both native hits must reach the incoming event, not be hidden by fake-player or spawn immunity");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void immunityRequiresMatchingOwnerPowerAndExplosionType(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 110, false)) {
            HurtablePlayer other = new HurtablePlayer(probe.level);
            try {
                DamageSource foreign = probe.level.damageSources().explosion(other, other);
                DamageSource unowned = probe.level.damageSources().explosion(null, null);
                for (int tier = 0; tier < 5; tier++) {
                    State.of(probe.player).tag().putLong("xp", Balance.XP[tier]);
                    for (DamageSource source : new DamageSource[]{foreign, unowned}) {
                        probe.resetHealth();
                        helper.assertTrue(probe.player.hurt(source, 10), "foreign and unowned blasts must still deal damage");
                        probe.health(100 - 10 * (1 - Balance.BLAST_RESISTANCE[tier]),
                            "other explosions must retain the selected tier's ordinary resistance");
                    }
                }
                DamageSource own = probe.level.damageSources().explosion(probe.player, probe.player);
                for (Power power : new Power[]{Power.NONE, Power.MOMENTUM, Power.RESTORATION}) {
                    State.of(probe.player).tag().putInt("power", power.ordinal());
                    probe.resetHealth();
                    helper.assertTrue(probe.player.hurt(own, 10), "the identical own source must hurt players without explosion power");
                    probe.health(90, "own-source identity alone must not grant protection");
                }
                State.of(probe.player).tag().putInt("power", Power.EXPLOSION.ordinal());
                probe.resetHealth();
                helper.assertTrue(probe.player.hurt(probe.player.damageSources().playerAttack(probe.player), 10),
                    "self-attributed non-explosion damage must remain effective");
                probe.health(90, "the blast rule must not cancel an ordinary native attack");
            } finally { other.discard(); }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 260)
    public static void instantAndBothDelayedAbilitiesProtectTheirNearbyCaster(GameTestHelper helper) {
        Probe probe = new Probe(helper, 140, true);
        probe.checked(() -> {
            probe.contact(0);
            probe.assertAbilityBlast(1);
            probe.resetTarget();
            probe.contact(1);
            probe.after(55, () -> helper.assertTrue(probe.ownDamageAttempts == 1,
                "the three-second fuse must not explode early"));
            probe.after(65, () -> {
                probe.assertAbilityBlast(2);
                probe.resetTarget();
                probe.contact(2);
            });
            probe.after(220, () -> helper.assertTrue(probe.ownDamageAttempts == 2,
                "the eight-second fuse must retain its full duration"));
            probe.after(230, () -> probe.finish(() -> {
                probe.assertAbilityBlast(3);
                helper.assertTrue(probe.bombCount() == 0, "all three ability actions must finish without stale bombs");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void selfDestructStillPaysDeathAndTotemCanSaveCaster(GameTestHelper helper) {
        try (Probe unprotected = new Probe(helper, 185, false)) {
            unprotected.selfDestruct();
            unprotected.health(0, "self-destruct must still apply its explicit lethal cost");
            helper.assertTrue(unprotected.player.deathCalls == 1,
                "self-destruct must invoke death after its independent lethal cost");
        }
        try (Probe protectedByTotem = new Probe(helper, 210, false)) {
            protectedByTotem.player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            protectedByTotem.selfDestruct();
            protectedByTotem.health(1, "the original native totem rescue must still work");
            helper.assertTrue(protectedByTotem.player.getOffhandItem().isEmpty()
                    && protectedByTotem.player.deathCalls == 0,
                "the totem must be consumed exactly once and prevent the death callback");
        }
        helper.succeed();
    }

    /** Disable only FakePlayer's blanket immunity/PvP veto, then use native ServerPlayer.hurt. */
    private static final class HurtablePlayer extends FakePlayer {
        int deathCalls;
        HurtablePlayer(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "own-blast-test"));
            try {
                Field spawn = ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
                spawn.setAccessible(true);
                spawn.setInt(this, 0);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }
        @Override public boolean isInvulnerableTo(DamageSource source) { return false; }
        @Override public boolean canHarmPlayer(Player player) { return true; }
        // The fixture records the real service's death decision without a real network session.
        @Override public void die(DamageSource source) { deathCalls++; }
    }

    /** Remain in blast range between fuses while using the native living-entity damage method. */
    private static final class StationaryPig extends Pig {
        StationaryPig(ServerLevel level) { super(EntityType.PIG, level); }
        @Override public void tick() {}
    }

    public static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final HurtablePlayer player;
        private final StationaryPig target;
        private final Map<UUID, ServerPlayer> players;
        private final boolean indexed;
        private int ownDamageAttempts;
        private boolean closed;

        @SuppressWarnings("unchecked")
        private Probe(GameTestHelper helper, int height, boolean indexed) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.indexed = indexed;
            player = new HurtablePlayer(level);
            player.setPos(helper.absoluteVec(new Vec3(3, height, 3)));
            player.setNoGravity(true);
            player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            player.setHealth(100);
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.EXPLOSION.ordinal());
            state.putInt("strength", 0);
            state.putLong("xp", 0);
            state.putDouble("energy", 100);
            state.putBoolean("terrain", false);
            try {
                Field lookup = PlayerList.class.getDeclaredField("playersByUUID");
                lookup.setAccessible(true);
                players = (Map<UUID, ServerPlayer>) lookup.get(level.getServer().getPlayerList());
                players.put(player.getUUID(), player);
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
            target = new StationaryPig(level);
            target.setPos(player.position().add(1.2, 0, 0));
            target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            target.setHealth(100);
            target.setNoAi(true);
            target.setNoGravity(true);
            NeoForge.EVENT_BUS.register(this);
            if (indexed) {
                level.addNewPlayer(player);
                helper.assertTrue(level.addFreshEntity(target), "the contact target must be in the native entity index");
                helper.assertTrue(level.getEntity(player.getUUID()) == player,
                    "the caster must be present in the native explosion entity query");
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
        public void incoming(LivingIncomingDamageEvent event) {
            if (event.getEntity() == player && event.getSource().is(DamageTypeTags.IS_EXPLOSION)
                    && event.getSource().getEntity() == player) ownDamageAttempts++;
        }

        private void contact(int mode) {
            CompoundTag state = State.of(player).tag();
            state.putInt("mode", mode);
            state.putLong("blastPendingUntil", State.now(player) + 200);
            NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, target));
        }
        private void selfDestruct() {
            State.of(player).tag().putInt("mode", 3);
            player.setShiftKeyDown(true);
            ExplosionService.cast(player);
        }
        private void assertAbilityBlast(int expectedAttempts) {
            helper.assertTrue(ownDamageAttempts == expectedAttempts,
                "the real ability explosion must attempt native self damage once, expected " + expectedAttempts + " got " + ownDamageAttempts);
            health(100, "every own ability blast must preserve its nearby caster's health");
            helper.assertTrue(target.getHealth() < 100, "the same explosion must still damage the actual target");
        }
        private int bombCount() {
            int count = 0;
            var bombs = BombData.get(level).bombs;
            for (int i = 0; i < bombs.size(); i++) {
                var bomb = bombs.getCompound(i);
                if (bomb.hasUUID("owner") && bomb.getUUID("owner").equals(player.getUUID())) count++;
            }
            return count;
        }
        private void resetTarget() { target.setHealth(100); target.invulnerableTime = 0; }
        private void resetHealth() { player.setHealth(100); player.invulnerableTime = 0; }
        private void health(double expected, String message) { closeTo(player.getHealth(), expected, message); }
        private void closeTo(double actual, double expected, String message) {
            helper.assertTrue(Math.abs(actual - expected) < 1e-5, message + "; actual=" + actual + ", expected=" + expected);
        }
        private void after(long ticks, Runnable action) { helper.runAfterDelay(ticks, () -> checked(action)); }
        private void checked(Runnable action) {
            if (closed) return;
            try { action.run(); }
            catch (RuntimeException | Error error) { close(); throw error; }
        }
        private void finish(Runnable assertions) {
            try { assertions.run(); }
            finally { close(); }
            helper.succeed();
        }
        @Override public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.unregister(this);
            var data = BombData.get(level);
            for (int i = data.bombs.size() - 1; i >= 0; i--) {
                var bomb = data.bombs.getCompound(i);
                if (bomb.hasUUID("owner") && bomb.getUUID("owner").equals(player.getUUID())) data.bombs.remove(i);
            }
            data.setDirty();
            target.discard();
            ShotVolley.invalidate(player);
            players.remove(player.getUUID(), player);
            if (indexed) level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            else player.discard();
        }
    }
}
