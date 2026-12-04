package dev.conceptpowers;

import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;

/** Seals a selected record and settles the bottle's own projectile contacts. */
final class MemoryBottleActions {
    private static final String ORPHANED_BOTTLE = "conceptpowersOrphanedBottle";
    private static final Set<Snowball> RESOLVING_BOTTLES = Collections.newSetFromMap(new IdentityHashMap<>());

    static boolean tryFill(ServerPlayer player, Entity target) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack held = player.getItemInHand(hand);
            if (held.is(ModItems.MEMORY_BOTTLE.get())
                && !ItemData.get(held).getCompound(RestorationService.BOTTLE_RECORD).isPresent()) {
                fillBottle(player, target, hand);
                return true;
            }
        }
        return false;
    }

    private static void fillBottle(ServerPlayer player, Entity target, InteractionHand hand) {
        CompoundTag saved = RestorationRecords.latest(player, target);
        if (saved == null) {
            RootServices.msg(player, "message.conceptpowers.restoration.bottle_empty");
            return;
        }
        ItemStack filled = player.getItemInHand(hand).copyWithCount(1);
        CompoundTag itemData = ItemData.get(filled);
        itemData.put(RestorationService.BOTTLE_RECORD, saved.copy());
        ItemData.put(filled, itemData);
        MemoryBottleReturns.seal(player, hand, filled, () -> {
            RestorationRecords.consume(player, target, saved);
            RestorationRecords.bindRestoreTarget(player, target);
        });
        State.of(player).used();
        RootServices.msg(player, "message.conceptpowers.restoration.bottled");
    }

    void bottleImpact(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof Snowball ball) || ball.isRemoved() || !(ball.level() instanceof ServerLevel level)
            || !ball.getPersistentData().getCompound(RestorationService.THROWN_RECORD).isPresent()) return;
        event.setCanceled(true);
        // An impact or item-spawn listener can synchronously dispatch this collision again.
        if (ball.getPersistentData().getBooleanOr(ORPHANED_BOTTLE, false) || !RESOLVING_BOTTLES.add(ball)) return;
        try {
            resolveBottleImpact(level, ball, event);
        } finally {
            RESOLVING_BOTTLES.remove(ball);
        }
    }

    private static void resolveBottleImpact(ServerLevel level, Snowball ball, ProjectileImpactEvent event) {
        CompoundTag data = ball.getPersistentData().getCompoundOrEmpty(RestorationService.THROWN_RECORD);
        UUID owner = bottleOwner(ball);
        boolean success = event.getRayTraceResult() instanceof EntityHitResult hit
            && ball.getOwner() instanceof ServerPlayer caster
            && RestorationService.restoreBottle(caster, hit.getEntity(), data);
        // This handler cancels vanilla snowball collision to perform the bottle's own effect.
        // Its independently armed contact record still belongs to the successful contact,
        // and captures the state after the bottle restoration, rather than being swallowed.
        RestorationService.deliverProjectilePayload(ball, event.getRayTraceResult() instanceof EntityHitResult hit ? hit.getEntity() : null);
        if (!success && !returnThrownBottle(level, ball, data, owner)) {
            // An old ownerless projectile cannot be assigned to a player. Preserve the item here.
            ball.setNoGravity(true);
            ball.setDeltaMovement(Vec3.ZERO);
            ball.getPersistentData().putBoolean(ORPHANED_BOTTLE, true);
            return;
        }
        ball.level().broadcastEntityEvent(ball, (byte) 3);
        ball.discard();
    }

    private static UUID bottleOwner(Snowball ball) {
        return ball.getPersistentData().read(RestorationService.BOTTLE_OWNER, net.minecraft.core.UUIDUtil.CODEC)
            .orElseGet(() -> {
                Entity owner = ball.getOwner();
                return ball.owner != null && (owner == null || owner instanceof Player) ? ball.owner.getUUID() : null;
            });
    }

    private static boolean returnThrownBottle(ServerLevel level, Snowball ball, CompoundTag data, UUID owner) {
        ItemStack carried = ball.getItem();
        ItemStack bottle = carried.is(ModItems.MEMORY_BOTTLE.get())
            ? carried.copyWithCount(1) : new ItemStack(ModItems.MEMORY_BOTTLE.get());
        CompoundTag bottleData = ItemData.get(bottle);
        if (bottleData.getCompound(RestorationService.BOTTLE_RECORD).isEmpty()) ItemData.put(bottle, bottleData.merge(data));
        if (level.addFreshEntity(new ItemEntity(level, ball.getX(), ball.getY(), ball.getZ(), bottle.copy()))) return true;
        if (owner == null) return false;
        MemoryBottleReturns.returnToOwner(level, owner, bottle);
        return true;
    }

    void retryOwnerlessBottle(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Snowball ball) || ball.tickCount % 100 != 0 || ball.isRemoved()
            || !(ball.level() instanceof ServerLevel level) || !ball.getPersistentData().getBooleanOr(ORPHANED_BOTTLE, false)) return;
        var data = ball.getPersistentData().getCompound(RestorationService.THROWN_RECORD);
        if (data.isEmpty() || !RESOLVING_BOTTLES.add(ball)) return;
        try {
            if (returnThrownBottle(level, ball, data.get(), null)) ball.discard();
        } finally {
            RESOLVING_BOTTLES.remove(ball);
        }
    }
}
