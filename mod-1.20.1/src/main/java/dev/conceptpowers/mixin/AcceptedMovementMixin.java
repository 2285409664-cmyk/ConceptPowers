package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.LegacyPlayerMotion;
import dev.conceptpowers.VehicleRewindGuard;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class AcceptedMovementMixin implements VehicleRewindGuard {
    @Shadow public ServerPlayer player;
    @Shadow private Vec3 awaitingPositionFromClient;
    @Shadow private Entity lastVehicle;
    @Unique private int conceptpowers$rewoundVehicleId = -1;

    @Override public void conceptpowers$rewindVehicle(Entity vehicle) {
        conceptpowers$rewoundVehicleId = vehicle.getId();
        lastVehicle = null; // Vanilla's next connection tick seeds both movement baselines at the new position.
    }

    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerPlayer;getRootVehicle()Lnet/minecraft/world/entity/Entity;"), cancellable = true)
    private void conceptpowers$awaitVehicleCorrection(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        if (conceptpowers$rewoundVehicleId != -1 && awaitingPositionFromClient != null
                && player.getRootVehicle().getId() == conceptpowers$rewoundVehicleId) ci.cancel();
    }

    @Inject(method = "handleAcceptTeleportPacket", at = @At("RETURN"))
    private void conceptpowers$finishVehicleCorrection(ServerboundAcceptTeleportationPacket packet, CallbackInfo ci) {
        if (awaitingPositionFromClient == null) conceptpowers$rewoundVehicleId = -1;
    }

    @WrapOperation(method = {"handleMovePlayer", "handleMoveVehicle"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;checkMovementStatistics(DDD)V"))
    private void conceptpowers$acceptedMovement(ServerPlayer player, double dx, double dy, double dz,
                                                Operation<Void> original) {
        LegacyPlayerMotion.set(player, new Vec3(dx, dy, dz));
        original.call(player, dx, dy, dz);
    }
}
