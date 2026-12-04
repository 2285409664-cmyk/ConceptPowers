package dev.conceptpowers;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Server-side value of the last movement accepted from the client, as in newer Minecraft. */
public final class LegacyPlayerMotion {
    private static final Map<ServerPlayer, Vec3> ACCEPTED = new WeakHashMap<>();

    private LegacyPlayerMotion() {}

    public static Vec3 get(ServerPlayer player) {
        Entity vehicle = player.getVehicle();
        if (vehicle != null && vehicle.getControllingPassenger() != player) return vehicle.getDeltaMovement();
        return ACCEPTED.getOrDefault(player, Vec3.ZERO);
    }

    public static void set(ServerPlayer player, Vec3 velocity) {
        ACCEPTED.put(player, velocity);
    }
}
