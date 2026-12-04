package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class MountedRewindGameTests {
    private static FakePlayer player(GameTestHelper test) {
        return new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "RideRewind"));
    }

    private static void record(FakePlayer caster) {
        RootServices.action(caster, Net.CHOOSE, Power.RESTORATION.ordinal());
        RestorationService.setCategory(caster, 2);
        RestorationService.recordTarget(caster, caster);
    }

    private static int count(FakePlayer caster) {
        return State.of(caster).tag().getCompound("records").getList(caster.getStringUUID(), Tag.TAG_COMPOUND).size();
    }

    @GameTest(template = "volley_empty")
    public static void boatRewindMovesRidersAndRejectsStaleDriveInput(GameTestHelper test) {
        var level = test.getLevel();
        var caster = player(test);
        var connection = new DriverConnection(caster);
        var boat = test.spawn(EntityType.BOAT, 2, 3, 2);
        var cow = test.spawn(EntityType.COW, 2, 3, 2);
        try {
            Vec3 saved = boat.position().add(4, 2, 3);
            caster.setPos(saved);
            level.addNewPlayer(caster); // Real accepted movement updates this player's native chunk tracking.
            record(caster);
            boat.setYRot(35);
            caster.setYRot(41);
            caster.setXRot(-12);
            test.assertTrue(caster.startRiding(boat, true) && cow.startRiding(boat, true), "A real two-seat boat must take both riders");
            // Right after boarding the server has not yet applied the next seat update.
            caster.setPos(boat.position().add(.125, 0, -.125));
            double distance = caster.position().distanceTo(saved);
            for (Entity entity : List.of(caster, cow, boat)) {
                entity.setDeltaMovement(.2, -.5, .1);
                entity.fallDistance = 12;
            }
            var stale = new ServerboundMoveVehiclePacket(boat);
            RestorationService.cast(caster);
            test.assertTrue(caster.position().distanceToSqr(saved) < 1e-10 && count(caster) == 0 &&
                State.of(caster).energy() == 100 - Balance.POSITION_BASE - Math.ceil(distance * Balance.POSITION_PER_BLOCK),
                "Rewind must align the driver's feet and spend exactly one record/distance fee");
            test.assertTrue(boat.getPassengers().equals(List.of(caster, cow)) && caster.getYRot() == 41 && caster.getXRot() == -12,
                "Riding order and the driver's look direction must survive");
            test.assertTrue(connection.vehicleCorrection && connection.teleportId >= 0, "The driver must receive a vehicle correction and teleport handshake");
            for (Entity entity : List.of(caster, cow, boat)) {
                test.assertTrue(entity.getDeltaMovement().equals(Vec3.ZERO) && entity.fallDistance == 0, "Every moved body must reset motion and fall distance");
            }
            Vec3 destination = boat.position();
            connection.tick(); // Native lastVehicle now recognizes this boat again.
            connection.handleMoveVehicle(stale);
            test.assertTrue(boat.position().distanceToSqr(destination) < 1e-10, "In-flight old drive coordinates must not reverse a short rewind");
            connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(connection.teleportId));
            boat.positionRider(caster);
            boat.positionRider(cow);
            test.assertTrue(caster.position().distanceToSqr(saved) < 1e-10, "Native reseating must leave the driver at the recorded feet");
            Boat clientPrediction = new Boat(level, destination.x + .1, destination.y, destination.z);
            connection.handleMoveVehicle(new ServerboundMoveVehiclePacket(clientPrediction));
            test.assertTrue(boat.position().distanceToSqr(clientPrediction.position()) < 1e-10, "Fresh vehicle input must resume after the acknowledgement");
        } finally {
            caster.discard();
            cow.discard();
            boat.discard();
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void minecartTreeAndProtectedCopassenger(GameTestHelper test) {
        var caster = player(test);
        var other = player(test);
        var cart = test.spawn(EntityType.MINECART, 2, 3, 2);
        var seats = test.spawn(EntityType.BOAT, 2, 3, 2);
        try {
            Vec3 saved = cart.position().add(3, 4, 2);
            caster.setPos(saved);
            record(caster);
            caster.setPos(cart.position());
            test.assertTrue(seats.startRiding(cart, true) && other.startRiding(seats, true) && caster.startRiding(seats, true),
                "Mounts must form a cart/boat/two-passenger tree");
            Vec3 original = cart.position();
            RestorationService.cast(caster); // FakePlayer.canHarmPlayer denies third-party riders.
            test.assertTrue(State.of(caster).energy() == 100 && count(caster) == 1 && original.equals(cart.position())
                && seats.getPassengers().equals(List.of(other, caster)), "An ineligible sibling must prevent all movement and charges");
            other.stopRiding();
            State.of(caster).tag().putDouble("energy", 0);
            RestorationService.cast(caster);
            test.assertTrue(count(caster) == 1 && cart.position().equals(original), "Insufficient energy must keep the full ride and record");
            State.of(caster).tag().putDouble("energy", 100);
            // Deliver the same position through a memory bottle as well as testing the stack entry point above.
            CompoundTag bottle = new CompoundTag();
            bottle.put(RestorationService.BOTTLE_RECORD, State.of(caster).tag().getCompound("records")
                .getList(caster.getStringUUID(), Tag.TAG_COMPOUND).getCompound(0).copy());
            test.assertTrue(RestorationService.restoreBottle(caster, caster, bottle), "The bottled position must restore");
            cart.positionRider(seats);
            seats.positionRider(caster);
            test.assertTrue(caster.getRootVehicle() == cart && seats.getVehicle() == cart && caster.getVehicle() == seats
                && caster.position().distanceToSqr(saved) < 1e-10 && count(caster) == 1,
                "The nested cart must retain its whole riding chain and the bottle must leave stack records intact");
        } finally {
            caster.discard();
            other.discard();
            seats.discard();
            cart.discard();
        }
        test.succeed();
    }

    /** Run real vanilla movement/ACK handlers while collecting the outgoing packets instead of opening a socket. */
    private static final class DriverConnection extends ServerGamePacketListenerImpl {
        private boolean vehicleCorrection;
        private int teleportId = -1;

        DriverConnection(ServerPlayer player) {
            super(player.server, new Connection(PacketFlow.SERVERBOUND), player);
            player.connection = this;
        }

        @Override public void send(Packet<?> packet) {
            if (packet instanceof ClientboundMoveVehiclePacket) vehicleCorrection = true;
            if (packet instanceof ClientboundPlayerPositionPacket position) teleportId = position.getId();
        }
    }
}
