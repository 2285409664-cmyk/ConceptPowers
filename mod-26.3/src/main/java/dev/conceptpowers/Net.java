package dev.conceptpowers;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class Net {
    public static final int CAST_ON=0,CAST_OFF=1,PREPARE=2,SECONDARY=3,MODE=4,STRENGTH=5,ROUTE=6,CHOOSE=7,ROCKET_RELEASE=8,EMPTY_SWING=9,ROCKET_HOVER=10,LIGHT_MOVE=11,LIGHT_CANCEL=12,DRAW_PREVIEW=13;
    static final int LAST_ACTION = DRAW_PREVIEW;
    // Only the game thread requests or flushes HUD snapshots.
    private static final java.util.Set<ServerPlayer> pendingSync =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private Net() {}
    public record Action(int action,int value) implements CustomPacketPayload {
        public static final Type<Action> TYPE=new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID,"action"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Action> CODEC=StreamCodec.of((b,p)->{b.writeVarInt(p.action);b.writeVarInt(p.value);},b->new Action(b.readVarInt(),b.readVarInt()));
        public Type<Action> type(){return TYPE;}
    }
    public record Sync(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Sync> TYPE=new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID,"sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Sync> CODEC=StreamCodec.of((b,p)->b.writeNbt(p.data),b->new Sync(b.readNbt()));
        public Type<Sync> type(){return TYPE;}
    }
    public record BombSync(CompoundTag data) implements CustomPacketPayload {
        public static final Type<BombSync> TYPE=new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID,"bomb_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf,BombSync> CODEC=StreamCodec.of((b,p)->b.writeNbt(p.data),b->new BombSync(b.readNbt()));
        public Type<BombSync> type(){return TYPE;}
    }
    public record Motion(int id,double x,double y,double z,int inertiaTicks,int lightStepTicks,int selfDashTailTicks) implements CustomPacketPayload {
        public static final Type<Motion> TYPE=new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID,"motion"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Motion> CODEC=StreamCodec.of((b,p)->{
            b.writeVarInt(p.id); b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z);
            b.writeVarInt(p.inertiaTicks); b.writeVarInt(p.lightStepTicks); b.writeVarInt(p.selfDashTailTicks);
        },b->new Motion(b.readVarInt(),b.readDouble(),b.readDouble(),b.readDouble(),b.readVarInt(),b.readVarInt(),b.readVarInt()));
        public Type<Motion> type(){return TYPE;}
    }
    public record BowAmmo(int id, boolean netherite) implements CustomPacketPayload {
        public static final Type<BowAmmo> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "bow_ammo"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BowAmmo> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeVarInt(packet.id()); buf.writeBoolean(packet.netherite());
        }, buf -> new BowAmmo(buf.readVarInt(), buf.readBoolean()));
        public Type<BowAmmo> type() { return TYPE; }
    }

    public record ArrowFlight(int id, Vec3 position, Vec3 velocity, boolean embedded) implements CustomPacketPayload {
        public static final Type<ArrowFlight> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "arrow_flight"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ArrowFlight> CODEC = StreamCodec.of((buffer, packet) -> {
            buffer.writeVarInt(packet.id);
            Vec3.STREAM_CODEC.encode(buffer, packet.position);
            Vec3.STREAM_CODEC.encode(buffer, packet.velocity);
            buffer.writeBoolean(packet.embedded);
        }, buffer -> new ArrowFlight(buffer.readVarInt(), Vec3.STREAM_CODEC.decode(buffer),
                Vec3.STREAM_CODEC.decode(buffer), buffer.readBoolean()));
        public Type<ArrowFlight> type() { return TYPE; }
    }
    public record VehicleRewind(int id, Vec3 position, float yaw, float pitch) implements CustomPacketPayload {
        public static final Type<VehicleRewind> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "vehicle_rewind"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VehicleRewind> CODEC = StreamCodec.of((buffer, packet) -> {
            buffer.writeVarInt(packet.id);
            Vec3.STREAM_CODEC.encode(buffer, packet.position);
            buffer.writeFloat(packet.yaw);
            buffer.writeFloat(packet.pitch);
        }, buffer -> new VehicleRewind(buffer.readVarInt(), Vec3.STREAM_CODEC.decode(buffer), buffer.readFloat(), buffer.readFloat()));
        public Type<VehicleRewind> type() { return TYPE; }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        var r=event.registrar("0.3.1-beta3-26.3");
        r.executesOn(net.neoforged.neoforge.network.registration.HandlerThread.NETWORK)
            .playToServer(Action.TYPE, Action.CODEC, (packet, ctx) -> {
                if (ctx.player() instanceof ServerPlayer sender && ActionIntake.accept(sender, packet.action)) {
                    ctx.enqueueWork(() -> {
                        if (ctx.player() == sender) RootServices.action(sender, packet.action, packet.value);
                    });
                }
            });
        r.playToClient(Sync.TYPE,Sync.CODEC);
        r.playToClient(BombSync.TYPE,BombSync.CODEC);
        r.playToClient(Motion.TYPE,Motion.CODEC);
        r.playToClient(VehicleRewind.TYPE, VehicleRewind.CODEC);
        r.playToClient(BowAmmo.TYPE, BowAmmo.CODEC);
        r.playToClient(ArrowFlight.TYPE, ArrowFlight.CODEC);
    }
    public static void bombs(ServerPlayer player,CompoundTag snapshot){PacketDistributor.sendToPlayer(player,new BombSync(snapshot));}
    public static void sync(ServerPlayer p) {
        pendingSync.add(p);
    }

    static void flush(ServerPlayer p, boolean heartbeat) {
        if (!pendingSync.remove(p) && !heartbeat) return;
        PacketDistributor.sendToPlayer(p,new Sync(AbilitySnapshot.forPlayer(p)));
    }
    static void bowAmmo(ServerPlayer archer, ServerPlayer viewer, boolean netherite) {
        var packet = new BowAmmo(archer.getId(), netherite);
        if (viewer == null) PacketDistributor.sendToPlayersTrackingEntity(archer, packet);
        else PacketDistributor.sendToPlayer(viewer, packet);
    }

    static void arrowFlight(AbstractArrow arrow) {
        PacketDistributor.sendToPlayersTrackingEntity(arrow,
                new ArrowFlight(arrow.getId(), arrow.position(), arrow.getDeltaMovement(),
                        ((ArrowFlightAccess)arrow).conceptpowers$isEmbedded()));
    }
    public static void motion(Entity e){
        var v=e.getDeltaMovement();
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(e,new Motion(e.getId(),v.x,v.y,v.z,
            MomentumService.remainingInertia(e),MomentumService.remainingLightStep(e),MomentumService.selfDashTailTicks(e)));
    }
}
