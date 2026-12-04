package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class PayloadContactGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "arrow_pickup_data"), PayloadContactGameTests::arrowPickupData);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "payload_contact"), PayloadContactGameTests::payloadContact);
        });
    }

    private static NetheriteArrowEntity fired(GameTestHelper test, ItemStack stack) {
        return new NetheriteArrowEntity(test.getLevel(), 0, 0, 0, stack.copyWithCount(1));
    }

    public static void arrowPickupData(GameTestHelper test) {
        var item = ModItems.NETHERITE_ARROW.get();
        var fresh = new ItemStack(item);
        test.assertTrue(ItemStack.isSameItemSameComponents(fresh, fired(test, fresh).getPickupItem()),
            "An unfired charge counter must not split recovered and freshly crafted stacks");
        var oldArrow = fresh.copy();
        var oldCounter = new CompoundTag();
        oldCounter.putInt(NetheriteArrowItem.BLASTS, 10);
        ItemData.put(oldArrow, oldCounter);
        test.assertTrue(ItemStack.isSameItemSameComponents(fresh, fired(test, oldArrow).getPickupItem()),
            "Explicit ten-charge stacks from previous saves normalize on pickup");
        var holder = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "ArrowPickup"));
        item.inventoryTick(oldArrow, test.getLevel(), holder, null);
        test.assertTrue(ItemStack.isSameItemSameComponents(fresh, oldArrow), "Old carried stacks must also merge without re-firing");
        var named = fresh.copy();
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Arrow of Echoes"));
        var custom = new CompoundTag();
        custom.putString("other_mod_data", "keep");
        ItemData.put(named, custom);
        var oldNamed = named.copy();
        custom.putInt(NetheriteArrowItem.BLASTS, 10);
        ItemData.put(oldNamed, custom);
        var arrow = fired(test, oldNamed);
        test.assertTrue(ItemStack.isSameItemSameComponents(named, arrow.getPickupItem()), "Normalization must keep names and unrelated custom data");
        NetheriteArrowItem.consumeBlast(arrow);
        var spent = arrow.getPickupItem();
        var next = fired(test, spent).getPickupItem();
        test.assertTrue(!ItemStack.isSameItemSameComponents(named, spent) && ItemStack.isSameItemSameComponents(next, spent)
            && NetheriteArrowItem.remaining(next) == 9 && "keep".equals(ItemData.get(next).getStringOr("other_mod_data", ""))
            && named.getHoverName().equals(next.getHoverName()), "Nine-charge arrows must retain count, name, and custom data after re-firing");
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

    public static void payloadContact(GameTestHelper test) {
        var level = test.getLevel();
        var blaster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BlastContact"));
        var restorer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "RecordContact"));
        var online = online(test);
        var ignored = test.spawn(EntityTypes.COW, 1, 2, 1);
        var accepted = test.spawn(EntityTypes.COW, 2, 2, 1);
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
            var blast = new Snowball(EntityTypes.SNOWBALL, level);
            blast.setPos(blaster.getEyePosition());
            blast.setOwner(blaster);
            var record = new Snowball(EntityTypes.SNOWBALL, level);
            record.setOwner(restorer);
            record.setPos(restorer.getEyePosition());
            var data = new CompoundTag();
            data.store("caster", net.minecraft.core.UUIDUtil.CODEC, restorer.getUUID());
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
            var reflected = new Snowball(EntityTypes.SNOWBALL, level);
            reflected.setPos(blast.position());
            reflected.setOwner(blaster);
            reflected.getPersistentData().putBoolean("blastPayload", true);
            explosions.impact(new ProjectileImpactEvent(reflected, real));
            reflected.setOwner(restorer);
            var reflectedRecord = new Snowball(EntityTypes.SNOWBALL, level);
            reflectedRecord.setOwner(restorer);
            reflectedRecord.getPersistentData().put("conceptpowersRestorePayload", data.copy());
            restoration.payloadImpact(new ProjectileImpactEvent(reflectedRecord, real));
            reflectedRecord.setOwner(blaster);
            var distant = new Snowball(EntityTypes.SNOWBALL, level);
            distant.setOwner(blaster);
            distant.setPos(blaster.position().add(500, 0, 0));
            distant.getPersistentData().putBoolean("blastPayload", true);
            explosions.impact(new ProjectileImpactEvent(distant, new EntityHitResult(ignored)));
            var protectedContact = new Snowball(EntityTypes.SNOWBALL, level);
            protectedContact.setOwner(blaster);
            protectedContact.setPos(blast.position());
            protectedContact.getPersistentData().putBoolean("blastPayload", true);
            var guard = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "GuardContact"));
            guard.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            guard.setPos(blast.position());
            explosions.impact(new ProjectileImpactEvent(protectedContact, new EntityHitResult(guard)));
            test.runAfterDelay(4, () -> {
                try {
                    var stacks = State.of(restorer).tag().getCompoundOrEmpty("records");
                    var saved = stacks.getListOrEmpty(accepted.getStringUUID());
                    test.assertTrue(!stacks.contains(ignored.getStringUUID()) && saved.size() == 1 && saved.getCompoundOrEmpty(0).getFloatOr("value", -1F) == before,
                        "Exactly one accepted hit must preserve pre-impact health");
                    var bombs = BombData.get(level).bombs;
                    int count = 0;
                    for (var tag : bombs) {
                        if (tag instanceof CompoundTag bomb && blaster.getUUID().equals(bomb.read("owner", net.minecraft.core.UUIDUtil.CODEC).orElse(null))) {
                            count++;
                            test.assertTrue(accepted.getUUID().equals(bomb.read("target", net.minecraft.core.UUIDUtil.CODEC).orElse(null)), "Only the first accepted target may carry the fuse");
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
                    bombData.bombs.removeIf(tag -> tag instanceof CompoundTag bomb && blaster.getUUID().equals(bomb.read("owner", net.minecraft.core.UUIDUtil.CODEC).orElse(null)));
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
