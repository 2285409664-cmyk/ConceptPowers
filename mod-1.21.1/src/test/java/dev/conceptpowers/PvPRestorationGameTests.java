package dev.conceptpowers;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("conceptpowers")
@PrefixGameTestTemplate(false)
public final class PvPRestorationGameTests {
    @GameTest(template = "volley_empty")
    public static void positionAndBottleRecheckPvPBeforeTeleportOrMotionReset(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            p.record(2, p.target);
            CompoundTag bottle = new CompoundTag();
            bottle.put(RestorationService.BOTTLE_RECORD, p.stack(p.target).getCompound(0).copy());
            Vec3 motion = new Vec3(0.4, -0.3, 0);
            p.target.setDeltaMovement(motion);
            p.target.setKnownMovement(motion);
            p.target.fallDistance = 9;
            p.level.getServer().setPvpAllowed(false);
            p.cast(p.target);  // Even at exactly the recorded position it would cancel a fall.
            helper.assertTrue(p.target.getDeltaMovement().equals(motion) && p.target.getKnownMovement().equals(motion)
                    && p.target.fallDistance == 9 && p.stack(p.target).size() == 1 && p.energy() == 100,
                "blocked position restore must retain motion, accumulated fall, energy and its valid record");
            Vec3 prior = p.target.position();
            p.target.setPos(prior.add(3, 0, 0));
            helper.assertFalse(RestorationService.restoreBottle(p.caster, p.target, bottle),
                "a bottle prepared earlier must check current PvP permissions");
            helper.assertTrue(p.target.position().equals(prior.add(3, 0, 0)) && p.energy() == 100,
                "a denied bottle must leave position and energy intact");
            p.level.getServer().setPvpAllowed(true);
            p.target.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            p.cast(p.target);
            p.target.gameMode.changeGameModeForPlayer(GameType.SPECTATOR);
            p.cast(p.target);
            helper.assertTrue(p.stack(p.target).size() == 1 && p.energy() == 100,
                "creative and spectator targets must keep their protections");
            p.target.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            p.cast(p.target);
            helper.assertTrue(p.target.position().equals(prior) && p.target.getDeltaMovement().equals(Vec3.ZERO)
                    && p.target.fallDistance == 0 && p.stack(p.target).isEmpty() && p.energy() < 100,
                "an allowed hostile rewind must teleport, reset motion, consume the record and spend energy");
            p.level.getServer().setPvpAllowed(false);
            p.record(2, p.caster);
            Vec3 self = p.caster.position();
            p.caster.setPos(self.add(1, 1, 0));
            p.cast(p.caster);
            helper.assertTrue(p.caster.position().equals(self) && p.stack(p.caster).isEmpty(),
                "self restoration remains usable with PvP disabled");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void reducedHungerChecksFriendlyFireAtUseButFoodAndHealingCanHelpAllies(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            p.target.getFoodData().setFoodLevel(5);
            p.record(1, p.target);
            p.target.getFoodData().setFoodLevel(15);
            p.team.setAllowFriendlyFire(false);
            p.level.getScoreboard().addPlayerToTeam(p.caster.getScoreboardName(), p.team);
            p.level.getScoreboard().addPlayerToTeam(p.target.getScoreboardName(), p.team);
            p.cast(p.target);
            helper.assertTrue(p.target.getFoodData().getFoodLevel() == 15 && p.stack(p.target).size() == 1 && p.energy() == 100,
                "disabling friendly fire after recording must prevent hostile hunger loss");
            p.team.setAllowFriendlyFire(true);
            p.cast(p.target);
            helper.assertTrue(p.target.getFoodData().getFoodLevel() == 5 && p.stack(p.target).isEmpty() && p.energy() < 100,
                "enabling friendly fire must allow the same record to be used");
            p.level.getServer().setPvpAllowed(false);
            p.target.getFoodData().setFoodLevel(18);
            p.record(1, p.target);
            p.target.getFoodData().setFoodLevel(12);
            p.cast(p.target);
            helper.assertTrue(p.target.getFoodData().getFoodLevel() == 18 && p.stack(p.target).isEmpty(),
                "cooperative restoration must be able to feed protected players");
            p.record(0, p.target);
            float savedHealth = p.target.getHealth();
            p.target.setHealth(savedHealth - 2);
            p.cast(p.target);
            helper.assertTrue(p.target.getHealth() == savedHealth && p.stack(p.target).isEmpty(),
                "cooperative restoration must be able to heal protected players");
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void positionOfVehicleRequiresPermissionForIndirectRiders(GameTestHelper helper) {
        try (Probe p = new Probe(helper)) {
            Vec3 point = p.target.position();
            Boat mount = new Boat(p.level, point.x, point.y, point.z);
            Boat nested = new Boat(p.level, point.x, point.y, point.z);
            try {
                p.record(2, mount);
                mount.setPos(point.add(5, 0, 0));
                helper.assertTrue(nested.startRiding(mount, true) && p.target.startRiding(nested, true),
                    "a player must ride the inner vehicle before the position rewind");
                p.level.getServer().setPvpAllowed(false);
                p.cast(mount);
                helper.assertTrue(mount.position().equals(point.add(5, 0, 0)) && p.stack(mount).size() == 1 && p.energy() == 100,
                    "targeting an outer vehicle must not move a protected indirect rider");
                p.target.stopRiding();
                p.cast(mount);
                helper.assertTrue(mount.position().equals(point) && p.stack(mount).isEmpty() && p.energy() < 100,
                    "a saved vehicle can still rewind once the protected rider dismounts");
            } finally {
                p.target.stopRiding();
                nested.discard();
                mount.discard();
            }
        }
        helper.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void walkingRecordRewindsBothBoatSeatsAndSurvivesNativeTick(GameTestHelper test) {
        try (Probe p = new Probe(test)) {
            Vec3 saved = p.caster.position();
            RootServices.action(p.caster, Net.MODE, 2);
            RootServices.action(p.caster, Net.PREPARE, 0);
            test.assertTrue(p.stack(p.caster).size() == 1 && !p.caster.isPassenger(), "V must record the walking player");
            var boat = new Boat(p.level, saved.x + 6, saved.y + 2, saved.z - 2);
            try {
                boat.setYRot(48);
                boat.setNoGravity(true);
                test.assertTrue(p.level.addFreshEntity(boat)
                    && p.target.startRiding(boat, true) && p.caster.startRiding(boat, true), "The recorded player must occupy the second seat");
                boat.positionRider(p.target);
                boat.positionRider(p.caster);
                p.caster.setYRot(30);
                p.caster.setXRot(18);
                p.target.setYRot(60);
                p.target.setXRot(-9);
                var translation = saved.subtract(p.caster.position());
                var expectedBoat = boat.position().add(translation);
                var expectedDriver = p.target.position().add(translation);
                var seatOrder = List.copyOf(boat.getPassengers());
                double fee = Balance.POSITION_BASE + Math.ceil(translation.length() * Balance.POSITION_PER_BLOCK);
                var motion = new Vec3(.4, -.1, .2);
                for (var member : new Entity[]{boat, p.caster, p.target}) {
                    member.setDeltaMovement(motion);
                    member.fallDistance = 9;
                }
                p.caster.setKnownMovement(motion);
                p.target.setKnownMovement(motion);
                var driverPackets = p.sent.get(p.target);
                var passengerPackets = p.sent.get(p.caster);
                driverPackets.clear();
                passengerPackets.clear();
                RootServices.action(p.caster, Net.CAST_ON, 0);
                test.assertTrue(p.stack(p.caster).isEmpty() && p.energy() == 100 - fee,
                    "One passenger rewind must spend a single passenger-distance fee and consume one record");
                test.assertTrue(near(p.caster.position(), saved) && near(boat.position(), expectedBoat)
                    && near(p.target.position(), expectedDriver) && !near(expectedBoat, saved) && boat.getPassengers().equals(seatOrder),
                    "The recorded rider's feet, root, and other seat must move together in the same order");
                test.assertTrue(boat.getYRot() == 48 && p.caster.getYRot() == 30 && p.caster.getXRot() == 18
                    && p.target.getYRot() == 60 && p.target.getXRot() == -9, "Preserve the current heading and aim of each occupant");
                for (var member : new Entity[]{boat, p.caster, p.target})
                    test.assertTrue(member.getDeltaMovement().equals(Vec3.ZERO) && member.fallDistance == 0,
                        "Rewinding must stop the motion and interrupted fall of " + member.getType());
                test.assertTrue(p.caster.getKnownMovement().equals(Vec3.ZERO) && p.target.getKnownMovement().equals(Vec3.ZERO),
                    "Both riders' server-known motion must also be cleared");
                var correction = driverPackets.stream().filter(ClientboundMoveVehiclePacket.class::isInstance)
                    .map(ClientboundMoveVehiclePacket.class::cast).findFirst().orElseThrow();
                var driverSeat = seatPacket(driverPackets);
                var rearSeat = seatPacket(passengerPackets);
                test.assertTrue(near(new Vec3(correction.getX(), correction.getY(), correction.getZ()), expectedBoat)
                    && driverPackets.indexOf(correction) < driverPackets.indexOf(driverSeat)
                    && near(new Vec3(driverSeat.getX(), driverSeat.getY(), driverSeat.getZ()), expectedDriver)
                    && near(new Vec3(rearSeat.getX(), rearSeat.getY(), rearSeat.getZ()), saved),
                    "Correct the locally driven boat before its driver's teleport and send both clients their own seat");
                for (var sent : List.of(driverPackets, passengerPackets)) {
                    var rootUpdates = sent.stream().filter(packet -> packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof Net.VehicleRewind).toList();
                    test.assertTrue(rootUpdates.size() == 1, "Each boat occupant must receive exactly one root correction");
                    var rootPacket = (ClientboundCustomPayloadPacket) rootUpdates.getFirst();
                    var rewind = (Net.VehicleRewind) rootPacket.payload();
                    test.assertTrue(sent.indexOf(rootPacket) < sent.indexOf(seatPacket(sent)) && rewind.id() == boat.getId()
                        && near(rewind.position(), expectedBoat) && rewind.yaw() == boat.getYRot() && rewind.pitch() == boat.getXRot(),
                        "Each occupant must receive the matching root position and heading before its own seat teleport");
                }
                p.level.tickNonPassenger(boat);
                test.assertTrue(near(p.caster.position(), saved) && near(p.target.position(), expectedDriver)
                    && near(boat.position(), expectedBoat) && boat.getPassengers().equals(seatOrder),
                    "On the next native riding tick neither occupant may snap back to an old seat");
            } finally {
                p.caster.stopRiding();
                p.target.stopRiding();
                boat.discard();
            }
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void bottledWalkingRecordMovesMinecartAndItsRider(GameTestHelper test) {
        try (Probe p = new Probe(test)) {
            Vec3 saved = p.caster.position();
            p.record(2, p.caster);
            var memory = new CompoundTag();
            memory.put(RestorationService.BOTTLE_RECORD, p.stack(p.caster).getCompound(0).copy());
            var bottle = new ItemStack(ModItems.MEMORY_BOTTLE.get());
            ItemData.put(bottle, memory);
            var cart = new Minecart(p.level, saved.x + 4, saved.y + 2, saved.z);
            try {
                cart.setNoGravity(true);
                test.assertTrue(p.level.addFreshEntity(cart) && p.caster.startRiding(cart, true), "Board a real minecart after recording");
                cart.positionRider(p.caster);
                Vec3 delta = saved.subtract(p.caster.position());
                Vec3 destination = cart.position().add(delta);
                double fee = Balance.POSITION_BASE + Math.ceil(delta.length() * Balance.POSITION_PER_BLOCK);
                State.of(p.caster).tag().putDouble("energy", fee - 1);
                Vec3 previous = cart.position();
                bottle.finishUsingItem(p.level, p.caster);
                test.assertTrue(bottle.getCount() == 1 && previous.equals(cart.position()) && p.energy() == fee - 1,
                    "An unpayable bottle must keep its memory, mount and energy intact");
                State.of(p.caster).tag().putDouble("energy", fee);
                bottle.finishUsingItem(p.level, p.caster);
                test.assertTrue(bottle.isEmpty() && p.energy() == 0 && p.caster.getVehicle() == cart
                    && near(cart.position(), destination) && near(p.caster.position(), saved),
                    "Finishing the bottle with the exact fee must rewind the minecart and consume only the bottle");
                p.level.tickNonPassenger(cart);
                test.assertTrue(p.caster.getVehicle() == cart && near(p.caster.position(), saved) && near(cart.position(), destination)
                    && p.stack(p.caster).size() == 1, "The following native cart tick must keep the rider at the saved spot");
            } finally {
                p.caster.stopRiding();
                cart.discard();
            }
        }
        test.succeed();
    }

    @GameTest(template = "volley_empty")
    public static void protectedPassengerInSiblingSeatBlocksMountedSelfRewind(GameTestHelper test) {
        try (Probe p = new Probe(test)) {
            Vec3 saved = p.caster.position();
            p.record(2, p.caster);
            var boat = new Boat(p.level, saved.x + 6, saved.y + 1, saved.z);
            var nested = new Minecart(p.level, boat.getX(), boat.getY(), boat.getZ());
            try {
                test.assertTrue(p.level.addFreshEntity(boat) && p.level.addFreshEntity(nested)
                    && p.caster.startRiding(boat, true) && nested.startRiding(boat, true)
                    && p.target.startRiding(nested, true), "Set up the protected nested rider beside the caster");
                boat.positionRider(p.caster);
                boat.positionRider(nested);
                nested.positionRider(p.target);
                Entity[] members = {boat, p.caster, nested, p.target};
                Vec3[] positions = java.util.Arrays.stream(members).map(Entity::position).toArray(Vec3[]::new);
                var motion = new Vec3(.4, -.1, .2);
                for (Entity member : members) {
                    member.setDeltaMovement(motion);
                    member.fallDistance = 7;
                }
                p.level.getServer().setPvpAllowed(false);
                RootServices.action(p.caster, Net.CAST_ON, 0);
                test.assertTrue(p.energy() == 100 && p.stack(p.caster).size() == 1,
                    "Protection of the other seat must run before consuming the caster's own record or energy");
                for (int i = 0; i < members.length; i++)
                    test.assertTrue(members[i].position().equals(positions[i]) && members[i].getDeltaMovement().equals(motion)
                        && members[i].fallDistance == 7, "A denied rewind must preserve every participant's physics");
                p.target.stopRiding();
                RootServices.action(p.caster, Net.CAST_OFF, 0);
                RootServices.action(p.caster, Net.CAST_ON, 0);
                var offset = saved.subtract(positions[1]);
                test.assertTrue(p.stack(p.caster).isEmpty() && near(p.caster.position(), saved)
                    && near(boat.position(), positions[0].add(offset)) && near(nested.position(), positions[2].add(offset))
                    && p.caster.getVehicle() == boat && nested.getVehicle() == boat,
                    "The same record must work once the protected passenger steps off");
            } finally {
                p.target.stopRiding();
                p.caster.stopRiding();
                nested.discard();
                boat.discard();
            }
        }
        test.succeed();
    }

    private static ClientboundPlayerPositionPacket seatPacket(List<Packet<?>> sent) {
        return sent.stream().filter(ClientboundPlayerPositionPacket.class::isInstance)
            .map(ClientboundPlayerPositionPacket.class::cast).findFirst().orElseThrow();
    }

    private static boolean near(Vec3 actual, Vec3 expected) {
        return actual.distanceToSqr(expected) < 1.0e-12;
    }

    private static final class Probe implements AutoCloseable {
        final ServerLevel level;
        final boolean oldPvP;
        final ServerPlayer caster, target;
        final PlayerTeam team;
        final Map<ServerPlayer, List<Packet<?>>> sent = new HashMap<>();

        Probe(GameTestHelper helper) {
            level = helper.getLevel();
            oldPvP = level.getServer().isPvpAllowed();
            level.getServer().setPvpAllowed(true);
            String id = UUID.randomUUID().toString().substring(0, 8);
            team = level.getScoreboard().addPlayerTeam("rewind" + id);
            caster = player("caster" + id);
            target = player("target" + id);
            Vec3 point = helper.absoluteVec(new Vec3(3.5, 80, 3.5));
            caster.setPos(point);
            target.setPos(point.add(0, 0, 2));
            State.of(caster).tag().putInt("power", Power.RESTORATION.ordinal());
            State.of(caster).tag().putDouble("energy", 100);
        }

        ServerPlayer player(String name) {
            GameProfile profile = new GameProfile(UUID.randomUUID(), name);
            ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
            // Exercise the real teleport handshake and capture the packets for each client.
            List<Packet<?>> packets = new ArrayList<>();
            sent.put(player, packets);
            new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) { packets.add(packet); }
            };
            return player;
        }

        void record(int category, Entity target) {
            RestorationService.setCategory(caster, category);
            RestorationService.recordTarget(caster, target);
        }

        ListTag stack(Entity target) {
            return State.of(caster).tag().getCompound("records").getList(target.getUUID().toString(), Tag.TAG_COMPOUND);
        }

        double energy() { return State.of(caster).energy(); }
        void cast(Entity target) { RestorationService.castTarget(caster, target); }

        @Override public void close() {
            level.getServer().setPvpAllowed(oldPvP);
            level.getScoreboard().removePlayerTeam(team);
            caster.discard();
            target.discard();
        }
    }
}
