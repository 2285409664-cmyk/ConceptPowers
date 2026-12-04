package dev.conceptpowers;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/** Seals a selected record and settles the bottle's own projectile contacts. */
final class MemoryBottleActions {
    private static final String RETURN_ONLY = "conceptpowersBottleReturnOnly";
    private static final java.util.Set<Snowball> RESOLVING_BOTTLES =
        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    static boolean tryFill(ServerPlayer player, Entity target) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack held = player.getItemInHand(hand);
            if (held.is(ModItems.MEMORY_BOTTLE.get())
                && !ItemData.get(held).contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) {
                fillBottle(player, target, held);
                return true;
            }
        }
        return false;
    }

    private static void fillBottle(ServerPlayer player, Entity target, ItemStack empty) {
        CompoundTag saved = RestorationRecords.latest(player, target);
        if (saved == null) {
            RootServices.msg(player, "message.conceptpowers.restoration.bottle_empty");
            return;
        }
        ItemStack filled = empty.copyWithCount(1);
        CompoundTag itemData = ItemData.get(filled);
        itemData.put(RestorationService.BOTTLE_RECORD, saved.copy());
        ItemData.put(filled, itemData);
        if (MemoryBottleReturns.get(player.serverLevel()).seal(player, empty, filled, () -> {
            RestorationRecords.consume(player, target, saved);
            RestorationRecords.bindRestoreTarget(player, target);
            State.of(player).used();
        })) RootServices.msg(player, "message.conceptpowers.restoration.bottled");
    }

    void bottleImpact(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof Snowball ball) || ball.level().isClientSide || ball.isRemoved()
            || !ball.getPersistentData().contains(RestorationService.THROWN_RECORD, Tag.TAG_COMPOUND)
            || !LegacyProjectileContact.accepted(event)) return;
        event.setCanceled(true);
        if (!RESOLVING_BOTTLES.add(ball)) return;
        try {
            finishBottleImpact(event, ball);
        } finally {
            RESOLVING_BOTTLES.remove(ball);
        }
    }

    private static void finishBottleImpact(ProjectileImpactEvent event, Snowball ball) {
        CompoundTag data = ball.getPersistentData().getCompound(RestorationService.THROWN_RECORD);
        boolean success = false;
        if (!ball.getPersistentData().getBoolean(RETURN_ONLY)) {
            ball.getPersistentData().putBoolean(RETURN_ONLY, true);
            Entity target = event.getRayTraceResult() instanceof EntityHitResult hit ? hit.getEntity() : null;
            success = target != null && ball.getOwner() instanceof ServerPlayer caster && RestorationService.restoreBottle(caster, target, data);
            // Independently armed contact captures the state after bottle restoration, once.
            RestorationService.deliverProjectilePayload(ball, target);
        }
        if (!success) {
            ItemStack carried = ball.getItem();
            ItemStack bottle = carried.is(ModItems.MEMORY_BOTTLE.get()) ? carried.copyWithCount(1)
                : new ItemStack(ModItems.MEMORY_BOTTLE.get());
            // Older or incomplete projectile saves may only have the separate record payload.
            CompoundTag bottleData = ItemData.get(bottle);
            if (!bottleData.contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) ItemData.put(bottle, bottleData.merge(data));
            if (!MemoryBottleReturns.returnMissed(ball, bottle)) return;
        }
        ball.level().broadcastEntityEvent(ball, (byte) 3);
        ball.discard();
    }
}
