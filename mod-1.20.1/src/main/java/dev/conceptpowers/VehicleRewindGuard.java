package dev.conceptpowers;

import net.minecraft.world.entity.Entity;

/** Marks a driver correction on its own connection, until vanilla acknowledges the player teleport. */
public interface VehicleRewindGuard {
    void conceptpowers$rewindVehicle(Entity vehicle);
}
