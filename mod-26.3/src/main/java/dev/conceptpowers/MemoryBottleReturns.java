package dev.conceptpowers;

import com.mojang.serialization.Codec;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;

/** Bottles whose ground drops were rejected belong to the original thrower across dimensions. */
final class MemoryBottleReturns extends SavedData {
    private final Map<UUID, Deque<ItemStack>> pending = new HashMap<>();
    private static final Set<UUID> SEALING = new HashSet<>();
    private static final Codec<Deque<ItemStack>> BOTTLES = ItemStack.CODEC.listOf().xmap(ArrayDeque::new, List::copyOf);
    private static final Codec<MemoryBottleReturns> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, BOTTLES)
        .xmap(returns -> {
            var data = new MemoryBottleReturns();
            data.pending.putAll(returns);
            return data;
        }, data -> data.pending);
    static final SavedDataType<MemoryBottleReturns> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "bottle_returns"), level -> new MemoryBottleReturns(), level -> CODEC);

    static void returnToOwner(ServerLevel level, UUID owner, ItemStack bottle) {
        var server = level.getServer();
        ServerPlayer player = server.getPlayerList().getPlayer(owner);
        if (player != null && player.isAlive() && give(player, bottle)) {
            RootServices.msg(player, "message.conceptpowers.bottle.returned");
            return;
        }
        reserve(level, owner, bottle);
    }

    private static MemoryBottleReturns reserve(ServerLevel level, UUID owner, ItemStack bottle) {
        var returns = level.getServer().getDataStorage().computeIfAbsent(TYPE);
        returns.pending.computeIfAbsent(owner, ignored -> new ArrayDeque<>()).addLast(bottle);
        returns.setDirty();
        return returns;
    }

    static boolean isSealing(ServerPlayer player) {
        return SEALING.contains(player.getUUID());
    }

    static void seal(ServerPlayer player, InteractionHand hand, ItemStack filled, Runnable consumeRecord) {
        UUID owner = player.getUUID();
        if (!SEALING.add(owner)) return;
        try {
            ItemStack empty = player.getItemInHand(hand);
            ServerLevel level = player.level();
            MemoryBottleReturns reservation = null;
            if (empty.getCount() == 1) {
                player.setItemInHand(hand, filled);
            } else {
                if (!give(player, filled)) reservation = reserve(level, owner, filled);
                empty.shrink(1);
            }
            consumeRecord.run();
            if (reservation != null && dropSealed(player, level, filled)) {
                var queue = reservation.pending.get(owner);
                queue.removeLastOccurrence(filled);
                if (queue.isEmpty()) reservation.pending.remove(owner);
                reservation.setDirty();
            }
        } finally {
            SEALING.remove(owner);
        }
    }

    private static boolean dropSealed(ServerPlayer player, ServerLevel level, ItemStack bottle) {
        // Player.drop forwards ItemTossEvent but drops the result of addFreshEntity.
        // Use vanilla's drop entity and the same event, and only retire our reservation on acceptance.
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        var drop = player.createItemStackToDrop(bottle.copy(), false, false);
        return drop != null && !NeoForge.EVENT_BUS.post(new ItemTossEvent(drop, player)).isCanceled()
            && level.addFreshEntity(drop);
    }

    static void claim(ServerPlayer player) {
        if (isSealing(player)) return;
        var data = player.level().getServer().getDataStorage().get(TYPE);
        if (data != null && player.isAlive()) data.deliver(player);
    }

    private void deliver(ServerPlayer player) {
        var queue = pending.get(player.getUUID());
        if (queue == null) return;
        // Bound work on a full inventory. Other pending bottles may still fit a partial stack.
        int attempts = Math.min(queue.size(), 8);
        boolean delivered = false;
        for (int i = 0; i < attempts; i++) {
            ItemStack stack = queue.removeFirst();
            if (give(player, stack)) delivered = true;
            else queue.addLast(stack);
        }
        if (queue.isEmpty()) pending.remove(player.getUUID());
        if (delivered) {
            setDirty();
            RootServices.msg(player, "message.conceptpowers.bottle.returned");
        }
    }

    private static boolean give(ServerPlayer player, ItemStack bottle) {
        var inventory = player.getInventory();
        int slot = inventory.getSlotWithRemainingSpace(bottle);
        if (slot < 0) slot = inventory.getFreeSlot();
        // Creative inventory.add can report success and discard a stack when every slot is full.
        return slot >= 0 && inventory.add(slot, bottle.copy());
    }
}
