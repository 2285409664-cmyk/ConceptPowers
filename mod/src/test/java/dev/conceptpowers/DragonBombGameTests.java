package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual multipart dragon contacts and timed native explosions in the isolated test server. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class DragonBombGameTests {
    private DragonBombGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void threeSecondHeadBombTracksDragonAndRejectsDuplicateParts(GameTestHelper helper) {
        Probe probe = new Probe(helper, 40);
        probe.checked(() -> {
            probe.target = probe.dragon.head;
            double energy = probe.energy();
            probe.contact(probe.target, 1);
            probe.assertRootIdentity(60);
            probe.energyEquals(energy - Balance.BLAST_COST[1][0], "one head bomb must charge once");

            probe.contact(probe.wing(), 1);
            helper.assertTrue(probe.bombs().size() == 1, "a wing and head of the same dragon must not accept duplicate bombs from one caster");
            probe.energyEquals(energy - Balance.BLAST_COST[1][0], "a rejected second body part must not spend energy");
            probe.after(2, () -> helper.assertTrue(probe.bombs().size() == 1,
                "a valid multipart bomb must survive subsequent server ticks"));
            probe.after(20, probe::moveDragonAndTarget);
            probe.after(55, () -> helper.assertTrue(probe.bombs().size() == 1 && probe.blasts.isEmpty(),
                "the three-second bomb must remain armed until its real due time"));
            probe.after(65, () -> probe.finish(() -> probe.assertSingleTimedBlast(60)));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 190)
    public static void eightSecondWingBombTracksHitPart(GameTestHelper helper) {
        Probe probe = new Probe(helper, 70);
        probe.checked(() -> {
            probe.target = probe.wing();
            double energy = probe.energy();
            probe.contact(probe.target, 2);
            probe.assertRootIdentity(160);
            probe.after(2, () -> helper.assertTrue(probe.bombs().size() == 1,
                "an eight-second wing bomb must not disappear during UUID lookup"));
            probe.after(45, probe::moveDragonAndTarget);
            probe.after(155, () -> helper.assertTrue(probe.bombs().size() == 1 && probe.blasts.isEmpty(),
                "the eight-second fuse must not explode early"));
            probe.after(165, () -> probe.finish(() -> {
                probe.assertSingleTimedBlast(160);
                probe.energyEquals(energy - Balance.BLAST_COST[2][0], "the delayed explosion must not charge a second time");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void instantaneousDragonPartExplosionStillWorks(GameTestHelper helper) {
        Probe probe = new Probe(helper, 100);
        probe.checked(() -> {
            probe.target = probe.dragon.head;
            double energy = probe.energy();
            Vec3 impactCenter = probe.target.getBoundingBox().getCenter();
            probe.contact(probe.target, 0);
            helper.assertTrue(probe.bombs().isEmpty(), "an instant blast must not create a delayed bomb");
            helper.assertTrue(probe.blasts.size() == 1, "instant contact with the real dragon head must still explode immediately");
            helper.assertTrue(probe.blasts.getFirst().center().distanceToSqr(impactCenter) < 1e-8,
                "instant blast must retain the actual contacted body-part position");
            probe.energyEquals(energy - Balance.BLAST_COST[0][0], "an instantaneous blast must charge once");
            probe.after(3, () -> probe.finish(() -> helper.assertTrue(probe.blasts.size() == 1,
                "instant contact must not leave a second scheduled explosion")));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void removedDragonCancelsDelayedBomb(GameTestHelper helper) {
        Probe probe = new Probe(helper, 130);
        probe.checked(() -> {
            probe.target = probe.dragon.head;
            probe.contact(probe.target, 1);
            probe.assertRootIdentity(60);
            probe.after(5, probe.dragon::discard);
            probe.after(8, () -> helper.assertTrue(probe.bombs().isEmpty(),
                "removing the parent dragon must invalidate its attached bomb even while the part object remains"));
            probe.after(65, () -> probe.finish(() -> helper.assertTrue(probe.blasts.isEmpty(),
                "an invalidated multipart target must not explode later at a stale position")));
        });
    }

    private record Blast(Vec3 center, long tick) {}

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerPlayer player;
        private final EnderDragon dragon;
        private final AABB observationArea;
        private final List<Blast> blasts = new ArrayList<>();
        private final Consumer<ExplosionEvent.Detonate> listener = this::observeBlast;
        private Entity target;
        private long armedAt;
        private boolean closed;

        private Probe(GameTestHelper helper, int height) {
            this.helper = helper;
            Vec3 origin = helper.absoluteVec(new Vec3(3, height, 3));
            observationArea = new AABB(origin, origin).inflate(16, 10, 16);
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "dragon-bomb-test"));
            player.setPos(origin);
            player.setNoGravity(true);
            player.setInvulnerable(true);
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.EXPLOSION.ordinal());
            state.putInt("strength", 0);
            state.putBoolean("terrain", false);
            state.putDouble("energy", 100);

            dragon = new EnderDragon(EntityType.ENDER_DRAGON, helper.getLevel());
            dragon.setNoAi(true); // Native dragon skips part relocation, contact damage and wall destruction.
            dragon.setNoGravity(true);
            dragon.setInvulnerable(true);
            dragon.setSilent(true);
            dragon.setPos(origin);
            for (int i = 0; i < dragon.getParts().length; i++)
                dragon.getParts()[i].setPos(origin.add((i % 3) - 1, i % 2, (i / 3) - 1));
            helper.assertTrue(helper.getLevel().addFreshEntity(dragon), "the real dragon must be inserted into the world");
            NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class, listener);
        }

        private EnderDragonPart wing() {
            for (EnderDragonPart part : dragon.getSubEntities()) if (part.name.equals("wing")) return part;
            throw new AssertionError("vanilla dragon must expose a wing part");
        }

        private void contact(Entity part, int mode) {
            CompoundTag state = State.of(player).tag();
            state.putInt("mode", mode);
            state.putLong("blastPendingUntil", State.now(player) + 200);
            armedAt = State.now(player);
            NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, part));
        }

        private List<CompoundTag> bombs() {
            List<CompoundTag> result = new ArrayList<>();
            var all = BombData.get(helper.getLevel()).bombs;
            for (int i = 0; i < all.size(); i++) {
                CompoundTag bomb = all.getCompound(i);
                if (bomb.hasUUID("owner") && bomb.getUUID("owner").equals(player.getUUID())) result.add(bomb);
            }
            return result;
        }

        private void assertRootIdentity(int duration) {
            helper.assertTrue(helper.getLevel().getEntity(target.getUUID()) == null,
                "this regression must contact a genuine part absent from the normal UUID index");
            helper.assertTrue(helper.getLevel().getEntity(dragon.getUUID()) == dragon,
                "the parent dragon must be resolvable through the normal UUID index");
            helper.assertTrue(bombs().size() == 1, "contact must create exactly one paid delayed bomb");
            CompoundTag bomb = bombs().getFirst();
            helper.assertTrue(bomb.getUUID("target").equals(dragon.getUUID()) && bomb.getInt("entityId") == dragon.getId(),
                "persisted and countdown identities must use the renderable parent, never its unindexed part");
            helper.assertTrue(bomb.getLong("due") == armedAt + duration, "the fuse must retain its native sixty/one-sixty tick duration");
        }

        private void moveDragonAndTarget() {
            Vec3 translation = new Vec3(3, 1, 2);
            dragon.setPos(dragon.position().add(translation));
            for (var part : dragon.getParts()) part.setPos(part.position().add(translation));
            target.setPos(target.position().add(2, 2, 1));
            helper.assertTrue(target.getBoundingBox().getCenter().distanceToSqr(dragon.getBoundingBox().getCenter()) > 1,
                "the moving hit part must be distinguishable from the parent center");
        }

        private void observeBlast(ExplosionEvent.Detonate event) {
            if (!closed && event.getLevel() == helper.getLevel() && observationArea.contains(event.getExplosion().center()))
                blasts.add(new Blast(event.getExplosion().center(), State.now(player)));
        }

        private void assertSingleTimedBlast(int duration) {
            helper.assertTrue(blasts.size() == 1, "the real delayed explosion must occur exactly once");
            helper.assertTrue(blasts.getFirst().tick() == armedAt + duration, "the explosion must occur at the exact configured fuse deadline");
            helper.assertTrue(blasts.getFirst().center().distanceToSqr(target.getBoundingBox().getCenter()) < 1e-8,
                "the delayed blast must follow the moved hit part instead of an old position or parent center");
            helper.assertTrue(bombs().isEmpty(), "a detonated bomb must be removed from saved data");
        }

        private double energy() { return State.of(player).energy(); }

        private void energyEquals(double expected, String message) {
            helper.assertTrue(Math.abs(energy() - expected) < 1e-7, message);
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
            NeoForge.EVENT_BUS.unregister(listener);
            var data = BombData.get(helper.getLevel());
            for (int i = data.bombs.size() - 1; i >= 0; i--) {
                CompoundTag bomb = data.bombs.getCompound(i);
                if (bomb.hasUUID("owner") && bomb.getUUID("owner").equals(player.getUUID())) data.bombs.remove(i);
            }
            data.setDirty();
            dragon.discard();
            ShotVolley.invalidate(player);
            player.discard();
        }
    }
}
