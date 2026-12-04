package dev.conceptpowers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;

/** Failed ground returns are owed to the original thrower, even across dimensions or logout. */
final class MemoryBottleReturns extends SavedData {
    static final String THROWER = "conceptpowersBottleOwner";
    private static final Factory<MemoryBottleReturns> FACTORY =
        new Factory<>(MemoryBottleReturns::new, MemoryBottleReturns::load, DataFixTypes.LEVEL);
    private final Map<UUID, ArrayDeque<Tag>> pending = new HashMap<>();
    private final Set<UUID> sealing = new HashSet<>();

    static MemoryBottleReturns get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "conceptpowers_bottle_returns");
    }

    static boolean returnBottle(ServerLevel level, Snowball ball, CompoundTag memory) {
        ItemStack carried = ball.getItem();
        ItemStack bottle = carried.is(ModItems.MEMORY_BOTTLE.get())
            ? carried.copyWithCount(1) : new ItemStack(ModItems.MEMORY_BOTTLE.get());
        CompoundTag itemData = ItemData.get(bottle);
        if (!itemData.contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) {
            ItemData.put(bottle, itemData.merge(memory));
        }
        UUID owner = thrower(ball);
        var drop = new ItemEntity(level, ball.getX(), ball.getY(), ball.getZ(), bottle.copy());
        if (level.addFreshEntity(drop)) return true;
        if (owner == null) return false;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        if (player != null && putInInventory(player, bottle)) {
            RootServices.msg(player, "message.conceptpowers.bottle.returned");
        } else {
            get(level).enqueue(level, owner, bottle);
        }
        return true;
    }

    private static UUID thrower(Snowball ball) {
        CompoundTag source = ball.getPersistentData();
        if (source.hasUUID(THROWER)) return source.getUUID(THROWER);
        // A legacy projectile can retain its vanilla Owner even while that player is offline.
        CompoundTag legacy = ball.saveWithoutId(new CompoundTag());
        return legacy.hasUUID("Owner") ? legacy.getUUID("Owner") : null;
    }

    private static boolean putInInventory(ServerPlayer player, ItemStack bottle) {
        if (!player.isAlive() || player.isRemoved()) return false;
        var inventory = player.getInventory();
        // Vanilla add() can report success in creative mode by deleting an item that does not fit.
        int slot = inventory.getSlotWithRemainingSpace(bottle);
        if (slot < 0) slot = inventory.getFreeSlot();
        return slot >= 0 && inventory.add(slot, bottle.copy());
    }

    private Tag enqueue(ServerLevel level, UUID owner, ItemStack bottle) {
        Tag entry = bottle.save(level.registryAccess());
        pending.computeIfAbsent(owner, ignored -> new ArrayDeque<>()).addLast(entry);
        setDirty();
        return entry;
    }

    boolean seal(ServerPlayer player, InteractionHand hand, ItemStack filled, Runnable consumeRecord) {
        UUID owner = player.getUUID();
        if (!sealing.add(owner)) return false;
        try {
            ItemStack empty = player.getItemInHand(hand);
            boolean replaceInHand = empty.getCount() == 1;
            Tag reserved = null;
            if (!replaceInHand && !putInInventory(player, filled)) {
                // Register the intact bottle before spending the inputs or calling another mod.
                reserved = enqueue(player.serverLevel(), owner, filled);
            }
            consumeRecord.run();
            if (replaceInHand) player.setItemInHand(hand, filled);
            else empty.shrink(1);
            if (reserved != null && toss(player, filled)) {
                ArrayDeque<Tag> queue = pending.get(owner);
                queue.removeLastOccurrence(reserved);
                if (queue.isEmpty()) pending.remove(owner);
                setDirty();
            }
            return true;
        } finally {
            sealing.remove(owner);
        }
    }

    private static boolean toss(ServerPlayer player, ItemStack filled) {
        var level = player.serverLevel();
        // Keep the native toss motion and callback, and observe the world's actual acceptance.
        var previous = player.captureDrops(new ArrayList<>());
        ItemEntity drop;
        try {
            drop = player.drop(filled.copy(), false, false);
        } finally {
            player.captureDrops(previous);
        }
        if (drop == null) return false;
        var event = NeoForge.EVENT_BUS.post(new ItemTossEvent(drop, player));
        return !event.isCanceled() && level.addFreshEntity(event.getEntity());
    }

    void deliver(ServerPlayer player) {
        ArrayDeque<Tag> queue = pending.get(player.getUUID());
        if (queue == null || sealing.contains(player.getUUID()) || !player.isAlive() || player.isRemoved()) return;
        boolean returned = false;
        // Rotate blocked stacks: a full inventory can still have space for a matching named bottle.
        int attempts = Math.min(16, queue.size());
        for (int i = 0; i < attempts && !queue.isEmpty(); i++) {
            Tag entry = queue.removeFirst();
            var bottle = ItemStack.parse(player.registryAccess(), entry);
            if (bottle.isPresent() && putInInventory(player, bottle.get())) {
                returned = true;
                setDirty();
            } else {
                queue.addLast(entry);
            }
        }
        if (queue.isEmpty()) pending.remove(player.getUUID());
        if (returned) RootServices.msg(player, "message.conceptpowers.bottle.returned");
    }

    static MemoryBottleReturns load(CompoundTag root, HolderLookup.Provider lookup) {
        var returns = new MemoryBottleReturns();
        for (Tag value : root.getList("players", Tag.TAG_COMPOUND)) {
            CompoundTag record = (CompoundTag)value;
            ListTag bottles = record.getList("bottles", Tag.TAG_COMPOUND);
            if (record.hasUUID("owner") && !bottles.isEmpty())
                returns.pending.put(record.getUUID("owner"), new ArrayDeque<>(bottles));
        }
        return returns;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider lookup) {
        ListTag players = new ListTag();
        pending.forEach((owner, queue) -> {
            var record = new CompoundTag();
            record.putUUID("owner", owner);
            var bottles = new ListTag();
            bottles.addAll(queue);
            record.put("bottles", bottles);
            players.add(record);
        });
        root.put("players", players);
        return root;
    }
}
