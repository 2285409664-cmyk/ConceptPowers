package dev.conceptpowers;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;

/** Seals a selected record and settles the bottle's own projectile contacts. */
final class MemoryBottleActions {
    private static final String RETURN_ONLY = "conceptpowersBottleReturnOnly";
    private final Set<Snowball> resolvingBottles = Collections.newSetFromMap(new IdentityHashMap<>());

    static boolean tryFill(ServerPlayer player, Entity target) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack held = player.getItemInHand(hand);
            if (held.is(ModItems.MEMORY_BOTTLE.get())
                && !ItemData.get(held).contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) {
                fillBottle(player, target, hand, held);
                return true;
            }
        }
        return false;
    }

    private static void fillBottle(ServerPlayer player, Entity target, InteractionHand hand, ItemStack empty) {
        CompoundTag saved = RestorationRecords.latest(player, target);
        if (saved == null) {
            RootServices.msg(player, "message.conceptpowers.restoration.bottle_empty");
            return;
        }
        ItemStack filled = empty.copyWithCount(1);
        CompoundTag itemData = ItemData.get(filled);
        itemData.put(RestorationService.BOTTLE_RECORD, saved.copy());
        ItemData.put(filled, itemData);
        if (MemoryBottleReturns.get(player.serverLevel()).seal(player, hand, filled, () -> {
            RestorationRecords.consume(player, target, saved);
            RestorationRecords.bindRestoreTarget(player, target);
            State.of(player).used();
        })) RootServices.msg(player, "message.conceptpowers.restoration.bottled");
    }

    void bottleImpact(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof Snowball ball) || ball.isRemoved() || !(ball.level() instanceof ServerLevel level)
            || !ball.getPersistentData().contains(RestorationService.THROWN_RECORD, Tag.TAG_COMPOUND)) return;
        event.setCanceled(true);
        if (!resolvingBottles.add(ball)) return;
        try {
            CompoundTag tag = ball.getPersistentData();
            CompoundTag data = tag.getCompound(RestorationService.THROWN_RECORD);
            if (!tag.getBoolean(RETURN_ONLY)) {
                Entity target = event.getRayTraceResult() instanceof EntityHitResult hit ? hit.getEntity() : null;
                boolean restored = target != null && ball.getOwner() instanceof ServerPlayer caster
                    && RestorationService.restoreBottle(caster, target, data);
                if (!restored) tag.putBoolean(RETURN_ONLY, true);
                // Independently armed contact records observe the state after this bottle's restoration.
                RestorationService.deliverProjectilePayload(ball, target);
            }
            if (tag.getBoolean(RETURN_ONLY) && !MemoryBottleReturns.returnBottle(level, ball, data)) return;
            level.broadcastEntityEvent(ball, (byte) 3);
            ball.discard();
        } finally {
            resolvingBottles.remove(ball);
        }
    }
}
