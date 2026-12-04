package dev.conceptpowers;

import java.util.HashSet;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class Net {
    public static final int CAST_ON=0, CAST_OFF=1, PREPARE=2, SECONDARY=3, MODE=4, STRENGTH=5, ROUTE=6, CHOOSE=7,
            ROCKET_RELEASE=8, EMPTY_SWING=9, ROCKET_HOVER=10, LIGHT_MOVE=11, LIGHT_CANCEL=12, DRAW_PREVIEW=13;
    static final int LAST_ACTION = DRAW_PREVIEW;
    private static final String PROTOCOL = "5";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ConceptPowers.MODID,"main"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    // Only the game thread requests or flushes HUD snapshots.
    private static final java.util.Set<ServerPlayer> pendingSync =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private Net() {}

    public record Action(int action, int value) {}
    public record Sync(CompoundTag data) {}
    public record BombSync(CompoundTag data) {}
    public record Motion(int id,double x,double y,double z,int inertiaTicks,int lightStepTicks,int selfDashTailTicks) {}

    public record BowAmmo(int id, boolean netherite) {}

    public record ArrowFlight(int id, Vec3 position, Vec3 velocity, boolean embedded) {
        private void write(FriendlyByteBuf buffer) {
            buffer.writeVarInt(id);
            buffer.writeDouble(position.x); buffer.writeDouble(position.y); buffer.writeDouble(position.z);
            buffer.writeDouble(velocity.x); buffer.writeDouble(velocity.y); buffer.writeDouble(velocity.z);
            buffer.writeBoolean(embedded);
        }
        private static ArrowFlight read(FriendlyByteBuf buffer) {
            int id = buffer.readVarInt();
            var position = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            var velocity = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            return new ArrowFlight(id, position, velocity, buffer.readBoolean());
        }
    }

    public record RewoundVehicle(int id, double x, double y, double z, float yaw, float pitch) {}

    public static void register() {
        CHANNEL.messageBuilder(Action.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((packet, buf) -> { buf.writeVarInt(packet.action); buf.writeVarInt(packet.value); })
                .decoder(buf -> new Action(buf.readVarInt(), buf.readVarInt()))
                .consumerNetworkThread((packet, context) -> {
                    var ctx = context.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null && ActionIntake.accept(sender, packet.action)) {
                        ctx.enqueueWork(() -> {
                            if (ctx.getSender() == sender) RootServices.action(sender, packet.action, packet.value);
                        });
                    }
                    ctx.setPacketHandled(true);
                }).add();
        CHANNEL.messageBuilder(Sync.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((packet, buf) -> buf.writeNbt(packet.data)).decoder(buf -> new Sync(readTag(buf)))
                .consumerMainThread((packet, ctx) -> ClientMain.accept(packet.data)).add();
        CHANNEL.messageBuilder(BombSync.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((packet, buf) -> buf.writeNbt(packet.data)).decoder(buf -> new BombSync(readTag(buf)))
                .consumerMainThread((packet, ctx) -> BombCountdownOverlay.accept(packet.data)).add();
        CHANNEL.messageBuilder(Motion.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((packet, buf) -> {
                    buf.writeVarInt(packet.id);
                    buf.writeDouble(packet.x);
                    buf.writeDouble(packet.y);
                    buf.writeDouble(packet.z);
                    buf.writeVarInt(packet.inertiaTicks);
                    buf.writeVarInt(packet.lightStepTicks);
                    buf.writeVarInt(packet.selfDashTailTicks);
                })
                .decoder(buf -> new Motion(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt()))
                .consumerMainThread((packet, ctx) -> ClientMain.motion(packet.id, packet.x, packet.y, packet.z,
                        packet.inertiaTicks, packet.lightStepTicks, packet.selfDashTailTicks)).add();
        CHANNEL.messageBuilder(RewoundVehicle.class, 4, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((packet, buf) -> {
                    buf.writeVarInt(packet.id);
                    buf.writeDouble(packet.x); buf.writeDouble(packet.y); buf.writeDouble(packet.z);
                    buf.writeFloat(packet.yaw); buf.writeFloat(packet.pitch);
                })
                .decoder(buf -> new RewoundVehicle(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat()))
                .consumerMainThread((packet, ctx) -> ClientMain.rewoundVehicle(packet)).add();
        CHANNEL.messageBuilder(BowAmmo.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((packet, buf) -> { buf.writeVarInt(packet.id()); buf.writeBoolean(packet.netherite()); })
                .decoder(buf -> new BowAmmo(buf.readVarInt(), buf.readBoolean()))
                .consumerMainThread((packet, ctx) -> ClientMain.bowAmmo(packet)).add();
        CHANNEL.messageBuilder(ArrowFlight.class, 5, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ArrowFlight::write).decoder(ArrowFlight::read)
                .consumerMainThread((packet, ctx) -> ClientMain.arrowFlight(packet)).add();
    }

    static void rewoundVehicle(Entity root, ChunkPos originalChunk, List<Entity> group) {
        // Forge 47 exposes chunk viewers. Include the passengers explicitly: a newly mounted client
        // may not be in the vanilla tracker yet. Clients without the entity ignore the correction.
        var level = (ServerLevel) root.level();
        var viewers = new HashSet<>(level.getChunkSource().chunkMap.getPlayers(originalChunk, false));
        for (Entity member : group) if (member instanceof ServerPlayer rider) viewers.add(rider);
        var update = new RewoundVehicle(root.getId(), root.getX(), root.getY(), root.getZ(), root.getYRot(), root.getXRot());
        var packet = CHANNEL.toVanillaPacket(update, NetworkDirection.PLAY_TO_CLIENT);
        for (ServerPlayer viewer : viewers) viewer.connection.send(packet);
    }

    private static CompoundTag readTag(FriendlyByteBuf buffer) {
        CompoundTag tag = buffer.readNbt();
        return tag == null ? new CompoundTag() : tag;
    }

    public static void action(int id, int value) {
        ClientMain.beforeAction(id);
        CHANNEL.sendToServer(new Action(id, value));
    }

    public static void bombs(ServerPlayer player, CompoundTag snapshot) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new BombSync(snapshot));
    }

    public static void sync(ServerPlayer player) {
        pendingSync.add(player);
    }

    static void flush(ServerPlayer player, boolean heartbeat) {
        if (!pendingSync.remove(player) && !heartbeat) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Sync(AbilitySnapshot.forPlayer(player)));
    }

    static void bowAmmo(ServerPlayer archer, ServerPlayer viewer, boolean netherite) {
        var packet = new BowAmmo(archer.getId(), netherite);
        if (viewer == null) CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> archer), packet);
        else CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), packet);
    }

    static void arrowFlight(AbstractArrow arrow) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> arrow),
                new ArrowFlight(arrow.getId(), arrow.position(), arrow.getDeltaMovement(),
                        ((ArrowFlightAccess)arrow).conceptpowers$isEmbedded()));
    }

    public static void motion(Entity entity) {
        var velocity = entity.getDeltaMovement();
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> entity),
                new Motion(entity.getId(), velocity.x, velocity.y, velocity.z,
                        MomentumService.remainingInertia(entity), MomentumService.remainingLightStep(entity), MomentumService.selfDashTailTicks(entity)));
    }
}
