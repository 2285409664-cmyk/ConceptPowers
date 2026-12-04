package dev.conceptpowers;

import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;

/** Same-level rewind: keep live riding relationships, rider order and the selected rider's seat offset. */
final class RidingRewind {
    private RidingRewind() {}

    static void move(Entity root, Entity target, Vec3 point) {
        var group = root.getSelfAndPassengers().toList();
        // A rider can request a rewind before the first seating tick or right after a second rider boards.
        group.forEach(RidingRewind::positionInSeat);
        Vec3 displacement = point.subtract(target.position());
        for (Entity member : group) {
            Vec3 destination = member == target ? point : member.position().add(displacement);
            member.snapTo(destination, member.getYRot(), member.getXRot());
            resetInterpolation(member);
            member.syncPosition = true;
            stopMotion(member);
        }

        var packet = new ClientboundCustomPayloadPacket(new Net.VehicleRewind(root.getId(), root.position(), root.getYRot(), root.getXRot()));
        var level = (ServerLevel) root.level();
        level.getChunkSource().sendToTrackingPlayersFiltered(root, packet, observer -> observer.getRootVehicle() != root);
        for (Entity member : group) {
            if (member instanceof ServerPlayer rider) {
                // Apply the vehicle correction before the player acknowledges their new position.
                rider.connection.send(packet);
                float headYaw = rider.getYHeadRot();
                rider.connection.teleport(rider.getX(), rider.getY(), rider.getZ(), rider.getYRot(), rider.getXRot());
                rider.setYHeadRot(headYaw);
                rider.connection.resetPosition();
            }
        }
    }

    static void stopMotion(Entity member) {
        member.setDeltaMovement(Vec3.ZERO);
        MomentumService.clearMotionEffects(member);
        member.fallDistance = 0;
        member.syncVelocity = true;
        Net.motion(member);
    }

    static void correctClient(Entity root, Net.VehicleRewind packet) {
        root.snapTo(packet.position(), packet.yaw(), packet.pitch());
        root.getSelfAndPassengers().forEach(member -> {
            positionInSeat(member);
            member.setOldPosAndRot();
            member.fallDistance = 0;
            resetInterpolation(member);
        });
    }

    private static void positionInSeat(Entity member) {
        Entity parent = member.getVehicle();
        if (parent == null) return;
        float yaw = member.getYRot(), pitch = member.getXRot(), headYaw = member.getYHeadRot();
        parent.positionRider(member);
        member.setYRot(yaw);
        member.setXRot(pitch);
        member.setYHeadRot(headYaw);
    }

    private static void resetInterpolation(Entity member) {
        if (member.isInterpolating()) member.getInterpolation().cancel();
        member.lerpMotion(Vec3.ZERO);
        member.setDeltaMovement(Vec3.ZERO);
        // Experimental minecarts replay a separate queue even after a normal position update.
        if (member instanceof AbstractMinecart cart && cart.getBehavior() instanceof NewMinecartBehavior movement) {
            movement.lerpSteps.clear();
            movement.currentLerpSteps.clear();
            movement.currentLerpStepsTotalWeight = 0;
            movement.setOldLerpValues();
        }
    }
}
