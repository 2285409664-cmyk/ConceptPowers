package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Investigation of record-count loss using the real V action and server maintenance path. */
@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class RestorationRecordGameTests {
    private RestorationRecordGameTests() {}

    @GameTest(template = "volley_empty")
    public static void onlyLiveRecordsPromptForCategoryChange(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            p.action(Net.CAST_ON);
            p.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.MEMORY_BOTTLE.get()));
            p.record();
            helper.assertFalse(p.state().getCompound("records").contains(p.player.getStringUUID()),
                "Using R or checking an empty bottle with V must not create a target stack");
            helper.assertFalse(AbilitySnapshot.forPlayer(p.player).getBoolean("hasRecords"),
                "Looking for a record must leave the category-change confirmation off");

            p.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            p.record();
            p.records().getCompound(0).putLong("expires", State.now(p.player));
            p.state().getCompound("records").put(UUID.randomUUID().toString(), new ListTag());
            helper.assertFalse(AbilitySnapshot.forPlayer(p.player).getBoolean("hasRecords"),
                "A legacy empty stack and an expired stack must not count before the next maintenance tick");
            p.action(Net.CAST_ON);
            helper.assertFalse(p.state().getCompound("records").contains(p.player.getStringUUID()),
                "An expired target stack must be dropped on use");

            p.record();
            var cow = helper.spawn(EntityType.COW, 1, 2, 1);
            RestorationService.recordTarget(p.player, cow);
            p.action(Net.CAST_ON);
            helper.assertTrue(!p.state().getCompound("records").contains(p.player.getStringUUID())
                    && AbilitySnapshot.forPlayer(p.player).getBoolean("hasRecords"),
                "Popping the final self record must keep the confirmation for another target");
            RestorationService.castTarget(p.player, cow);
            helper.assertTrue(!p.state().getCompound("records").contains(cow.getStringUUID())
                    && !AbilitySnapshot.forPlayer(p.player).getBoolean("hasRecords"),
                "Restoring the final target must clear the confirmation immediately");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 2100)
    public static void selfHealthRecordsPassEightyAndReachOneThousandWithoutAHiddenCap(GameTestHelper helper) {
        Probe p = new Probe(helper);
        // At 20 TPS this exercises sustained input at ten saves a second via the real V action.
        p.afterEachTick(2048, () -> {
            if (p.player.tickCount % 2 != 0) return;
            p.record();
            int count = p.player.tickCount / 2;
            p.count(count, "saving normally must pass eighty records and keep growing");
            CompoundTag top = p.records().getCompound(count - 1);
            helper.assertTrue(top.getLong("expires") == State.now(p.player) + 24_000
                    && top.getUUID("life").equals(p.player.getPersistentData().getUUID("conceptpowersLife"))
                    && top.getUUID("target").equals(p.player.getUUID()) && top.getInt("category") == 0,
                "each V press must save a full-day record for this living player");
        }, () -> {
            p.count(1024, "all 1,024 saves must still exist");
            CompoundTag before = p.state().getCompound("records").copy();
            Net.sync(p.player);
            Net.flush(p.player, false);
            RestorationService.positionMarkers(p.player);
            RestorationService.preview(p.player);
            helper.assertTrue(p.state().getCompound("records").equals(before), "HUD reads must preserve the stack");
            p.close();
            helper.succeed();
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void recordingBudgetRefillsAcrossTargetsAndKeepsSavedHistory(GameTestHelper helper) {
        Probe p = new Probe(helper);
        p.checked(() -> {
            var cow = helper.spawn(net.minecraft.world.entity.EntityType.COW, 1, 2, 1);
            for (int i = 0; i < 64; i++) p.record();
            for (int i = 0; i < 64; i++) RestorationService.recordTarget(p.player, cow);
            p.count(64, "all self records remain accessible after the contacts");
            ListTag contacts = p.state().getCompound("records").getList(cow.getStringUUID(), Tag.TAG_COMPOUND);
            helper.assertTrue(contacts.size() == 64, "all 64 contacts share the remaining burst capacity");
            RestorationService.recordTarget(p.player, cow);
            helper.assertTrue(contacts.size() == 64, "the next contact must wait for a refill");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p.player));
            p.record();
            p.count(64, "reconnecting must not replenish spent capacity or erase history");
            helper.runAfterDelay(1, () -> p.checked(() -> {
                p.record();
                p.count(64, "a partial refill must not admit an extra record");
            }));
            helper.runAfterDelay(2, () -> p.checked(() -> {
                RestorationService.recordTarget(p.player, cow);
                p.record();
                p.count(64, "one replenished slot was used by a different target");
                helper.assertTrue(contacts.size() == 65, "another target gets exactly one record after two ticks");
                p.close();
                helper.succeed();
            }));
        });
    }

    @GameTest(template = "volley_empty", timeoutTicks = 10)
    public static void inputBurstPreservesReleasesAndNextTick(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            helper.assertTrue(!ActionIntake.accept(p.player, -1), "unknown actions are ignored");
            for (int i = 0; i < 12; i++)
                helper.assertTrue(ActionIntake.accept(p.player, Net.MODE), "short input bursts should be admitted");
            helper.assertTrue(!ActionIntake.accept(p.player, Net.MODE)
                    && ActionIntake.accept(p.player, Net.CAST_OFF) && !ActionIntake.accept(p.player, Net.CAST_OFF)
                    && ActionIntake.accept(p.player, Net.ROCKET_RELEASE) && ActionIntake.accept(p.player, Net.LIGHT_CANCEL),
                "key releases remain available after ordinary inputs reach their tick allowance");
            ActionIntake.nextTick(p.player);
            helper.assertTrue(ActionIntake.accept(p.player, Net.CAST_ON), "ordinary input resumes on the next tick");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 1240)
    public static void savedHealthRemainsStableForAFullMinuteWithoutFurtherRecordOrCastInput(GameTestHelper helper) {
        Probe p = new Probe(helper);
        try {
            p.loadExistingRecords(256);
            p.count(256, "initial mass recording");
            long started = State.now(p.player);
            // Even a stale held flag must not cause repeated restoration; only a fresh action may consume.
            p.state().putBoolean("castHeld", true);
            p.afterEachTick(1200, () -> {
                if (p.player.tickCount == 300) p.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                if (p.player.tickCount == 450 || p.player.tickCount == 900) p.action(Net.SECONDARY);
                if (p.player.tickCount == 600) p.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
                p.count(256, "idle ticks, attack-toggle changes and ordinary weapon swaps must retain all health records");
            }, () -> {
                helper.assertTrue(State.now(p.player) >= started + 1200,
                    "the check must span at least 1,200 real world ticks rather than just method calls");
                p.count(256, "one full minute after recording with no further V or R input");
                for (Tag entry : p.records()) helper.assertTrue(((CompoundTag)entry).getLong("expires") > State.now(p.player),
                    "all records must still be younger than their one-day expiry");
                p.close();
                helper.succeed();
            });
        } catch (RuntimeException | Error failure) {
            p.close();
            throw failure;
        }
    }

    @GameTest(template = "volley_empty", timeoutTicks = 30)
    public static void OnlyExplicitRestoreAndBottleTransferConsumeOneRecordEach(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            p.loadExistingRecords(100);
            p.action(Net.CAST_ON);
            p.action(Net.CAST_OFF);
            p.count(99, "one R cast consumes exactly one record, even if health was unchanged");
            p.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.MEMORY_BOTTLE.get()));
            p.record();
            p.count(98, "V with an empty bottle transfers one existing record instead of making a new one");
            boolean found = false;
            for (ItemStack item : p.player.getInventory().items)
                if (item.is(ModItems.MEMORY_BOTTLE.get()) && ItemData.get(item).contains("memory", Tag.TAG_COMPOUND)) found = true;
            helper.assertTrue(found, "the removed ordinary record must remain available in an actual filled bottle");
            p.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            p.record();
            p.count(99, "removing the bottle returns V to normal append behavior");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty", timeoutTicks = 40)
    public static void ExpiryRemovesOnlyExpiredEntriesAndDoesNotAgeFreshRecords(GameTestHelper helper) {
        Probe p = new Probe(helper);
        try {
            p.loadExistingRecords(100);
            long now = State.now(p.player);
            // Isolate cleanup from global time: only these deliberately old records are near expiry.
            for (int i = 0; i < 20; i++) p.records().getCompound(i).putLong("expires", now - 1);
            for (int i = 20; i < 40; i++) p.records().getCompound(i).putLong("expires", now + 5);
            helper.assertTrue(RestorationService.preview(p.player).getInt("count") == 80,
                "HUD excludes only the twenty explicitly expired records");
            p.player.tickCount = 200;
            RestorationService.tick(p.player);
            p.count(80, "pruning the expired prefix must preserve eighty fresh entries");
            helper.runAfterDelay(8, () -> p.checked(() -> {
                p.player.tickCount = 400;
                RestorationService.tick(p.player);
                p.count(60, "the next expiring group must not remove the sixty full-day records");
                for (Tag entry : p.records()) helper.assertTrue(((CompoundTag)entry).getLong("expires") == now + 24_000,
                    "pruning must not rewrite the remaining records' expiry time");
                p.close();
                helper.succeed();
            }));
        } catch (RuntimeException | Error failure) {
            p.close();
            throw failure;
        }
    }

    private static final class Probe implements AutoCloseable {
        private final GameTestHelper helper;
        private final ServerPlayer player;
        private boolean closed;

        Probe(GameTestHelper helper) {
            this.helper = helper;
            player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "record-test"));
            player.setPos(helper.absoluteVec(new Vec3(3.5, 120, 3.5)));
            player.setNoGravity(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            state().putInt("power", Power.RESTORATION.ordinal());
            state().putInt("mode", 0);
            state().putInt("route", 0);
            state().putInt("strength", 0);
            state().putLong("xp", 0);
            state().putDouble("energy", 100);
            state().remove("records");
        }
        CompoundTag state() { return State.of(player).tag(); }
        ListTag records() { return state().getCompound("records").getList(player.getUUID().toString(), Tag.TAG_COMPOUND); }
        void action(int action) { RootServices.action(player, action, 0); }
        void record() { action(Net.PREPARE); }
        void loadExistingRecords(int count) {
            record();
            CompoundTag first = records().getCompound(0);
            for (int i = 1; i < count; i++) records().add(first.copy());
        }
        void count(int expected, String message) {
            helper.assertTrue(records().size() == expected,
                message + "; stored=" + records().size() + ", expected=" + expected);
            int visible = RestorationService.preview(player).getInt("count");
            helper.assertTrue(visible == expected, message + "; HUD=" + visible + ", expected=" + expected);
        }
        void afterEachTick(int remaining, Runnable each, Runnable done) {
            helper.runAfterDelay(1, () -> checked(() -> {
                player.tickCount++;
                NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(player));
                each.run();
                if (remaining > 1) afterEachTick(remaining - 1, each, done);
                else done.run();
            }));
        }
        void checked(Runnable operation) {
            try { operation.run(); }
            catch (RuntimeException | Error failure) { close(); throw failure; }
        }
        @Override public void close() {
            if (closed) return;
            closed = true;
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            player.discard();
        }
    }
}
