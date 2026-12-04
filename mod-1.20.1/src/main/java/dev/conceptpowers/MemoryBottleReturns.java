package dev.conceptpowers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.item.ItemTossEvent;

final class MemoryBottleReturns extends SavedData {
    static final String THROWER = "conceptpowersBottleOwner";
    private final Map<UUID, ArrayDeque<Tag>> pending = new HashMap<>();
    private final Set<UUID> sealing = new HashSet<>();

    static MemoryBottleReturns get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(MemoryBottleReturns::load,
            MemoryBottleReturns::new, "conceptpowers_bottle_returns");
    }

    static MemoryBottleReturns load(CompoundTag root) {
        var returns = new MemoryBottleReturns();
        for (Tag value : root.getList("players", Tag.TAG_COMPOUND)) {
            var record = (CompoundTag)value;
            ListTag bottles = record.getList("bottles", Tag.TAG_COMPOUND);
            if (record.hasUUID("owner") && !bottles.isEmpty())
                returns.pending.put(record.getUUID("owner"), new ArrayDeque<>(bottles));
        }
        return returns;
    }

    @Override public CompoundTag save(CompoundTag root) {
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

    static boolean returnMissed(Snowball ball, ItemStack bottle) {
        var level = (ServerLevel)ball.level();
        UUID owner = null;
        if (ball.getPersistentData().hasUUID(THROWER)) owner = ball.getPersistentData().getUUID(THROWER);
        else {
            // Legacy projectiles retain vanilla's owner UUID even while that player is offline.
            var saved = ball.saveWithoutId(new CompoundTag());
            if (saved.hasUUID("Owner")) owner = saved.getUUID("Owner");
        }
        var dropped = new ItemEntity(level, ball.getX(), ball.getY(), ball.getZ(), bottle.copy());
        if (level.addFreshEntity(dropped)) return true;
        if (owner == null) return false;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        if (player != null && insertOne(player, bottle)) {
            RootServices.msg(player, "message.conceptpowers.bottle.returned");
        } else {
            get(level).reserve(owner, bottle);
        }
        return true;
    }

    private Tag reserve(UUID owner, ItemStack bottle) {
        Tag entry = bottle.save(new CompoundTag());
        pending.computeIfAbsent(owner, ignored -> new ArrayDeque<>()).addLast(entry);
        setDirty();
        return entry;
    }

    boolean seal(ServerPlayer player, ItemStack empty, ItemStack filled, Runnable consumeRecord) {
        UUID owner = player.getUUID();
        if (!sealing.add(owner)) return false;
        try {
            Tag reserved = null;
            if (empty.getCount() == 1) {
                ItemData.put(empty, ItemData.get(filled)); // Convert the original hand slot, including the offhand.
            } else {
                if (!insertOne(player, filled)) reserved = reserve(owner, filled);
                empty.shrink(1);
            }
            player.getInventory().setChanged();
            // Commit the record only after the filled bottle has a slot or a saved reservation.
            consumeRecord.run();
            // A canceled drop or a failing listener leaves that reservation for normal delivery.
            if (reserved != null && toss(player, filled)) {
                var queue = pending.get(owner);
                queue.removeLastOccurrence(reserved);
                if (queue.isEmpty()) pending.remove(owner);
                setDirty();
            }
            return true;
        } finally {
            sealing.remove(owner);
        }
    }

    private static boolean toss(ServerPlayer player, ItemStack bottle) {
        ServerLevel level = player.serverLevel();
        // Forge's two-argument drop fires ItemTossEvent but hides addFreshEntity's result.
        // Capture the vanilla toss to preserve its position, velocity, and pickup delay.
        var previous = player.captureDrops(new ArrayList<>());
        ItemEntity dropped;
        try {
            dropped = player.drop(bottle.copy(), false, false);
        } finally {
            player.captureDrops(previous);
        }
        if (dropped == null) return false;
        var event = new ItemTossEvent(dropped, player);
        return !MinecraftForge.EVENT_BUS.post(event) && level.addFreshEntity(event.getEntity());
    }

    void deliver(ServerPlayer player) {
        var queue = pending.get(player.getUUID());
        if (queue == null || sealing.contains(player.getUUID()) || !player.isAlive() || player.isRemoved() || player.isSpectator()) return;
        boolean given = false;
        // Allow a later matching stack to fit even when all regular slots are occupied.
        int attempts = Math.min(16, queue.size());
        for (int i = 0; i < attempts; i++) {
            Tag entry = queue.removeFirst();
            var item = ItemStack.of((CompoundTag)entry);
            if (!item.isEmpty() && insertOne(player, item)) {
                given = true;
                setDirty();
            } else queue.addLast(entry);
        }
        if (queue.isEmpty()) pending.remove(player.getUUID());
        if (given) RootServices.msg(player, "message.conceptpowers.bottle.returned");
    }

    private static boolean insertOne(ServerPlayer player, ItemStack item) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return false;
        var inventory = player.getInventory();
        int merge = inventory.getSlotWithRemainingSpace(item);
        if (merge >= 0) {
            inventory.getItem(merge).grow(1);
        } else {
            int free = inventory.getFreeSlot();
            if (free < 0) return false;
            // Inventory.add reports success for discarded overflow in creative mode.
            inventory.setItem(free, item.copyWithCount(1));
        }
        inventory.setChanged();
        return true;
    }
}
