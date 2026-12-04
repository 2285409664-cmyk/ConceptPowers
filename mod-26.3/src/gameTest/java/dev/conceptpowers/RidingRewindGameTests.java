package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID)
public final class RidingRewindGameTests {
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> {
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "rewind_boat_seat"), RidingRewindGameTests::boat);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "rewind_cart_interpolation"), RidingRewindGameTests::interpolation);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "rewind_nested_cart"), RidingRewindGameTests::cart);
            registry.register(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "rewind_protected_rider"), RidingRewindGameTests::protectedRider);
        });
    }

    private static final class Rider extends ServerPlayer {
        final List<Packet<?>> sent = new ArrayList<>();

        Rider(ServerLevel level) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "RewindRider"), ClientInformation.createDefault());
            new ServerGamePacketListenerImpl(level.getServer(), new net.minecraft.network.Connection(PacketFlow.SERVERBOUND), this,
                    CommonListenerCookie.createInitial(getGameProfile(), false)) {
                @Override public void send(Packet<?> packet) { sent.add(packet); }
            };
            setGameMode(GameType.SURVIVAL);
        }

        void assertCorrection(GameTestHelper test, int rootId, Vec3 rootPosition) {
            int mount = -1, player = -1;
            for (int i = 0; i < sent.size(); i++) {
                if (sent.get(i) instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof Net.VehicleRewind packet
                    && packet.id() == rootId && near(packet.position(), rootPosition)) mount = i;
                if (sent.get(i) instanceof ClientboundPlayerPositionPacket) player = i;
            }
            test.assertTrue(mount >= 0 && player > mount, "Each rider must receive the root correction before teleport confirmation, received " + sent);
        }
        @Override public boolean canHarmPlayer(Player other) { return true; }
    }

    private static Rider record(GameTestHelper test, Vec3 destination) {
        var rider = new Rider(test.getLevel());
        rider.setPos(destination);
        RootServices.action(rider, Net.CHOOSE, Power.RESTORATION.ordinal());
        RestorationService.setCategory(rider, 2);
        RestorationService.recordTarget(rider, rider);
        return rider;
    }

    private static int count(Rider rider) {
        return State.of(rider).tag().getCompoundOrEmpty("records").getListOrEmpty(rider.getStringUUID()).size();
    }

    private static void board(GameTestHelper test, Entity passenger, Entity mount) {
        test.assertTrue(passenger.startRiding(mount, true, true), "The real mount must accept this passenger");
    }

    private static boolean near(Vec3 first, Vec3 second) { return first.distanceToSqr(second) < 1.0e-12; }

    private static void boat(GameTestHelper test) {
        var boat = test.spawn(EntityTypes.OAK_BOAT, BlockPos.ZERO.above(120));
        boat.setNoGravity(true);
        boat.setYRot(72);
        Vec3 destination = boat.position().add(0, 5, 0);
        var rider = record(test, destination);
        var driver = new Rider(test.getLevel());
        board(test, driver, boat);
        board(test, rider, boat);
        test.assertTrue(boat.getPassengers().get(1) == rider, "This test requires the second seat");
        boat.positionRider(driver);
        // Simulate input arriving before vanilla has positioned the newly boarded rider.
        rider.setPos(boat.position().add(1.25, 0, 0));
        double fee = Balance.POSITION_BASE + Math.ceil(rider.position().distanceTo(destination) * Balance.POSITION_PER_BLOCK);
        Vec3 beforeDriver = driver.position().subtract(boat.position());
        for (Entity member : boat.getSelfAndPassengers().toList()) {
            member.setDeltaMovement(.5, -.25, .1);
            member.fallDistance = 10;
        }
        rider.setYRot(159);
        rider.setXRot(23);
        rider.setYHeadRot(166);
        rider.sent.clear();
        driver.sent.clear();
        RestorationService.cast(rider);
        rider.assertCorrection(test, boat.getId(), boat.position());
        driver.assertCorrection(test, boat.getId(), boat.position());
        test.assertTrue(rider.getYRot() == 159 && rider.getXRot() == 23 && rider.getYHeadRot() == 166,
            "Native seating must not reset the rider's live view");
        test.assertTrue(near(destination, rider.position()) && near(beforeDriver, driver.position().subtract(boat.position())),
            "The selected seat must reach the on-foot record and the driver's seat must keep its offset");
        test.assertTrue(boat.getPassengers().get(1) == rider && boat.getFirstPassenger() == driver && boat.getYRot() == 72,
            "Rewind must keep the boat's rotation and both seat assignments");
        test.assertTrue(count(rider) == 0 && Math.abs(100 - fee - State.of(rider).energy()) < 1e-6,
            "Moving the entire boat costs one record and the distance of its selected rider");
        for (Entity member : boat.getSelfAndPassengers().toList())
            test.assertTrue(member.getDeltaMovement().equals(Vec3.ZERO) && member.fallDistance == 0, "Every occupant and the root must stop");
        test.runAfterDelay(2, () -> {
            try {
                boat.positionRider(rider);
                test.assertTrue(near(destination, rider.position()) && rider.getVehicle() == boat,
                    "A later seat update must place the player at the restored record");
            } finally {
                driver.discard();
                rider.discard();
                boat.discard();
            }
            test.succeed();
        });
    }

    private static void cart(GameTestHelper test) {
        var cart = test.spawn(EntityTypes.MINECART, BlockPos.ZERO.above(120));
        var pig = test.spawn(EntityTypes.PIG, BlockPos.ZERO.above(122));
        Vec3 destination = cart.position().add(0, 4, 0);
        var rider = record(test, destination);
        try {
            board(test, pig, cart);
            board(test, rider, pig);
            CompoundTag bottle = new CompoundTag();
            var records = State.of(rider).tag().getCompoundOrEmpty("records").getListOrEmpty(rider.getStringUUID());
            bottle.put(RestorationService.BOTTLE_RECORD, records.getCompoundOrEmpty(0).copy());
            test.assertTrue(RestorationService.restoreBottle(rider, rider, bottle), "A bottled record should move the outermost vehicle");
            cart.positionRider(pig);
            pig.positionRider(rider);
            test.assertTrue(rider.getRootVehicle() == cart && rider.getVehicle() == pig && near(rider.position(), destination),
                "A minecart with nested riders must stay intact and align the recorded entity");
        } finally {
            rider.discard();
            pig.discard();
            cart.discard();
        }
        test.succeed();
    }

    private static void interpolation(GameTestHelper test) {
        // The standard GameTest pack disables experimental minecarts. Exercise the actual alternate
        // movement implementation with an in-flight client step and a second queued server step.
        var cart = new Minecart(EntityTypes.MINECART, test.getLevel()) {
            private final NewMinecartBehavior movement = new NewMinecartBehavior(this);
            @Override public NewMinecartBehavior getBehavior() { return movement; }
        };
        Vec3 destination = new Vec3(10, 85, 4);
        cart.getBehavior().lerpSteps.add(NewMinecartBehavior.MinecartStep.ZERO);
        cart.getBehavior().currentLerpSteps.add(NewMinecartBehavior.MinecartStep.ZERO);
        cart.setDeltaMovement(1, 0, 0);
        RidingRewind.correctClient(cart, new Net.VehicleRewind(cart.getId(), destination, 32, 0));
        test.assertTrue(near(cart.position(), destination) && near(cart.getBehavior().oldLerp.position(), destination)
            && cart.getDeltaMovement().equals(Vec3.ZERO) && cart.getBehavior().lerpSteps.isEmpty()
            && !cart.getBehavior().cartHasPosRotLerp(), "A client minecart must drop both old paths at the corrected position");
        cart.discard();
        test.succeed();
    }

    private static void protectedRider(GameTestHelper test) {
        var boat = test.spawn(EntityTypes.OAK_BOAT, BlockPos.ZERO.above(120));
        Vec3 destination = boat.position().add(0, 5, 0);
        var rider = record(test, destination);
        var other = new Rider(test.getLevel());
        try {
            board(test, rider, boat);
            board(test, other, boat);
            boat.positionRider(rider);
            boat.positionRider(other);
            other.setGameMode(GameType.CREATIVE);
            Vec3 start = boat.position();
            Vec3 velocity = new Vec3(.3, -.2, 0);
            boat.setDeltaMovement(velocity);
            rider.fallDistance = 8;
            RestorationService.cast(rider);
            test.assertTrue(boat.position().equals(start) && boat.getDeltaMovement().equals(velocity)
                && rider.fallDistance == 8 && count(rider) == 1 && State.of(rider).energy() == 100,
                "A protected sibling must block all movement without charging or consuming the snapshot");
            other.setGameMode(GameType.SURVIVAL);
            State.of(rider).tag().putDouble("energy", 0);
            RestorationService.cast(rider);
            test.assertTrue(boat.position().equals(start) && boat.getDeltaMovement().equals(velocity) && count(rider) == 1,
                "Insufficient energy must leave the same mount, motion and record for a retry");
            State.of(rider).tag().putDouble("energy", 100);
            RestorationService.cast(rider);
            test.assertTrue(near(rider.position(), destination) && count(rider) == 0, "Retry should consume exactly the kept record");
        } finally {
            other.discard();
            rider.discard();
            boat.discard();
        }
        test.succeed();
    }
}
