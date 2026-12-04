package dev.conceptpowers;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForgeMod;

/** Server-owned fuel and activation; ordinary item use determines which hand receives a click. */
public final class RocketService {
    private static final Identifier FLIGHT_GRANT = Identifier.fromNamespaceAndPath("conceptpowers", "cross_rocket_flight");
    private static final Map<UUID, Flight> ACTIVE = new HashMap<>();
    private static final Set<UUID> RIGHT_CLICK_HELD = new HashSet<>();
    private static final double COST_PER_TICK = Balance.FLIGHT_COST_PER_SECOND / 20.0;

    private RocketService() {}

    private static final class Flight {
        final UUID rocketId;
        final float previousSpeed;
        float writtenSpeed;
        boolean hovering = true;
        long lastPaidTick = Long.MIN_VALUE;

        Flight(UUID rocketId, float previousSpeed) {
            this.rocketId = rocketId;
            this.previousSpeed = previousSpeed;
            this.writtenSpeed = previousSpeed;
        }
    }

    public static boolean isActive(ServerPlayer player) {
        return ACTIVE.containsKey(player.getUUID());
    }

    public static boolean isHovering(ServerPlayer player) {
        Flight flight = ACTIVE.get(player.getUUID());
        return flight != null && flight.hovering;
    }

    /** Double jump changes the flight mode; the running engine still burns fuel. */
    public static void toggleHover(ServerPlayer player) {
        Flight flight = ACTIVE.get(player.getUUID());
        if (flight == null) return;
        if (!hasSupply(player, flight) || !player.mayFly()) {
            stop(player);
            return;
        }
        flight.hovering = !flight.hovering;
        maintainFlight(player, flight);
        Net.sync(player);
        if (flight.hovering) {
            RootServices.msg(player, "message.conceptpowers.rocket.hover_resumed");
        } else {
            RootServices.msg(player, "message.conceptpowers.rocket.hover_disabled", Component.keybind("key.jump"));
        }
    }

    private static boolean hasSupply(ServerPlayer player, Flight flight) {
        ItemStack rocket = player.getOffhandItem();
        CompoundTag data = ItemData.get(rocket);
        return player.isAlive() && !player.isSpectator() && State.of(player).power() == Power.MOMENTUM
                && rocket.is(ModItems.CROSS_ROCKET.get()) && data.read(RocketItem.ID, net.minecraft.core.UUIDUtil.CODEC).isPresent()
                && flight.rocketId.equals(data.read(RocketItem.ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow());
    }

    /** Called by the client's use-key release edge, never by a timer. */
    public static void releaseRightClick(ServerPlayer player) {
        RIGHT_CLICK_HELD.remove(player.getUUID());
    }

    public static void use(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || !RIGHT_CLICK_HELD.add(player.getUUID())) return;
        if (isActive(player)) {
            stop(player);
            RootServices.msg(player, "message.conceptpowers.rocket.off");
            return;
        }

        State state = State.of(player);
        ItemStack rocket = player.getOffhandItem();
        if (state.power() != Power.MOMENTUM) {
            RootServices.msg(player, "message.conceptpowers.rocket.requires_momentum");
            return;
        }
        if (!rocket.is(ModItems.CROSS_ROCKET.get())) return;
        if (!player.isFallFlying()) {
            RootServices.msg(player, "message.conceptpowers.rocket.start_instructions", Component.keybind("key.use"));
            return;
        }
        if (RocketItem.remaining(rocket) <= 0 || state.energy() + 1.0E-7 < COST_PER_TICK) {
            RootServices.msg(player, "message.conceptpowers.rocket.insufficient");
            return;
        }

        AttributeInstance attribute = player.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        if (attribute == null) return;
        if (!attribute.hasModifier(FLIGHT_GRANT)) {
            attribute.addTransientModifier(new AttributeModifier(FLIGHT_GRANT, 1, AttributeModifier.Operation.ADD_VALUE));
        }
        if (!player.mayFly()) {
            attribute.removeModifier(FLIGHT_GRANT);
            RootServices.msg(player, "message.conceptpowers.rocket.flight_blocked");
            return;
        }

        CompoundTag data = ItemData.get(rocket);
        UUID rocketId = data.read(RocketItem.ID, net.minecraft.core.UUIDUtil.CODEC).isPresent() ? data.read(RocketItem.ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : UUID.randomUUID();
        data.store(RocketItem.ID, net.minecraft.core.UUIDUtil.CODEC, rocketId);
        ItemData.put(rocket, data);
        Flight flight = new Flight(rocketId, player.getAbilities().getFlyingSpeed());
        ACTIVE.put(player.getUUID(), flight);
        if (!payTick(player, rocket, flight)) {
            stop(player);
            return;
        }
        MomentumService.clearMotionEffects(player);
        player.stopFallFlying();
        player.setDeltaMovement(Vec3.ZERO);
        player.setKnownMovement(Vec3.ZERO);
        player.syncVelocity = true;
        maintainFlight(player, flight);
        Net.sync(player);
        RootServices.msg(player, "message.conceptpowers.rocket.started", Component.keybind("key.jump"));
    }

    public static void tick(ServerPlayer player) {
        Flight flight = ACTIVE.get(player.getUUID());
        if (flight == null) return;
        ItemStack rocket = player.getOffhandItem();
        if (!hasSupply(player, flight)) {
            stop(player);
            return;
        }
        if (!player.mayFly()) {
            stop(player);
            return;
        }
        if (!payTick(player, rocket, flight)) {
            stop(player);
            RootServices.msg(player, "message.conceptpowers.rocket.depleted");
            return;
        }
        maintainFlight(player, flight);
    }

    private static boolean payTick(ServerPlayer player, ItemStack rocket, Flight flight) {
        long now = State.now(player);
        if (flight.lastPaidTick == now) return true;
        int fuel = RocketItem.remaining(rocket);
        if (fuel <= 0) {
            rocket.shrink(1);
            return false;
        }
        if (!State.of(player).spend(COST_PER_TICK)) return false;
        CompoundTag data = ItemData.get(rocket);
        data.putInt(RocketItem.CAPACITY, RocketItem.capacity(rocket));
        data.putInt(RocketItem.FUEL, fuel - 1);
        ItemData.put(rocket, data);
        flight.lastPaidTick = now;
        return true;
    }

    private static void maintainFlight(ServerPlayer player, Flight flight) {
        // Scale the standard 0.05 creative-flight setting; vanilla movement retains its
        // normal acceleration, sprint modifier and item-use behavior.
        float speed = flyingSpeed(player);
        boolean changed = player.getAbilities().flying != flight.hovering || player.getAbilities().getFlyingSpeed() != speed;
        // Flight switches physics models. Keeping the elytra flag alive makes
        // the client combine gliding travel with the creative vertical handler.
        if (flight.hovering && player.isFallFlying()) player.stopFallFlying();
        player.getAbilities().flying = flight.hovering;
        player.getAbilities().setFlyingSpeed(speed);
        flight.writtenSpeed = speed;
        if (flight.hovering) player.fallDistance = 0;
        if (changed) player.onUpdateAbilities();
    }

    public static float flyingSpeed(ServerPlayer player) {
        double configured = Balance.FLIGHT_SPEED[State.of(player).tier()];
        return (float)(0.05 * (Double.isFinite(configured) && configured > 0 ? configured : 10) / 10.0);
    }

    public static void stop(ServerPlayer player) {
        Flight flight = ACTIVE.remove(player.getUUID());
        AttributeInstance attribute = player.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        if (attribute != null) attribute.removeModifier(FLIGHT_GRANT);
        if (flight == null) return;
        if (!player.mayFly()) player.getAbilities().flying = false;
        // Do not overwrite a speed value another mod has subsequently changed.
        if (player.getAbilities().getFlyingSpeed() == flight.writtenSpeed) {
            player.getAbilities().setFlyingSpeed(flight.previousSpeed);
        }
        player.onUpdateAbilities();
        Net.sync(player);
    }

    static void clearServerState() {
        ACTIVE.clear();
        RIGHT_CLICK_HELD.clear();
    }

    /** Call on logout/death as well as ordinary stopping to clear the input latch. */
    public static void clear(ServerPlayer player) {
        stop(player);
        releaseRightClick(player);
    }
}
