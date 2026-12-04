package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class MemoryBottleGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "thrown_memory_bottle"), MemoryBottleGameTests::throwBottle);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "vetoed_memory_bottle"), MemoryBottleGameTests::vetoedDrop);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "zz_seal_record"), MemoryBottleGameTests::sealRecords);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "zz_empty_records"), MemoryBottleGameTests::emptyRecords);
        });
    }

    private static void throwBottle(GameTestHelper test) {
        var level = test.getLevel();
        var caster = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BottleThrow"));
        var target = test.spawn(EntityTypes.COW, 1, 3, 1);
        var wrong = test.spawn(EntityTypes.PIG, 2, 3, 1);
        caster.setPos(target.position());
        var state = State.of(caster);
        state.tag().putInt("power", Power.RESTORATION.ordinal());
        state.tag().putDouble("energy", 100);
        RestorationService.recordTarget(caster, target);
        CompoundTag memory = state.tag().getCompoundOrEmpty("records").getListOrEmpty(target.getStringUUID()).getCompoundOrEmpty(0);
        var data = new CompoundTag();
        data.put(RestorationService.BOTTLE_RECORD, memory.copy());
        data.putString("extra", "other mod");
        var held = new ItemStack(ModItems.MEMORY_BOTTLE.get(), 3);
        held.set(DataComponents.CUSTOM_NAME, Component.literal("Medical reserve"));
        ItemData.put(held, data);
        var original = held.copy();
        var hand = InteractionHand.OFF_HAND;
        caster.setItemInHand(hand, held);

        Consumer<EntityJoinLevelEvent> cancel = event -> {
            if (event.getEntity() instanceof Snowball ball && ball.getOwner() == caster) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, cancel);
        try {
            test.assertTrue(held.use(level, caster, hand) == InteractionResult.FAIL && held.getCount() == 3
                && ItemStack.isSameItemSameComponents(original, caster.getItemInHand(hand)),
                "Vetoed projectile creation must fail use and preserve the full stack");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
        test.assertTrue(balls(test, caster).isEmpty(), "Vetoed launches must leave no projectile");
        test.assertTrue(held.use(level, caster, hand) == InteractionResult.SUCCESS && held.getCount() == 2,
            "An accepted launch must consume exactly one bottle");
        var launched = balls(test, caster);
        test.assertTrue(launched.size() == 1, "One bottle must enter flight");
        var ball = launched.getFirst();
        var wrongHit = new EntityHitResult(wrong);
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, wrongHit));
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, wrongHit));
        var returned = drops(test, caster);
        test.assertTrue(ball.isRemoved() && returned.size() == 1 && returned.getFirst().getItem().getCount() == 1
            && ItemStack.isSameItemSameComponents(original, returned.getFirst().getItem()),
            "A wrong target must return the named original and its complete record exactly once");
        returned.getFirst().discard();

        // A projectile from an old save may retain its record but have the default snowball stack.
        var legacy = new Snowball(EntityTypes.SNOWBALL, level);
        legacy.setPos(caster.position());
        legacy.getPersistentData().put(RestorationService.THROWN_RECORD, data.copy());
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(legacy, wrongHit));
        var recovered = drops(test, caster);
        test.assertTrue(recovered.size() == 1 && ItemData.get(recovered.getFirst().getItem()).equals(data),
            "A payload-only projectile must still return one filled bottle");
        recovered.getFirst().discard();

        target.setHealth(1);
        held.use(level, caster, hand);
        var correct = balls(test, caster).getFirst();
        NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(correct, new EntityHitResult(target)));
        test.assertTrue(correct.isRemoved() && drops(test, caster).isEmpty() && held.getCount() == 1
            && target.getHealth() == memory.getFloatOr("value", -1),
            "A valid target must consume the thrown bottle and restore its bound health record");
        caster.discard();
        target.discard();
        wrong.discard();
        test.succeed();
    }

    private static List<Snowball> balls(GameTestHelper test, FakePlayer caster) {
        return test.getLevel().getEntitiesOfClass(Snowball.class, caster.getBoundingBox().inflate(3),
            ball -> !ball.isRemoved() && ball.getOwner() == caster);
    }

    private static void vetoedDrop(GameTestHelper test) {
        var level = test.getLevel();
        var server = level.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "BottleRefund");
        var caster = new FakePlayer(level, profile);
        var target = test.spawn(EntityTypes.COW, 1, 3, 1);
        var wrong = test.spawn(EntityTypes.PIG, 2, 3, 1);
        var hit = new EntityHitResult(wrong);
        caster.setPos(target.position());
        State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
        RestorationService.recordTarget(caster, target);
        var record = State.of(caster).tag().getCompoundOrEmpty("records").getListOrEmpty(target.getStringUUID()).getCompoundOrEmpty(0);
        var data = new CompoundTag();
        data.put("memory", record.copy());
        data.putString("modded_property", "preserve me");
        var bottle = new ItemStack(ModItems.MEMORY_BOTTLE.get());
        bottle.set(DataComponents.CUSTOM_NAME, Component.literal("Reserve #" + caster.getUUID()));
        ItemData.put(bottle, data);
        var online = PayloadContactGameTests.online(test);
        online.put(caster.getUUID(), caster);
        Snowball[] current = {null};
        int[] rejections = {0};
        Consumer<EntityJoinLevelEvent> deny = event -> {
            if (!(event.getEntity() instanceof ItemEntity drop) || !ItemStack.isSameItemSameComponents(drop.getItem(), bottle)) return;
            rejections[0]++;
            event.setCanceled(true);
            drop.setItem(new ItemStack(Items.DIRT));
            if (current[0] != null) {
                current[0].setOwner(wrong);
                NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(current[0], hit));
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, deny);
        var rejoined = new FakePlayer(server.getLevel(Level.NETHER), profile);
        try {
            caster.setItemInHand(InteractionHand.MAIN_HAND, bottle.copy());
            caster.getMainHandItem().use(level, caster, InteractionHand.MAIN_HAND);
            var ball = balls(test, caster).getFirst();
            current[0] = ball;
            ball.setOwner(wrong); // A deflection cannot transfer ownership of the refund.
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, hit));
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(ball, hit));
            test.assertTrue(rejections[0] == 1 && ball.isRemoved() && inInventory(caster, bottle) == 1,
                "One canceled and reentered drop must return the original components to its thrower exactly once");

            caster.setItemInHand(InteractionHand.MAIN_HAND, bottle.copy());
            caster.getMainHandItem().use(level, caster, InteractionHand.MAIN_HAND);
            current[0] = balls(test, caster).getFirst();
            caster.setGameMode(GameType.CREATIVE);
            for (int i = 0; i < caster.getInventory().getNonEquipmentItems().size(); i++)
                caster.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(current[0], hit));
            MemoryBottleReturns.claim(caster);
            test.assertTrue(current[0].isRemoved() && inInventory(caster, bottle) == 0,
                "A full creative inventory cannot report a discarded bottle as delivered");
            caster.getInventory().setItem(1, ItemStack.EMPTY);
            caster.tickCount = 20;
            new RootServices().tick(new PlayerTickEvent.Post(caster));
            test.assertTrue(inInventory(caster, bottle) == 1, "Freeing a slot must deliver the pending item on a player tick");

            // A pre-update projectile persisted only its native owner reference, which can be unresolved offline.
            current[0] = new Snowball(level, caster, bottle.copy());
            current[0].owner = EntityReference.of(caster.getUUID());
            current[0].getPersistentData().put(RestorationService.THROWN_RECORD, data.copy());
            online.remove(caster.getUUID());
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(current[0], hit));
            test.assertTrue(current[0].isRemoved() && inInventory(caster, bottle) == 1, "Offline return cannot credit the stale player object");
            var storage = server.getDataStorage();
            storage.saveAndJoin();
            try (var reload = new SavedDataStorage(server.getWorldPath(LevelResource.DATA), server.getFixerUpper(), level.registryAccess())) {
                var saved = reload.get(MemoryBottleReturns.TYPE);
                test.assertTrue(saved != null, "Offline bottles must survive on disk");
                storage.set(MemoryBottleReturns.TYPE, saved);
            }
            online.put(caster.getUUID(), rejoined);
            var services = new RootServices();
            services.login(new PlayerEvent.PlayerLoggedInEvent(rejoined));
            services.login(new PlayerEvent.PlayerLoggedInEvent(rejoined));
            test.assertTrue(inInventory(rejoined, bottle) == 1,
                "A returning player in another dimension must receive the saved original record and components exactly once");

            current[0] = new Snowball(EntityTypes.SNOWBALL, level);
            current[0].setItem(bottle.copy());
            current[0].setPos(caster.position());
            current[0].getPersistentData().put(RestorationService.THROWN_RECORD, data.copy());
            NeoForge.EVENT_BUS.post(new ProjectileImpactEvent(current[0], hit));
            test.assertTrue(!current[0].isRemoved(), "An ownerless legacy bottle must survive a ground veto");
        } finally {
            NeoForge.EVENT_BUS.unregister(deny);
            online.remove(caster.getUUID());
        }
        current[0].tickCount = 100;
        new RestorationService().retryOwnerlessBottle(new EntityTickEvent.Post(current[0]));
        var recovered = drops(test, caster);
        test.assertTrue(current[0].isRemoved() && recovered.size() == 1
            && ItemStack.isSameItemSameComponents(bottle, recovered.getFirst().getItem()), "An ownerless bottle can be recovered when drops resume");
        recovered.getFirst().discard();
        caster.discard();
        rejoined.discard();
        target.discard();
        wrong.discard();
        test.succeed();
    }

    private static boolean hasRecords(FakePlayer player) {
        return AbilitySnapshot.forPlayer(player).getBooleanOr("hasRecords", false);
    }

    private static void emptyRecords(GameTestHelper test) {
        var caster = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "NoRecords"));
        var state = State.of(caster).tag();
        state.putInt("power", Power.RESTORATION.ordinal());
        try {
            RestorationService.cast(caster);
            caster.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ModItems.MEMORY_BOTTLE.get()));
            RestorationService.record(caster);
            test.assertTrue(!state.contains("records") && !hasRecords(caster), "Empty casts and empty sealing must not create targets");
            var old = new CompoundTag();
            old.put(UUID.randomUUID().toString(), new ListTag());
            var expired = new ListTag();
            var stale = new CompoundTag();
            stale.putLong("expires", State.now(caster));
            expired.add(stale);
            old.put(UUID.randomUUID().toString(), expired);
            state.put("records", old);
            test.assertTrue(!hasRecords(caster), "Old empty and expired stacks must not prompt for confirmation");
            RestorationService.recordTarget(caster, caster);
            var bound = test.spawn(EntityTypes.COW, 1, 3, 1);
            RestorationService.recordTarget(caster, bound);
            caster.setHealth(caster.getHealth() - 1);
            RestorationService.cast(caster);
            test.assertTrue(!old.contains(caster.getStringUUID()) && hasRecords(caster),
                "Consuming one target's final record must unlink only that target");
            bound.setHealth(bound.getHealth() - 1);
            RestorationService.castTarget(caster, bound);
            test.assertTrue(!hasRecords(caster) && !old.contains(bound.getStringUUID()), "The menu must clear immediately on the final pop");
            bound.discard();
        } finally {
            caster.discard();
        }
        test.succeed();
    }

    private static void sealRecords(GameTestHelper test) {
        for (GameType mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) {
            for (String outcome : List.of("allowed", "toss_veto", "spawn_veto", "replace_hand")) {
                sealOnce(test, mode, outcome);
            }
        }
        test.succeed();
    }

    private static void sealOnce(GameTestHelper test, GameType mode, String outcome) {
        var caster = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "SealWithFullBag"));
        var inventory = caster.getInventory();
        caster.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(1, 3, 1))));
        caster.setGameMode(mode);
        State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
        for (int i = 0; i < inventory.getNonEquipmentItems().size(); i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
        boolean replace = outcome.equals("replace_hand");
        var hand = replace ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var empty = new ItemStack(ModItems.MEMORY_BOTTLE.get(), replace ? 1 : 2);
        empty.set(DataComponents.CUSTOM_NAME, Component.literal("Seal-" + caster.getUUID()));
        var custom = new CompoundTag();
        custom.putString("from_mod", "test");
        ItemData.put(empty, custom);
        caster.setItemInHand(hand, empty);
        RestorationService.recordTarget(caster, caster);
        caster.setHealth(caster.getHealth() - 2);
        RestorationService.recordTarget(caster, caster);
        var records = State.of(caster).tag().getCompoundOrEmpty("records").getListOrEmpty(caster.getStringUUID());
        var first = records.getCompoundOrEmpty(0).copy();
        var latest = records.getCompoundOrEmpty(1);
        var expected = empty.copyWithCount(1);
        var data = ItemData.get(expected);
        data.put("memory", latest.copy());
        ItemData.put(expected, data);
        int[] tosses = {0}, spawns = {0};
        Consumer<ItemTossEvent> toss = event -> {
            if (event.getPlayer() != caster) return;
            tosses[0]++;
            inventory.setItem(1, ItemStack.EMPTY);
            MemoryBottleReturns.claim(caster); // Even during a synchronous callback, the reservation has a single owner.
            RestorationService.record(caster);
            if (outcome.equals("toss_veto")) event.setCanceled(true);
        };
        Consumer<EntityJoinLevelEvent> spawn = event -> {
            if (!(event.getEntity() instanceof ItemEntity drop) || !ItemStack.isSameItemSameComponents(drop.getItem(), expected)) return;
            spawns[0]++;
            if (outcome.equals("spawn_veto")) {
                drop.setItem(new ItemStack(Items.DIRT));
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(ItemTossEvent.class, toss);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, spawn);
        try {
            RestorationService.record(caster);
            test.assertTrue(records.size() == 1 && records.getCompoundOrEmpty(0).equals(first),
                "A seal consumes only the newest saved record, even if another listener seals again");
            test.assertTrue(tosses[0] == (replace ? 0 : 1) && spawns[0] == (replace || outcome.equals("toss_veto") ? 0 : 1),
                "Creative and survival must honor both toss and spawn vetoes exactly once");
            boolean ground = outcome.equals("allowed");
            var drops = drops(test, caster).stream().filter(d -> ItemStack.isSameItemSameComponents(d.getItem(), expected)).toList();
            test.assertTrue(drops.size() == (ground ? 1 : 0), "A normal overflow lands once; canceled overflow has no drop");
            if (!replace) test.assertTrue(empty.getCount() == 1 && ItemData.get(empty).getCompound("memory").isEmpty(),
                "Sealing only consumes one empty bottle");
            MemoryBottleReturns.claim(caster);
            MemoryBottleReturns.claim(caster);
            test.assertTrue(inInventory(caster, expected) == (ground ? 0 : 1),
                "A reservation or in-place hand fill preserves components and recorded expiry exactly once");
            if (replace) test.assertTrue(ItemStack.isSameItemSameComponents(expected, caster.getItemInHand(hand)),
                "A single empty bottle in a full offhand inventory is converted in place");
            drops.forEach(ItemEntity::discard);
        } finally {
            NeoForge.EVENT_BUS.unregister(spawn);
            NeoForge.EVENT_BUS.unregister(toss);
            caster.discard();
        }
    }

    private static int inInventory(FakePlayer player, ItemStack bottle) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            var stack = player.getInventory().getItem(i);
            if (ItemStack.isSameItemSameComponents(stack, bottle)) total += stack.getCount();
        }
        return total;
    }

    private static List<ItemEntity> drops(GameTestHelper test, FakePlayer caster) {
        return test.getLevel().getEntitiesOfClass(ItemEntity.class, caster.getBoundingBox().inflate(3),
            drop -> !drop.isRemoved() && drop.getItem().is(ModItems.MEMORY_BOTTLE.get()));
    }
}
