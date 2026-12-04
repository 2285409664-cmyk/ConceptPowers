package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MemoryBottleGameTests {
    @GameTest(template = "volley_empty")
    public static void sealingCommitsOneBottleAtEveryDestination(GameTestHelper test) {
        checkSealing(test, false, false, false);
        checkSealing(test, false, true, false);
        checkSealing(test, true, false, true);
        test.succeed();
    }

    private static void checkSealing(GameTestHelper test, boolean creative, boolean cancelToss, boolean cancelJoin) {
        var level = test.getLevel();
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "SealTest"));
        player.moveTo(test.absolutePos(new BlockPos(1, 2, 1)), 0, 0);
        player.getAbilities().instabuild = creative;
        var state = State.of(player).tag();
        state.putInt("power", Power.RESTORATION.ordinal());
        player.setHealth(14);
        RestorationService.recordTarget(player, player);
        player.setHealth(17);
        RestorationService.recordTarget(player, player);
        var records = state.getCompound("records").getList(player.getStringUUID(), 10);
        var newest = records.getCompound(1).copy();
        var inv = player.getInventory();
        for (int i = 0; i < inv.items.size(); i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        var empty = new ItemStack(ModItems.MEMORY_BOTTLE.get(), 2);
        empty.setHoverName(Component.literal("Sealed " + player.getUUID()));
        empty.getOrCreateTag().putUUID("othermod:stamp", player.getUUID());
        player.setItemInHand(InteractionHand.OFF_HAND, empty);
        var expected = empty.copyWithCount(1);
        var bottleData = ItemData.get(expected);
        bottleData.put(RestorationService.BOTTLE_RECORD, newest);
        ItemData.put(expected, bottleData);
        var returns = MemoryBottleReturns.get(level);
        int[] tosses = {0}, joins = {0};
        Consumer<ItemTossEvent> toss = event -> {
            if (event.getPlayer() != player) return;
            tosses[0]++;
            // Access both inputs again during the synchronous permission callback.
            RestorationService.record(player);
            inv.setItem(7, ItemStack.EMPTY);
            returns.deliver(player);
            test.assertTrue(inv.getItem(7).isEmpty(), "Sealed bottle must remain reserved during its toss");
            inv.setItem(7, new ItemStack(Items.STONE, 64));
            if (cancelToss) event.setCanceled(true);
        };
        Consumer<EntityJoinLevelEvent> join = event -> {
            if (!(event.getEntity() instanceof ItemEntity drop) || !ItemStack.isSameItemSameTags(drop.getItem(), expected)) return;
            joins[0]++;
            if (cancelJoin) {
                drop.setItem(new ItemStack(Items.DIRT));
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ItemTossEvent.class, toss);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, join);
        try {
            RestorationService.record(player);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(toss);
            MinecraftForge.EVENT_BUS.unregister(join);
        }
        boolean veto = cancelToss || cancelJoin;
        var drops = level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(4),
            drop -> ItemStack.isSameItemSameTags(drop.getItem(), expected));
        test.assertTrue(tosses[0] == 1 && joins[0] == (cancelToss ? 0 : 1)
                && empty.getCount() == 1 && records.size() == 1 && records.getCompound(0).getFloat("value") == 14
                && drops.size() == (veto ? 0 : 1) && savedCount(returns, player.getUUID()) == (veto ? 1 : 0),
            "Sealing a stack in a full bag must commit one newest record and one bottle, including in creative");
        inv.setItem(7, ItemStack.EMPTY);
        returns.deliver(player);
        returns.deliver(player);
        test.assertTrue(count(player, expected) == (veto ? 1 : 0) && savedCount(returns, player.getUUID()) == 0,
            "A blocked bottle must return once with its original data; an accepted drop has no refund");
        drops.forEach(ItemEntity::discard);
        // Refill the only free slot. The remaining single empty bottle must transform in the offhand.
        inv.setItem(7, new ItemStack(Items.STONE, 64));
        RestorationService.record(player);
        var last = player.getOffhandItem();
        test.assertTrue(last.getCount() == 1 && ItemData.get(last).getCompound(RestorationService.BOTTLE_RECORD).getFloat("value") == 14
                && last.getHoverName().equals(empty.getHoverName()) && !AbilitySnapshot.forPlayer(player).getBoolean("hasRecords"),
            "The last bottle may be filled in its full-bag offhand and must clear the last record immediately");
        player.discard();
    }

    @GameTest(template = "volley_empty")
    public static void emptyStacksDoNotTriggerCategoryConfirmation(GameTestHelper test) {
        var player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "StackTest"));
        var state = State.of(player).tag();
        state.putInt("power", Power.RESTORATION.ordinal());
        RestorationService.cast(player);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ModItems.MEMORY_BOTTLE.get()));
        RestorationService.record(player);
        test.assertTrue(!state.contains("records") && !AbilitySnapshot.forPlayer(player).getBoolean("hasRecords"),
            "Restoring or sealing without a record must not create a persisted stack or request confirmation");
        var old = new CompoundTag();
        old.put(UUID.randomUUID().toString(), new ListTag());
        state.put("records", old);
        test.assertTrue(!AbilitySnapshot.forPlayer(player).getBoolean("hasRecords"), "An old empty record key must be ignored");
        var target = test.spawn(EntityType.COW, 2, 2, 2);
        RestorationService.recordTarget(player, target);
        RestorationService.recordTarget(player, player);
        target.setHealth(1);
        RestorationService.castTarget(player, target);
        test.assertTrue(!old.contains(target.getStringUUID()) && AbilitySnapshot.forPlayer(player).getBoolean("hasRecords"),
            "Consuming the last target record must leave other targets' records available");
        old.getList(player.getStringUUID(), 10).getCompound(0).putLong("expires", State.now(player));
        test.assertTrue(!AbilitySnapshot.forPlayer(player).getBoolean("hasRecords"), "An expired stack must not trigger confirmation");
        RestorationService.cast(player);
        test.assertTrue(!old.contains(player.getStringUUID()), "An emptied, expired stack must be removed immediately");
        player.discard();
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void rejectedDropRefundsOnceAcrossLogoutAndReload(GameTestHelper test) {
        var level = test.getLevel();
        var profile = new GameProfile(UUID.randomUUID(), "BottleRefund");
        var caster = new FakePlayer(level, profile);
        var reflector = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "Reflector"));
        var intended = test.spawn(EntityType.COW, 1, 2, 1);
        var wrong = test.spawn(EntityType.PIG, 2, 2, 1);
        caster.setPos(intended.position());
        State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
        RestorationService.recordTarget(caster, intended);
        var record = State.of(caster).tag().getCompound("records").getList(intended.getStringUUID(), 10).getCompound(0);
        var original = new ItemStack(ModItems.MEMORY_BOTTLE.get());
        original.setHoverName(Component.literal("Returned medicine"));
        original.getOrCreateTag().putUUID("othermod:stamp", caster.getUUID());
        var data = new CompoundTag();
        data.put(RestorationService.BOTTLE_RECORD, record.copy());
        ItemData.put(original, data);
        var online = onlinePlayers(test);
        online.put(caster.getUUID(), caster);
        online.put(reflector.getUUID(), reflector);
        Snowball[] inFlight = {null};
        int[] drops = {0};
        boolean[] veto = {true};
        Consumer<EntityJoinLevelEvent> deny = event -> {
            if (!veto[0] || !(event.getEntity() instanceof ItemEntity drop) || !drop.getItem().is(original.getItem())) return;
            var mark = drop.getItem().getTag();
            if (mark == null || !mark.hasUUID("othermod:stamp") || !caster.getUUID().equals(mark.getUUID("othermod:stamp"))) return;
            drops[0]++;
            if (drops[0] == 1) {
                var nested = new ProjectileImpactEvent(inFlight[0], new EntityHitResult(intended));
                MinecraftForge.EVENT_BUS.post(nested);
                test.assertTrue(nested.isCanceled(), "An impact re-entering the active refund must stay canceled");
            }
            drop.setItem(new ItemStack(Items.DIRT));
            event.setCanceled(true);
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, deny);
        try {
            intended.setHealth(1);
            var flight = throwBottle(test, caster, original);
            flight.setOwner(reflector);
            inFlight[0] = flight;
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(flight, new EntityHitResult(wrong)));
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(flight, new EntityHitResult(wrong)));
            test.assertTrue(flight.isRemoved() && drops[0] == 1 && intended.getHealth() == 1
                    && count(caster, original) == 1 && count(reflector, original) == 0,
                "Vetoed drop must restore the complete original to its thrower exactly once, even after reflection");
            caster.getInventory().clearContent();
            flight = throwBottle(test, caster, original);
            var oldFlight = flight.saveWithoutId(new CompoundTag());
            flight.discard();
            online.remove(caster.getUUID());
            var loaded = new Snowball(EntityType.SNOWBALL, level);
            loaded.load(oldFlight);
            // Older saves identify their original thrower only through vanilla's serialized Owner.
            loaded.getPersistentData().remove(MemoryBottleReturns.THROWER);
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(loaded, new EntityHitResult(wrong)));
            test.assertTrue(loaded.isRemoved() && drops[0] == 2 && count(caster, original) == 0,
                "An offline player must not receive a refund in a stale inventory");

            var later = original.copy();
            later.setHoverName(Component.literal("Second medicine"));
            var second = new Snowball(EntityType.SNOWBALL, level);
            second.load(oldFlight);
            second.setItem(later);
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(second, new EntityHitResult(wrong)));
            var storage = level.getServer().overworld().getDataStorage();
            var saved = MemoryBottleReturns.get(level).save(new CompoundTag());
            storage.set("conceptpowers_bottle_returns", MemoryBottleReturns.load(saved));
            var reconnect = new FakePlayer(level.getServer().getLevel(Level.NETHER), profile);
            online.put(reconnect.getUUID(), reconnect);
            reconnect.getAbilities().instabuild = true;
            var inventory = reconnect.getInventory();
            for (int i = 0; i < inventory.items.size(); i++)
                inventory.setItem(i, new ItemStack(Items.STONE, 64));
            var returns = MemoryBottleReturns.get(reconnect.serverLevel());
            returns.deliver(reconnect);
            test.assertTrue(count(reconnect, original) == 0 && savedCount(returns, caster.getUUID()) == 2,
                "A full creative inventory must leave the refund saved");
            inventory.setItem(13, later.copy());
            returns.deliver(reconnect);
            test.assertTrue(count(reconnect, later) == 2 && savedCount(returns, caster.getUUID()) == 1,
                "A later mergeable stack must not be blocked behind another pending name");
            inventory.setItem(12, ItemStack.EMPTY);
            returns.deliver(reconnect);
            returns.deliver(reconnect);
            test.assertTrue(count(reconnect, original) == 1 && inventory.getItem(12).getCount() == 1
                    && savedCount(returns, caster.getUUID()) == 0,
                "After reload and dimension change, freeing one slot must deliver exactly one original named bottle");
            reconnect.discard();

            oldFlight.remove("Owner");
            var orphan = new Snowball(EntityType.SNOWBALL, level);
            orphan.load(oldFlight);
            orphan.getPersistentData().remove(MemoryBottleReturns.THROWER);
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(orphan, new EntityHitResult(wrong)));
            test.assertTrue(!orphan.isRemoved(), "A blocked ground return with no recipient must keep the original flight");
            orphan.setOwner(caster);
            veto[0] = false;
            MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(orphan, new EntityHitResult(intended)));
            test.assertTrue(orphan.isRemoved() && intended.getHealth() == 1 && level.getEntitiesOfClass(ItemEntity.class,
                    caster.getBoundingBox().inflate(6), drop -> ItemStack.isSameItemSameTags(drop.getItem(), original)).size() == 1,
                "The orphan retries only its ground return; a later hit must never apply the original restoration");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(deny);
            online.remove(caster.getUUID());
            online.remove(reflector.getUUID());
            caster.discard();
            reflector.discard();
        }
        test.succeed();
    }

    private static Snowball throwBottle(GameTestHelper test, FakePlayer caster, ItemStack original) {
        var held = original.copy();
        caster.setItemInHand(InteractionHand.OFF_HAND, held);
        held.use(test.getLevel(), caster, InteractionHand.OFF_HAND);
        var flights = test.getLevel().getEntitiesOfClass(Snowball.class, caster.getBoundingBox().inflate(5),
            ball -> ball.getOwner() == caster && ball.getPersistentData().contains(RestorationService.THROWN_RECORD));
        test.assertTrue(held.isEmpty() && flights.size() == 1, "Throwing the named bottle must create one owned flight");
        return flights.get(0);
    }

    private static int count(ServerPlayer player, ItemStack original) {
        int result = 0;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++)
            if (ItemStack.isSameItemSameTags(original, inv.getItem(i))) result += inv.getItem(i).getCount();
        return result;
    }

    private static int savedCount(MemoryBottleReturns returns, UUID owner) {
        var players = returns.save(new CompoundTag()).getList("players", 10);
        for (int i = 0; i < players.size(); i++) {
            var record = players.getCompound(i);
            if (record.getUUID("owner").equals(owner)) return record.getList("bottles", 10).size();
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, ServerPlayer> onlinePlayers(GameTestHelper test) {
        try {
            var field = PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            return (Map<UUID, ServerPlayer>)field.get(test.getLevel().getServer().getPlayerList());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @GameTest(template = "volley_empty")
    public static void rejectedThrowAndRecoveredBottle(GameTestHelper test) {
        var level = test.getLevel();
        var caster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BottleThrow"));
        var target = test.spawn(EntityType.COW, 1, 2, 1);
        var wrongTarget = test.spawn(EntityType.PIG, 2, 2, 1);
        caster.setPos(target.position());
        State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
        RestorationService.recordTarget(caster, target);
        var record = State.of(caster).tag().getCompound("records")
                .getList(target.getStringUUID(), 10).getCompound(0);
        ItemStack held = new ItemStack(ModItems.MEMORY_BOTTLE.get(), 3);
        held.setHoverName(Component.literal("Field medicine"));
        held.getOrCreateTag().putString("othermod:mark", "keep");
        CompoundTag data = new CompoundTag();
        data.put(RestorationService.BOTTLE_RECORD, record.copy());
        ItemData.put(held, data);
        var original = held.copyWithCount(1);
        caster.setItemInHand(InteractionHand.OFF_HAND, held);

        Consumer<EntityJoinLevelEvent> deny = event -> {
            if (event.getEntity() instanceof Snowball ball && ball.getOwner() == caster) event.setCanceled(true);
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, deny);
        try {
            var result = held.use(level, caster, InteractionHand.OFF_HAND);
            test.assertTrue(result.getResult() == InteractionResult.FAIL && held.getCount() == 3
                    && ItemStack.isSameItemSameTags(original, held), "Rejected spawn must keep the named stack and record");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(deny);
        }

        var near = caster.getBoundingBox().inflate(4);
        test.assertTrue(level.getEntitiesOfClass(Snowball.class, near, ball -> ball.getOwner() == caster).isEmpty(),
                "A vetoed throw must leave no projectile");
        held.use(level, caster, InteractionHand.OFF_HAND);
        var balls = level.getEntitiesOfClass(Snowball.class, near, ball -> ball.getOwner() == caster);
        test.assertTrue(held.getCount() == 2 && balls.size() == 1, "An accepted throw spends exactly one item");
        var saved = balls.get(0).saveWithoutId(new CompoundTag());
        balls.get(0).discard();
        var loaded = new Snowball(EntityType.SNOWBALL, level);
        loaded.load(saved);
        loaded.setOwner(caster);
        MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(loaded, new EntityHitResult(wrongTarget)));
        MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(loaded, new EntityHitResult(wrongTarget)));
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, near,
                drop -> ItemStack.isSameItemSameTags(drop.getItem(), original));
        test.assertTrue(loaded.isRemoved() && drops.size() == 1 && drops.get(0).getItem().getCount() == 1,
                "After save/load, hitting the wrong target must return one identical bottle");
        drops.get(0).discard();

        // Legacy flights without a saved carried stack can still return their separate record.
        saved.remove("Item");
        var legacy = new Snowball(EntityType.SNOWBALL, level);
        legacy.load(saved);
        MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(legacy, new EntityHitResult(wrongTarget)));
        var fallback = level.getEntitiesOfClass(ItemEntity.class, near, drop -> drop.getItem().is(ModItems.MEMORY_BOTTLE.get())
                && ItemData.get(drop.getItem()).equals(data) && !drop.getItem().hasCustomHoverName());
        test.assertTrue(fallback.size() == 1 && fallback.get(0).getItem().getCount() == 1,
                "The legacy record must be recoverable even without a carried bottle");
        fallback.get(0).discard();

        target.setHealth(1);
        held.use(level, caster, InteractionHand.OFF_HAND);
        var last = level.getEntitiesOfClass(Snowball.class, near, ball -> ball.getOwner() == caster).get(0);
        MinecraftForge.EVENT_BUS.post(new ProjectileImpactEvent(last, new EntityHitResult(target)));
        test.assertTrue(last.isRemoved() && target.getHealth() == record.getFloat("value") && held.getCount() == 1
                && level.getEntitiesOfClass(ItemEntity.class, near, drop -> drop.getItem().is(ModItems.MEMORY_BOTTLE.get())).isEmpty(),
                "The bound target receives the restoration and no bottle is refunded");
        test.succeed();
    }
}
