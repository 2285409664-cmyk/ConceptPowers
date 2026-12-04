package dev.conceptpowers;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Directional self pushes: movement input, pending requests and the airborne allowance. */
final class MomentumLightPush {
    private static final String AIR_LIGHT_USES = "lightAirUses";
    private static final Map<UUID, PendingLightPush> PENDING_LIGHT = new HashMap<>();
    private record PendingLightPush(ServerLevel level, int route) {}

    private MomentumLightPush() {}

    static void begin(ServerPlayer player, State state) {
        if (Math.abs(player.getXRot()) <= 70) {
            if (!canUseSelfLight(player, state, groundedForLight(player))) return;
            PENDING_LIGHT.put(player.getUUID(), new PendingLightPush(player.level(), state.tag().getIntOr("route", 0)));
            RootServices.msg(player, "message.conceptpowers.momentum.light_move");
        } else {
            applySelfLight(player, state, player.getLookAngle());
        }
    }

    static void cancelSelfLight(ServerPlayer player) {
        PENDING_LIGHT.remove(player.getUUID());
    }

    static boolean selfLightPending(ServerPlayer player) {
        PendingLightPush pending = PENDING_LIGHT.get(player.getUUID());
        if (pending == null) return false;
        State state = State.of(player);
        return pending.level() == player.level() && player.isAlive()
            && !player.isSpectator() && state.power() == Power.MOMENTUM && state.mode() == 0
            && state.tag().getIntOr("route", 0) == pending.route();
    }

    static int lightAirLimit(ServerPlayer player) {
        return State.of(player).tier() >= 3 ? 3 : 1;
    }

    static int lightAirRemaining(ServerPlayer player) {
        return Math.max(0, lightAirLimit(player) - State.of(player).tag().getIntOr(AIR_LIGHT_USES, 0));
    }

    /** A single prepared self push consumes the next valid movement-key request. */
    static void moveSelfLight(ServerPlayer player, int keys) {
        if ((keys & ~15) != 0 || keys == 0) return;
        int forward = ((keys & 1) != 0 ? 1 : 0) - ((keys & 2) != 0 ? 1 : 0);
        int left = ((keys & 4) != 0 ? 1 : 0) - ((keys & 8) != 0 ? 1 : 0);
        if (forward == 0 && left == 0) return;
        boolean pending = selfLightPending(player);
        cancelSelfLight(player);
        if (!pending) return;
        State state = State.of(player);
        if (!MomentumService.ready(player, state)) return;
        double yaw = Math.toRadians(player.getYRot());
        Vec3 direction = new Vec3(left * Math.cos(yaw) - forward * Math.sin(yaw), 0,
            forward * Math.cos(yaw) + left * Math.sin(yaw));
        applySelfLight(player, state, direction);
    }

    private static boolean groundedForLight(ServerPlayer player) {
        if (!player.onGround() || player.isFallFlying() || player.getAbilities().flying || player.isPassenger()
                || MomentumService.physicalVelocity(player).y > MomentumService.EPS) return false;
        AABB body = player.getBoundingBox();
        AABB feet = new AABB(body.minX, body.minY - 1.0e-5, body.minZ, body.maxX, body.minY, body.maxZ);
        return player.level().findSupportingBlock(player, feet).isPresent();
    }

    private static boolean canUseSelfLight(ServerPlayer player, State state, boolean grounded) {
        if (grounded) state.tag().remove(AIR_LIGHT_USES);
        if (state.tag().getIntOr(AIR_LIGHT_USES, 0) >= lightAirLimit(player)) {
            RootServices.msg(player, "message.conceptpowers.momentum.air_limit");
            return false;
        }
        return true;
    }

    private static void applySelfLight(ServerPlayer player, State state, Vec3 direction) {
        boolean grounded = groundedForLight(player);
        if (!canUseSelfLight(player, state, grounded)) return;
        if (MomentumService.apply(player, player, state, direction, state.strength(), false) && !grounded) {
            state.tag().putInt(AIR_LIGHT_USES, state.tag().getIntOr(AIR_LIGHT_USES, 0) + 1);
        }
    }

    static void tick(ServerPlayer player, State state) {
        if (state.tag().getIntOr(AIR_LIGHT_USES, 0) > 0 && groundedForLight(player)) state.tag().remove(AIR_LIGHT_USES);
        if (!selfLightPending(player)) cancelSelfLight(player);
    }

    static void resetAirUses(ServerPlayer player) {
        State.of(player).tag().remove(AIR_LIGHT_USES);
    }

    static void clear() {
        PENDING_LIGHT.clear();
    }
}
