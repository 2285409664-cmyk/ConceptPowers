package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MemoryBottleSealingGameTests {
    @GameTest(template = "volley_empty")
    public static void lastOffhandBottleSealsInPlace(GameTestHelper test) {
        try (var seal = new Seal(test, 1, InteractionHand.OFF_HAND)) {
            seal.use();
            test.assertTrue(ItemStack.matches(seal.expected, seal.player.getOffhandItem()) && seal.ground().isEmpty(),
                "A single offhand bottle must keep its components and record in that hand, even with a full inventory");
            test.assertTrue(!seal.state().getCompound("records").contains(seal.player.getStringUUID())
                    && !AbilitySnapshot.forPlayer(seal.player).getBoolean("hasRecords"),
                "Sealing the only record must immediately remove the target stack and clear the menu warning");
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void sealUsesInventoryBeforeGround(GameTestHelper test) {
        try (var seal = new Seal(test, 2, InteractionHand.MAIN_HAND)) {
            seal.player.getInventory().setItem(6, ItemStack.EMPTY);
            seal.use();
            test.assertTrue(ItemStack.matches(seal.expected, seal.player.getInventory().getItem(6))
                    && seal.player.getMainHandItem().getCount() == 1 && seal.ground().isEmpty(),
                "With room, sealing one bottle from a stack must place the named filled bottle in inventory");
        }
        try (var seal = new Seal(test, 2, InteractionHand.MAIN_HAND)) {
            seal.use();
            var drops = seal.ground();
            test.assertTrue(drops.size() == 1 && ItemStack.matches(seal.expected, drops.getFirst().getItem())
                    && seal.player.getMainHandItem().getCount() == 1 && seal.records().isEmpty(),
                "With a full survival inventory the original filled bottle must be available on the ground");
            seal.player.getInventory().setItem(6, ItemStack.EMPTY);
            MemoryBottleReturns.get(seal.player.serverLevel()).deliver(seal.player);
            test.assertTrue(seal.player.getInventory().getItem(6).isEmpty(),
                "A successful ground handoff must not leave another bottle queued for delivery");
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void canceledSealingDropKeepsExactlyOneFilledBottle(GameTestHelper test) {
        for (boolean creative : new boolean[]{false, true}) {
            for (boolean cancelToss : new boolean[]{true, false}) {
                try (var seal = new Seal(test, 3, InteractionHand.MAIN_HAND)) {
                    if (creative) seal.player.setGameMode(GameType.CREATIVE);
                    // Keep an older record and an extra empty bottle to expose a second settlement during a callback.
                    CompoundTag older = seal.records().getCompound(0).copy();
                    older.putFloat("value", 7);
                    seal.records().add(0, older);
                    int[] attempts = {0};
                    Runnable reenter = () -> {
                        if (++attempts[0] != 1) return;
                        var inventory = seal.player.getInventory();
                        inventory.setItem(6, ItemStack.EMPTY);
                        MemoryBottleReturns.get(seal.player.serverLevel()).deliver(seal.player);
                        seal.use();
                        if (inventory.getItem(6).isEmpty()) inventory.setItem(6, new ItemStack(Items.STONE, 64));
                    };
                    Consumer<ItemTossEvent> onToss = event -> {
                        if (cancelToss && event.getPlayer() == seal.player) {
                            event.setCanceled(true);
                            reenter.run();
                        }
                    };
                    Consumer<EntityJoinLevelEvent> onJoin = event -> {
                        if (!cancelToss && event.getEntity() instanceof ItemEntity drop && seal.isOurBottle(drop.getItem())) {
                            event.setCanceled(true);
                            reenter.run();
                        }
                    };
                    NeoForge.EVENT_BUS.addListener(ItemTossEvent.class, onToss);
                    NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, onJoin);
                    try {
                        seal.use();
                    } finally {
                        NeoForge.EVENT_BUS.unregister(onToss);
                        NeoForge.EVENT_BUS.unregister(onJoin);
                    }
                    test.assertTrue(attempts[0] == 1 && seal.player.getMainHandItem().getCount() == 2
                            && seal.records().size() == 1 && older.equals(seal.records().getCompound(0))
                            && seal.ground().isEmpty(),
                        "A rejected sealing drop must settle exactly the top record and one empty bottle, creative="
                            + creative + ", toss veto=" + cancelToss);
                    if (!seal.isOurBottle(seal.player.getInventory().getItem(6))) {
                        seal.player.getInventory().setItem(6, ItemStack.EMPTY);
                    }
                    seal.player.tickCount = 20;
                    NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(seal.player));
                    seal.player.getInventory().setItem(7, ItemStack.EMPTY);
                    seal.player.tickCount = 40;
                    NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(seal.player));
                    test.assertTrue(ItemStack.matches(seal.expected, seal.player.getInventory().getItem(6))
                            && seal.player.getInventory().getItem(7).isEmpty(),
                        "Retry must return one named bottle with the exact recorded NBT, expiry and components");
                }
            }
        }
        test.succeed();
    }

    private static final class Seal implements AutoCloseable {
        final FakePlayer player;
        final ItemStack expected;

        Seal(GameTestHelper test, int emptyCount, InteractionHand hand) {
            player = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "Sealing"));
            player.setPos(test.absoluteVec(new Vec3(1.5, 2, 1.5)));
            state().putInt("power", Power.RESTORATION.ordinal());
            state().putDouble("energy", 100);
            use();
            var data = new CompoundTag();
            data.putString("customMarker", player.getStringUUID());
            var empty = new ItemStack(ModItems.MEMORY_BOTTLE.get(), emptyCount);
            ItemData.put(empty, data);
            empty.set(DataComponents.CUSTOM_NAME, Component.literal("Specimen " + player.getStringUUID()));
            empty.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            expected = empty.copyWithCount(1);
            var filledData = ItemData.get(expected);
            filledData.put(RestorationService.BOTTLE_RECORD, records().getCompound(0).copy());
            ItemData.put(expected, filledData);
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
            }
            player.setItemInHand(hand, empty);
        }

        void use() { RootServices.action(player, Net.PREPARE, 0); }
        CompoundTag state() { return State.of(player).tag(); }
        ListTag records() { return state().getCompound("records").getList(player.getStringUUID(), Tag.TAG_COMPOUND); }
        boolean isOurBottle(ItemStack item) {
            return item.is(ModItems.MEMORY_BOTTLE.get()) && player.getStringUUID().equals(ItemData.get(item).getString("customMarker"));
        }
        List<ItemEntity> ground() {
            return player.serverLevel().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(4),
                e -> isOurBottle(e.getItem()));
        }
        @Override public void close() {
            ground().forEach(ItemEntity::discard);
            player.discard();
        }
    }
}
