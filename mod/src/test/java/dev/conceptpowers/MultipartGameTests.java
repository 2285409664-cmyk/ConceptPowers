package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Test-only mod-style multipart fixture: mutable flat lists, nested parents and forwarded damage. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MultipartGameTests {
    private MultipartGameTests() {}

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void nestedBindingsSurviveReorderButRejectReplacement(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 170)) {
            helper.assertTrue(MultipartTargets.root(probe.tip) == probe.body,
                "a nested hitbox must resolve through its immediate part parent to the real entity");
            helper.assertTrue(MultipartTargets.root(null) == null && MultipartTargets.root(probe.player) == probe.player,
                "null and ordinary entities must preserve their normal targeting behavior");
            probe.body.parts = new PartEntity<?>[]{probe.arm, probe.other};
            CompoundTag binding = MultipartTargets.capture(probe.tip);
            helper.assertFalse(binding.isEmpty(), "a nested attached part must have a usable binding");
            helper.assertTrue(binding.getIntArray("path").length == 2
                    && MultipartTargets.resolve(probe.body, binding) == probe.tip,
                "a child absent from the flat root list must resolve through an actual two-level part path");
            probe.reorder();
            helper.assertTrue(MultipartTargets.resolve(probe.body, binding) == probe.tip,
                "changing a mod's part-array order must not redirect an existing attachment");

            probe.tip.setInvisible(true);
            helper.assertTrue(MultipartTargets.resolve(probe.body, binding) == probe.tip,
                "ordinary invisibility must not detach a still-sized live part");
            TestPart replacement = new TestPart(probe.arm, 2);
            replacement.setId(probe.tip.getId()); // Slot and runtime ID reuse must not defeat UUID identity.
            replacement.setPos(probe.tip.position());
            probe.arm.children = new PartEntity<?>[]{replacement};
            probe.body.parts = new PartEntity<?>[]{probe.other, replacement, probe.arm};
            helper.assertTrue(MultipartTargets.resolve(probe.body, binding) == probe.body,
                "a different part occupying the old slot must not steal the attachment");

            CompoundTag replacementBinding = MultipartTargets.capture(replacement);
            helper.assertTrue(MultipartTargets.resolve(probe.body, replacementBinding) == replacement,
                "a newly contacted replacement must still be eligible for a new binding");
            replacement.setBoundingBox(new AABB(replacement.position(), replacement.position()));
            helper.assertTrue(MultipartTargets.resolve(probe.body, replacementBinding) == probe.body,
                "a zero-size detached segment must fall back to its parent even without remove()");
            helper.assertTrue(MultipartTargets.capture(probe.body).isEmpty()
                    && MultipartTargets.resolve(probe.body, new CompoundTag()) == probe.body,
                "an ordinary body binding must not need an invented child identity");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 90)
    public static void nestedBombFollowsPartAcrossReorder(GameTestHelper helper) {
        Probe probe = new Probe(helper, 200);
        probe.checked(() -> {
            probe.contact(probe.tip, 1);
            helper.assertTrue(probe.bombs().size() == 1, "the nested contact must create one paid bomb");
            CompoundTag bomb = probe.bombs().getFirst();
            helper.assertTrue(bomb.getUUID("target").equals(probe.body.getUUID())
                    && bomb.getInt("entityId") == probe.body.getId(),
                "persistent and visible bomb identity must use the real root");
            helper.assertTrue(helper.getLevel().getEntity(probe.tip.getUUID()) == null,
                "the fixture must exercise a genuine unindexed PartEntity, not a standalone entity");
            probe.after(4, () -> helper.assertTrue(probe.bombs().size() == 1,
                "a nested bomb must survive ordinary target validation"));
            probe.after(20, () -> {
                probe.reorder();
                probe.tip.setPos(probe.tip.position().add(4, 2, 1));
            });
            probe.after(65, () -> probe.finish(() -> {
                helper.assertTrue(probe.blasts.size() == 1, "the nested bomb must detonate exactly once");
                helper.assertTrue(probe.blasts.getFirst().tick() == probe.armedAt + 60,
                    "part lookup must not postpone the fuse deadline");
                helper.assertTrue(probe.blasts.getFirst().center().distanceToSqr(probe.tip.getBoundingBox().getCenter()) < 1e-8,
                    "the blast must follow the original moved part after its list index changes");
                helper.assertTrue(probe.bombs().isEmpty(), "detonation must remove its persisted bomb");
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void multipartExplosionHitsOnceAndRetainsWeakpointForwarding(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 230)) {
            probe.contact(probe.tip, 0);
            helper.assertTrue(probe.blasts.size() == 1, "the actual contact must produce a native explosion");
            helper.assertTrue(probe.body.damageCalls == 1,
                "overlapping root and parts must forward exactly one damage call to the same health pool");
            helper.assertTrue(probe.tip.damageCalls == 1,
                "the contacted weakpoint must receive the chosen hit rather than bypassing part.hurt()");
            helper.assertTrue(Math.abs(probe.body.lastDamage - 2 * Balance.BLAST_DAMAGE[0][0]) < 1e-5,
                "the fixture's native two-times weakpoint multiplier must survive explosion deduplication");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void multipartDamageRespectsNativeProtectedPartFiltering(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 350)) {
            boolean[] denyAll = {false};
            Consumer<ExplosionEvent.Detonate> filter = event -> {
                if (event.getLevel() == helper.getLevel() && probe.observationArea.contains(event.getExplosion().center()))
                    event.getAffectedEntities().removeIf(entity -> MultipartTargets.root(entity) == probe.body
                        && (denyAll[0] || entity != probe.other));
            };
            NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class, filter);
            try {
                probe.contact(probe.tip, 0);
                helper.assertTrue(probe.body.damageCalls == 1 && probe.other.damageCalls == 1,
                    "only the part retained by the native protection event may forward a damage call");
                helper.assertTrue(probe.tip.damageCalls == 0 && probe.arm.damageCalls == 0,
                    "grouping by parent must not reauthorize removed sibling hitboxes or the contacted weakpoint");
                helper.assertTrue(Math.abs(probe.body.lastDamage - Balance.BLAST_DAMAGE[0][0]) < 1e-5,
                    "the allowed ordinary part must retain its own one-times damage forwarding");
                denyAll[0] = true;
                probe.contact(probe.tip, 0);
                helper.assertTrue(probe.blasts.size() == 2 && probe.body.damageCalls == 1
                        && probe.other.damageCalls == 1 && probe.tip.damageCalls == 0,
                    "removing every candidate of a multipart body must prevent a second hit without canceling the explosion");
            } finally {
                NeoForge.EVENT_BUS.unregister(filter);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void netheriteArrowFollowsNestedPartAndReleasesWithParent(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 260)) {
            NetheriteArrowEntity arrow = new NetheriteArrowEntity(helper.getLevel(), probe.player,
                new ItemStack(ModItems.NETHERITE_ARROW.get()), null);
            probe.arrow = arrow;
            Vec3 contact = probe.tip.getBoundingBox().getCenter().add(.1, 0, 0);
            arrow.setPos(contact);
            arrow.setDeltaMovement(0, 0, 1);
            helper.assertTrue(helper.getLevel().addFreshEntity(arrow), "the real mod arrow must enter the world");
            // Protected in our own package: exercise the real native hit/attachment implementation.
            arrow.onHitEntity(new EntityHitResult(probe.tip, contact));
            CompoundTag saved = new CompoundTag();
            arrow.addAdditionalSaveData(saved);
            helper.assertTrue(saved.hasUUID("AttachedTarget") && saved.getUUID("AttachedTarget").equals(probe.body.getUUID()),
                "an arrow must persist the parent's indexed UUID instead of its nested hitbox UUID");

            int remaining = NetheriteArrowItem.remaining(arrow);
            Vec3 shift = new Vec3(3, 2, 1);
            probe.reorder();
            probe.tip.setPos(probe.tip.position().add(shift));
            arrow.tick();
            helper.assertTrue(arrow.position().distanceToSqr(contact.add(shift)) < 1e-6,
                "the arrow must retain its exact contact offset while following the reordered moving part");
            helper.assertTrue(NetheriteArrowItem.consumeBlast(arrow) && NetheriteArrowItem.remaining(arrow) == remaining - 1,
                "a part-attached physical arrow must retain normal repeated-blast durability");

            Vec3 beforeReload = arrow.position();
            CompoundTag persisted = arrow.saveWithoutId(new CompoundTag());
            arrow.discard();
            arrow = new NetheriteArrowEntity(ModItems.NETHERITE_ARROW_ENTITY.get(), helper.getLevel());
            arrow.load(persisted);
            probe.arrow = arrow;
            helper.assertTrue(helper.getLevel().addFreshEntity(arrow), "the saved physical arrow must reload into the same world");
            arrow.tick();
            helper.assertTrue(arrow.position().distanceToSqr(beforeReload) < 1e-6
                    && NetheriteArrowItem.remaining(arrow) == remaining - 1,
                "save/reload must preserve the part attachment offset and spent blast charge");

            Vec3 beforePartLoss = arrow.position();
            probe.tip.setBoundingBox(new AABB(probe.tip.position(), probe.tip.position()));
            arrow.tick();
            helper.assertTrue(arrow.position().distanceToSqr(beforePartLoss) < 1e-6,
                "a zero-size detached segment must transfer the attachment to its root without teleporting the arrow");
            CompoundTag rootAttachment = new CompoundTag();
            arrow.addAdditionalSaveData(rootAttachment);
            helper.assertTrue(rootAttachment.hasUUID("AttachedTarget")
                    && rootAttachment.getUUID("AttachedTarget").equals(probe.body.getUUID()),
                "losing a part must retain the still-living body's attachment");
            Vec3 rootShift = new Vec3(2, 0, -1);
            probe.body.setPos(probe.body.position().add(rootShift));
            arrow.tick();
            helper.assertTrue(arrow.position().distanceToSqr(beforePartLoss.add(rootShift)) < 1e-6,
                "after its original part disappears, the arrow must follow subsequent root movement");
            probe.body.discard();
            arrow.tick();
            CompoundTag detached = new CompoundTag();
            arrow.addAdditionalSaveData(detached);
            helper.assertFalse(detached.hasUUID("AttachedTarget"),
                "removing the real parent must release the same arrow instead of leaving an immortal attachment");
            helper.assertFalse(arrow.isRemoved(), "a released nonempty arrow must remain available for pickup");
            helper.assertTrue(NetheriteArrowItem.remaining(arrow) == remaining - 1,
                "release from a removed parent must not repair arrow blast charges");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void lethalOrdinaryHitStopsAndReleasesPhysicalArrow(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 175)) {
            Pig victim = new Pig(EntityType.PIG, helper.getLevel());
            victim.setNoAi(true);
            victim.setNoGravity(true);
            victim.setPos(probe.origin.add(4, 0, 0));
            victim.setHealth(1);
            AABB cleanupArea = victim.getBoundingBox().inflate(2);
            try {
                helper.assertTrue(helper.getLevel().addFreshEntity(victim), "the ordinary nonmultipart victim must enter the world");
                NetheriteArrowEntity arrow = new NetheriteArrowEntity(helper.getLevel(), probe.player,
                    new ItemStack(ModItems.NETHERITE_ARROW.get()), null);
                probe.arrow = arrow;
                helper.assertTrue(NetheriteArrowItem.consumeBlast(arrow), "the test arrow must start with one spent charge");
                int remaining = NetheriteArrowItem.remaining(arrow);
                Vec3 contact = victim.getBoundingBox().getCenter();
                arrow.setPos(contact);
                arrow.setDeltaMovement(0, 0, 1.5);
                helper.assertTrue(helper.getLevel().addFreshEntity(arrow), "the lethal physical arrow must enter the world");
                arrow.onHitEntity(new EntityHitResult(victim, contact));
                helper.assertFalse(victim.isAlive(), "the real native arrow hit must kill the low-health ordinary victim");
                helper.assertFalse(arrow.isRemoved(), "native successful-hit discard must still retain this physical arrow");
                helper.assertTrue(arrow.getDeltaMovement().lengthSqr() < 1e-12,
                    "a lethal hit must stop the arrow immediately, even though its parent is already dead");
                arrow.tick();
                arrow.tick();
                helper.assertFalse(arrow.isRemoved(), "release after the lethal hit must keep the remaining arrow available for pickup");
                helper.assertTrue(Math.abs(arrow.getX() - contact.x) < 1e-6
                        && Math.abs(arrow.getZ() - contact.z) < 1e-6
                        && Math.abs(arrow.getDeltaMovement().x) < 1e-8
                        && Math.abs(arrow.getDeltaMovement().z) < 1e-8
                        && arrow.getY() <= contact.y + 1e-6,
                    "the released arrow may fall naturally but must not resume its old forward flight");
                CompoundTag released = new CompoundTag();
                arrow.addAdditionalSaveData(released);
                helper.assertFalse(released.hasUUID("AttachedTarget"), "a dead ordinary victim must no longer hold the arrow attachment");
                helper.assertTrue(NetheriteArrowItem.remaining(arrow) == remaining,
                    "lethal-hit release must preserve the previously spent blast charge");
            } finally {
                victim.discard();
                for (Entity drop : helper.getLevel().getEntities((Entity)null, cleanupArea,
                        entity -> entity instanceof ItemEntity || entity instanceof ExperienceOrb)) drop.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void restorationUsesOneParentHealthRecord(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 290)) {
            CompoundTag state = State.of(probe.player).tag();
            state.putInt("power", Power.RESTORATION.ordinal());
            state.putInt("mode", 0);
            probe.body.setHealth(40);
            RestorationService.recordTarget(probe.player, probe.tip);
            var records = state.getCompound("records");
            helper.assertTrue(records.getList(probe.body.getUUID().toString(), Tag.TAG_COMPOUND).size() == 1
                    && !records.contains(probe.tip.getUUID().toString()),
                "recording a nested part must save the real parent's health exactly once");
            probe.body.setHealth(10);
            RestorationService.castTarget(probe.player, probe.other);
            helper.assertTrue(probe.body.getHealth() == 40,
                "restoring through another part of the same creature must restore the saved parent health");
            helper.assertTrue(records.getList(probe.body.getUUID().toString(), Tag.TAG_COMPOUND).isEmpty(),
                "the shared parent record must be consumed once");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void momentumTargetsParentInsteadOfUntickedPart(GameTestHelper helper) {
        try (Probe probe = new Probe(helper, 320)) {
            CompoundTag state = State.of(probe.player).tag();
            state.putInt("power", Power.MOMENTUM.ordinal());
            state.putInt("route", 1);
            state.putInt("mode", 0);
            probe.body.setPos(probe.origin.add(6, 0, 0));
            probe.arm.setPos(probe.origin.add(6, 0, 1));
            probe.other.setPos(probe.origin.add(6, 0, -1));
            probe.tip.setPos(probe.origin.add(0, 1.2, 0));
            probe.player.setPos(probe.origin.add(0, 0, -2));
            probe.player.setYRot(0);
            probe.player.setXRot(0);
            helper.assertTrue(Targeting.entity(probe.player) == probe.tip,
                "the actual contact ray must select the nested part rather than the distant parent");
            double energy = State.of(probe.player).energy();
            MomentumService.cast(probe.player);
            helper.assertTrue(probe.body.getDeltaMovement().lengthSqr() > .001
                    && probe.body.getPersistentData().contains("conceptpowers_momentum"),
                "the real body must receive velocity and its tick-based momentum budget");
            helper.assertTrue(probe.tip.getDeltaMovement().lengthSqr() == 0
                    && !probe.tip.getPersistentData().contains("conceptpowers_momentum"),
                "the unindexed part must not hold ineffective velocity or ability state");
            helper.assertTrue(Math.abs(State.of(probe.player).energy() - (energy - Balance.LIGHT_COST[0])) < 1e-7,
                "a valid multipart push must pay once");
        }
        helper.succeed();
    }

    private record Blast(Vec3 center, long tick) {}

    private static final class Probe implements AutoCloseable {
        final GameTestHelper helper;
        final ServerPlayer player;
        final Body body;
        final TestPart arm, tip, other;
        final Vec3 origin;
        final PartEntity<?>[] originallyTracked;
        final List<Blast> blasts = new ArrayList<>();
        final AABB observationArea;
        final Consumer<ExplosionEvent.Detonate> listener = this::observe;
        NetheriteArrowEntity arrow;
        long armedAt;
        boolean closed;

        Probe(GameTestHelper helper, int height) {
            this.helper = helper;
            origin = helper.absoluteVec(new Vec3(3, height, 3));
            observationArea = new AABB(origin, origin).inflate(14, 10, 14);
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "multipart-test"));
            player.setPos(origin.add(0, 0, -3));
            player.setNoGravity(true);
            player.setInvulnerable(true);
            CompoundTag state = State.of(player).tag();
            state.putInt("power", Power.EXPLOSION.ordinal());
            state.putInt("strength", 0);
            state.putBoolean("terrain", false);
            state.putDouble("energy", 100);
            body = new Body(helper.getLevel());
            arm = new TestPart(body, 1);
            tip = new TestPart(arm, 2);
            other = new TestPart(body, 1);
            arm.children = new PartEntity<?>[]{tip};
            // NeoForge indexes the flat list; nested parent links still model a mod hierarchy.
            body.parts = new PartEntity<?>[]{arm, tip, other};
            originallyTracked = body.parts.clone();
            body.setPos(origin);
            for (PartEntity<?> part : body.parts) part.setPos(origin);
            helper.assertTrue(helper.getLevel().addFreshEntity(body), "the test multipart body must enter the world");
            NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class, listener);
        }

        void reorder() { body.parts = new PartEntity<?>[]{other, arm, tip}; }

        void contact(Entity target, int mode) {
            CompoundTag state = State.of(player).tag();
            state.putInt("mode", mode);
            state.putLong("blastPendingUntil", State.now(player) + 200);
            armedAt = State.now(player);
            NeoForge.EVENT_BUS.post(new AttackEntityEvent(player, target));
        }

        List<CompoundTag> bombs() {
            List<CompoundTag> result = new ArrayList<>();
            var bombs = BombData.get(helper.getLevel()).bombs;
            for (int i = 0; i < bombs.size(); i++) {
                CompoundTag bomb = bombs.getCompound(i);
                if (bomb.hasUUID("owner") && bomb.getUUID("owner").equals(player.getUUID())) result.add(bomb);
            }
            return result;
        }

        void observe(ExplosionEvent.Detonate event) {
            if (!closed && event.getLevel() == helper.getLevel() && observationArea.contains(event.getExplosion().center()))
                blasts.add(new Blast(event.getExplosion().center(), State.now(player)));
        }

        void after(long ticks, Runnable action) { helper.runAfterDelay(ticks, () -> checked(action)); }
        void checked(Runnable action) {
            if (closed) return;
            try { action.run(); }
            catch (RuntimeException | Error error) { close(); throw error; }
        }
        void finish(Runnable assertions) {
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
            if (arrow != null) arrow.discard();
            // The world registered this original flat set; replacement fixtures were not separately joined.
            body.parts = originallyTracked;
            body.discard();
            ShotVolley.invalidate(player);
            player.discard();
        }
    }

    /** Uses vanilla pig registration/attributes while exercising the standard multipart extension. */
    private static final class Body extends Pig {
        PartEntity<?>[] parts = new PartEntity<?>[0];
        int damageCalls;
        float lastDamage;
        Body(Level level) {
            super(EntityType.PIG, level);
            setNoAi(true);
            setNoGravity(true);
            setSilent(true);
            getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
            setHealth(1000);
        }
        @Override public boolean isMultipartEntity() { return true; }
        @Override public PartEntity<?>[] getParts() { return parts; }
        @Override public boolean hurt(DamageSource source, float amount) {
            damageCalls++;
            lastDamage = amount;
            return super.hurt(source, amount);
        }
    }

    private static final class TestPart extends PartEntity<Entity> {
        PartEntity<?>[] children = new PartEntity<?>[0];
        final float damageMultiplier;
        int damageCalls;
        TestPart(Entity parent, float multiplier) {
            super(parent);
            damageMultiplier = multiplier;
        }
        @Override public PartEntity<?>[] getParts() { return children; }
        @Override public boolean isMultipartEntity() { return children != null && children.length > 0; }
        @Override public EntityDimensions getDimensions(Pose pose) { return EntityDimensions.scalable(1, 1); }
        @Override public boolean isPickable() { return true; }
        @Override public boolean hurt(DamageSource source, float amount) {
            damageCalls++;
            return getParent().hurt(source, amount * damageMultiplier);
        }
        @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
        @Override protected void readAdditionalSaveData(CompoundTag tag) {}
        @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    }
}
