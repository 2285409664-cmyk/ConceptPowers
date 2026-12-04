package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class PayloadContactGameTests {

    private static NetheriteArrowEntity fired(GameTestHelper test, ItemStack stack) {
        return new NetheriteArrowEntity(test.getLevel(), 0, 0, 0, stack.copyWithCount(1));
    }

    @GameTest(template = "volley_empty")
    public static void arrowPickupData(GameTestHelper test) {
        var item = ModItems.NETHERITE_ARROW.get();
        var fresh = new ItemStack(item);
        test.assertTrue(ItemStack.isSameItemSameTags(fresh, fired(test, fresh).getPickupItem()),
            "An unfired charge counter must not split recovered and freshly crafted stacks");
        var oldArrow = fresh.copy();
        var oldCounter = new CompoundTag();
        oldCounter.putInt(NetheriteArrowItem.BLASTS, 10);
        ItemData.put(oldArrow, oldCounter);
        test.assertTrue(ItemStack.isSameItemSameTags(fresh, fired(test, oldArrow).getPickupItem()),
            "Explicit ten-charge stacks from previous saves normalize on pickup");
        var holder = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "ArrowPickup"));
        item.inventoryTick(oldArrow, test.getLevel(), holder, 0, false);
        test.assertTrue(ItemStack.isSameItemSameTags(fresh, oldArrow), "Old carried stacks must also merge without re-firing");
        var named = fresh.copy();
        named.setHoverName(Component.literal("Arrow of Echoes"));
        var custom = new CompoundTag();
        custom.putString("other_mod_data", "keep");
        ItemData.put(named, custom);
        var oldNamed = named.copy();
        custom.putInt(NetheriteArrowItem.BLASTS, 10);
        ItemData.put(oldNamed, custom);
        var arrow = fired(test, oldNamed);
        test.assertTrue(ItemStack.isSameItemSameTags(named, arrow.getPickupItem()), "Normalization must keep names and unrelated custom data");
        NetheriteArrowItem.consumeBlast(arrow);
        var spent = arrow.getPickupItem();
        var next = fired(test, spent).getPickupItem();
        test.assertTrue(!ItemStack.isSameItemSameTags(named, spent) && ItemStack.isSameItemSameTags(next, spent)
            && NetheriteArrowItem.remaining(next) == 9 && "keep".equals(ItemData.get(next).getString("other_mod_data"))
            && named.getHoverName().equals(next.getHoverName()), "Nine-charge arrows must retain count, name, and custom data after re-firing");
        test.succeed();
    }

    // NeoForge 47's earlier ABI does not declare the result enum. Exercise the later
    // Forge contract through the same optional public accessor the production code reads.
    public enum TestImpactResult { DEFAULT, SKIP_ENTITY, STOP_AT_CURRENT, STOP_AT_CURRENT_NO_DAMAGE }
    public static final class ResultImpact extends ProjectileImpactEvent {
        private final TestImpactResult result;
        ResultImpact(net.minecraft.world.entity.projectile.Projectile shot, net.minecraft.world.phys.HitResult hit,
                     TestImpactResult result) {
            super(shot, hit);
            this.result = result;
        }
        public TestImpactResult getImpactResult() { return result; }
    }

    @GameTest(template = "volley_empty")
    public static void forgeImpactResults(GameTestHelper test) {
        var cow = test.spawn(EntityType.COW, 1, 2, 1);
        var entity = new EntityHitResult(cow);
        var block = new net.minecraft.world.phys.BlockHitResult(cow.position(), net.minecraft.core.Direction.UP, cow.blockPosition(), false);
        var arrow = fired(test, new ItemStack(ModItems.NETHERITE_ARROW.get()));
        var snowball = new Snowball(EntityType.SNOWBALL, test.getLevel());
        for (TestImpactResult result : TestImpactResult.values()) {
            var entityContact = new ResultImpact(arrow, entity, result);
            boolean hitEntity = result == TestImpactResult.DEFAULT || result == TestImpactResult.STOP_AT_CURRENT;
            boolean hitBlock = result != TestImpactResult.STOP_AT_CURRENT_NO_DAMAGE;
            test.assertTrue(LegacyProjectileContact.accepted(entityContact) == hitEntity
                && LegacyProjectileContact.accepted(new ResultImpact(arrow, block, result)) == hitBlock
                && LegacyProjectileContact.accepted(new ResultImpact(snowball, entity, result)) == (result == TestImpactResult.DEFAULT),
                "Forge 47 arrow and throwable semantics must match " + result);
            entityContact.setCanceled(true);
            test.assertTrue(!LegacyProjectileContact.accepted(entityContact), "Canceled events override all optional impact results");
        }
        test.succeed();
    }

    @SuppressWarnings("unchecked")
    static Map<UUID, ServerPlayer> online(GameTestHelper test) {
        try {
            var field = PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            return (Map<UUID, ServerPlayer>)field.get(test.getLevel().getServer().getPlayerList());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @GameTest(template = "volley_empty")
    public static void payloadContact(GameTestHelper test) {
        var level = test.getLevel();
        var blaster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BlastContact"));
        var restorer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RecordContact"));
        var online = online(test);
        var ignored = test.spawn(EntityType.COW, 1, 2, 1);
        var accepted = test.spawn(EntityType.COW, 2, 2, 1);
        ignored.setNoAi(true);
        ignored.setNoGravity(true);
        accepted.setNoAi(true);
        accepted.setNoGravity(true);
        blaster.setPos(accepted.position());
        restorer.setPos(accepted.position());
        State.of(blaster).tag().putInt("power", Power.EXPLOSION.ordinal());
        State.of(blaster).tag().putDouble("energy", 100);
        State.of(restorer).tag().putInt("power", Power.RESTORATION.ordinal());
        State.of(restorer).tag().putInt("mode", 0);
        online.put(restorer.getUUID(), restorer);
        try {
            var explosions = new ExplosionService();
            var restoration = new RestorationService();
            var blast = new Snowball(EntityType.SNOWBALL, level);
            blast.setPos(blaster.getEyePosition());
            blast.setOwner(blaster);
            var record = new Snowball(EntityType.SNOWBALL, level);
            record.setOwner(restorer);
            record.setPos(restorer.getEyePosition());
            var data = new CompoundTag();
            data.putUUID("caster", restorer.getUUID());
            data.putLong("expires", State.now(restorer) + 200);
            record.getPersistentData().put("conceptpowersRestorePayload", data);
            blast.getPersistentData().putBoolean("blastPayload", true);
            blast.getPersistentData().putInt("blastMode", 1);
            // A mod may cancel either before us or later at the same event priority.
            for (boolean canceledEarly : new boolean[]{true, false}) {
                var head = new EntityHitResult(ignored);
                var b = new ProjectileImpactEvent(blast, head);
                var r = new ProjectileImpactEvent(record, head);
                if (canceledEarly) { b.setCanceled(true); r.setCanceled(true); }
                explosions.impact(b);
                restoration.payloadImpact(r);
                b.setCanceled(true);
                r.setCanceled(true);
                test.assertTrue(blast.getPersistentData().contains("blastPayload") && record.getPersistentData().contains("conceptpowersRestorePayload"),
                    "Canceled surfaces must leave both payloads intact");
            }
            float before = accepted.getHealth();
            var real = new EntityHitResult(accepted);
            for (int repeat = 0; repeat < 2; repeat++) {
                explosions.impact(new ProjectileImpactEvent(blast, real));
                restoration.payloadImpact(new ProjectileImpactEvent(record, real));
            }
            accepted.setHealth(before - 3); // Native impact damage occurs after listeners return.
            var reflected = new Snowball(EntityType.SNOWBALL, level);
            reflected.setPos(blast.position());
            reflected.setOwner(blaster);
            reflected.getPersistentData().putBoolean("blastPayload", true);
            explosions.impact(new ProjectileImpactEvent(reflected, real));
            reflected.setOwner(restorer);
            var reflectedRecord = new Snowball(EntityType.SNOWBALL, level);
            reflectedRecord.setOwner(restorer);
            reflectedRecord.getPersistentData().put("conceptpowersRestorePayload", data.copy());
            restoration.payloadImpact(new ProjectileImpactEvent(reflectedRecord, real));
            reflectedRecord.setOwner(blaster);
            var distant = new Snowball(EntityType.SNOWBALL, level);
            distant.setOwner(blaster);
            distant.setPos(blaster.position().add(500, 0, 0));
            distant.getPersistentData().putBoolean("blastPayload", true);
            explosions.impact(new ProjectileImpactEvent(distant, new EntityHitResult(ignored)));
            var protectedContact = new Snowball(EntityType.SNOWBALL, level);
            protectedContact.setOwner(blaster);
            protectedContact.setPos(blast.position());
            protectedContact.getPersistentData().putBoolean("blastPayload", true);
            var guard = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "GuardContact"));
            guard.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            guard.setPos(blast.position());
            explosions.impact(new ProjectileImpactEvent(protectedContact, new EntityHitResult(guard)));
            test.runAfterDelay(4, () -> {
                try {
                    var stacks = State.of(restorer).tag().getCompound("records");
                    var saved = stacks.getList(accepted.getStringUUID(), net.minecraft.nbt.Tag.TAG_COMPOUND);
                    test.assertTrue(!stacks.contains(ignored.getStringUUID()) && saved.size() == 1 && saved.getCompound(0).getFloat("value") == before,
                        "Exactly one accepted hit must preserve pre-impact health");
                    var bombs = BombData.get(level).bombs;
                    int count = 0;
                    for (var tag : bombs) {
                        if (tag instanceof CompoundTag bomb && blaster.getUUID().equals((bomb.hasUUID("owner") ? bomb.getUUID("owner") : null))) {
                            count++;
                            test.assertTrue(accepted.getUUID().equals((bomb.hasUUID("target") ? bomb.getUUID("target") : null)), "Only the first accepted target may carry the fuse");
                        }
                    }
                    test.assertTrue(count == 1 && !distant.getPersistentData().contains("blastPayload")
                        && !protectedContact.getPersistentData().contains("blastPayload"),
                        "True hits on protected or distant targets consume the payload without arming or charging");
                    test.assertTrue(State.of(blaster).energy() == 100 - Balance.BLAST_COST[1][0] && !blast.getPersistentData().contains("blastPayload")
                        && !record.getPersistentData().contains("conceptpowersRestorePayload")
                        && !reflected.getPersistentData().contains("blastPayload") && !reflectedRecord.getPersistentData().contains("conceptpowersRestorePayload"),
                        "Each accepted contact consumes once; changing shooter must not spend the original caster's energy or record twice");
                    test.succeed();
                } finally {
                    var bombData = BombData.get(level);
                    bombData.bombs.removeIf(tag -> tag instanceof CompoundTag bomb && blaster.getUUID().equals((bomb.hasUUID("owner") ? bomb.getUUID("owner") : null)));
                    bombData.setDirty();
                    online.remove(restorer.getUUID(), restorer);
                }
            });
        } catch (RuntimeException | Error e) {
            online.remove(restorer.getUUID(), restorer);
            throw e;
        }
    }
}
