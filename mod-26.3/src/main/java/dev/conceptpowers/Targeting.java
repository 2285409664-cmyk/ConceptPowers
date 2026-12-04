package dev.conceptpowers;

import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

public final class Targeting {
    private Targeting() {}
    public static HitResult hit(ServerPlayer player) {
        double reach = player.getAttackRangeWith(player.getWeaponItem()).effectiveMaxRange(player);
        Vec3 eye = player.getEyePosition();
        // Server-side head rotation can lag behind the player's most recent mouse turn.
        Vec3 end = eye.add(player.getLookAngle().scale(reach));
        HitResult block = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        Vec3 visibleRay = block.getLocation().subtract(eye);
        double nearestDistanceSqr = visibleRay.lengthSqr();
        if (nearestDistanceSqr == 0) return block;
        AABB search = player.getBoundingBox().expandTowards(visibleRay).inflate(1.0);
        Entity vehicle = player.getRootVehicle();
        Entity touching = null;
        Entity touchingMount = null;
        HitResult nearest = block;
        for (Entity candidate : player.level().getEntities(player, search, entity -> !entity.isSpectator() && entity.isPickable())) {
            AABB bounds = candidate.getBoundingBox().inflate(candidate.getPickRadius());
            boolean sharedRide = candidate.getRootVehicle() == vehicle && !candidate.canRiderInteract();
            if (bounds.contains(eye)) {
                if (sharedRide) touchingMount = nearerCenter(eye, touchingMount, candidate);
                else touching = nearerCenter(eye, touching, candidate);
                continue;
            }
            if (sharedRide || touching != null) continue;
            Vec3 surface = bounds.clip(eye, block.getLocation()).orElse(null);
            if (surface == null) continue;
            double distanceSqr = eye.distanceToSqr(surface);
            if (distanceSqr < nearestDistanceSqr) {
                nearestDistanceSqr = distanceSqr;
                nearest = new EntityHitResult(candidate, surface);
            }
        }
        if (touching != null) return new EntityHitResult(touching, eye);
        if (nearest == block && touchingMount != null) return new EntityHitResult(touchingMount, eye);
        return nearest;
    }

    private static Entity nearerCenter(Vec3 eye, Entity current, Entity candidate) {
        return current == null || eye.distanceToSqr(candidate.getBoundingBox().getCenter()) < eye.distanceToSqr(current.getBoundingBox().getCenter())
            ? candidate : current;
    }
    public static Entity entity(ServerPlayer p) {
        int route=State.of(p).tag().getIntOr("route", 0);
        if(p.isShiftKeyDown()||route==0)return p;
        if(route==2)return rangedProjectile(p);
        return hit(p) instanceof EntityHitResult hit?hit.getEntity():null;
    }
    public static AbstractArrow projectile(ServerPlayer p) {
        return rangedProjectile(p) instanceof AbstractArrow arrow ? arrow : null;
    }
    public static Projectile rangedProjectile(ServerPlayer p) {
        var tag=State.of(p).tag();
        Entity e=tag.read("lastProjectile", UUIDUtil.CODEC).map(p.level()::getEntity).orElse(null);
        return e instanceof Projectile a
                && p.getUUID().equals(a.getOwner()==null?null:a.getOwner().getUUID())
                && RangedCompatibility.projectileActive(a) && a.distanceToSqr(p)<=Math.pow(Balance.RANGE[State.of(p).tier()],2)?a:null;
    }
}
