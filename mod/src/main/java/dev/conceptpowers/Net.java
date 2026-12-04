package dev.conceptpowers;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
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
        public static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID,"action"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Action> CODEC=StreamCodec.of((b,p)->{b.writeVarInt(p.action);b.writeVarInt(p.value);},b->new Action(b.readVarInt(),b.readVarInt()));
        public Type<Action> type(){return TYPE;}
    }
    public record Sync(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Sync> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID,"sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Sync> CODEC=StreamCodec.of((b,p)->b.writeNbt(p.data),b->new Sync(b.readNbt()));
        public Type<Sync> type(){return TYPE;}
    }
    public record BombSync(CompoundTag data) implements CustomPacketPayload {
        public static final Type<BombSync> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID,"bomb_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf,BombSync> CODEC=StreamCodec.of((b,p)->b.writeNbt(p.data),b->new BombSync(b.readNbt()));
        public Type<BombSync> type(){return TYPE;}
    }
    public record Motion(int id,double x,double y,double z,int inertiaTicks,int lightStepTicks,int selfDashTailTicks) implements CustomPacketPayload {
        public static final Type<Motion> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID,"motion"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Motion> CODEC=StreamCodec.of((b,p)->{
            b.writeVarInt(p.id); b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z);
            b.writeVarInt(p.inertiaTicks); b.writeVarInt(p.lightStepTicks); b.writeVarInt(p.selfDashTailTicks);
        },b->new Motion(b.readVarInt(),b.readDouble(),b.readDouble(),b.readDouble(),b.readVarInt(),b.readVarInt(),b.readVarInt()));
        public Type<Motion> type(){return TYPE;}
    }
    public record BowAmmo(int id, boolean netherite) implements CustomPacketPayload {
        public static final Type<BowAmmo> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID, "bow_ammo"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BowAmmo> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeVarInt(packet.id()); buf.writeBoolean(packet.netherite());
        }, buf -> new BowAmmo(buf.readVarInt(), buf.readBoolean()));
        public Type<BowAmmo> type() { return TYPE; }
    }

    public record ArrowFlight(int id, Vec3 position, Vec3 velocity, boolean embedded) implements CustomPacketPayload {
        public static final Type<ArrowFlight> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID, "arrow_flight"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ArrowFlight> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeVarInt(packet.id);
            buf.writeVec3(packet.position);
            buf.writeVec3(packet.velocity);
            buf.writeBoolean(packet.embedded);
        }, buf -> new ArrowFlight(buf.readVarInt(), buf.readVec3(), buf.readVec3(), buf.readBoolean()));
        public Type<ArrowFlight> type() { return TYPE; }
    }
    public record VehicleRewind(int id, Vec3 position, float yaw, float pitch) implements CustomPacketPayload {
        public static final Type<VehicleRewind> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID, "vehicle_rewind"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VehicleRewind> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeVarInt(packet.id);
            buf.writeVec3(packet.position);
            buf.writeFloat(packet.yaw);
            buf.writeFloat(packet.pitch);
        }, buf -> new VehicleRewind(buf.readVarInt(), buf.readVec3(), buf.readFloat(), buf.readFloat()));
        public Type<VehicleRewind> type() { return TYPE; }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        var r=event.registrar("0.3-alpha27");
        r.executesOn(net.neoforged.neoforge.network.registration.HandlerThread.NETWORK)
            .playToServer(Action.TYPE, Action.CODEC, (packet, ctx) -> {
                if (ctx.player() instanceof ServerPlayer sender && ActionIntake.accept(sender, packet.action)) {
                    ctx.enqueueWork(() -> {
                        if (ctx.player() == sender) RootServices.action(sender, packet.action, packet.value);
                    });
                }
            });
        r.playToClient(Sync.TYPE,Sync.CODEC,(packet,ctx)->ctx.enqueueWork(()->ClientMain.accept(packet.data)));
        r.playToClient(BombSync.TYPE,BombSync.CODEC,(packet,ctx)->ctx.enqueueWork(()->BombCountdownOverlay.accept(packet.data)));
        r.playToClient(Motion.TYPE,Motion.CODEC,(packet,ctx)->ctx.enqueueWork(()->ClientMain.motion(packet)));
        r.playToClient(BowAmmo.TYPE, BowAmmo.CODEC, (packet, ctx) -> ctx.enqueueWork(() -> ClientMain.bowAmmo(packet)));
        r.playToClient(ArrowFlight.TYPE, ArrowFlight.CODEC, (packet, ctx) -> ctx.enqueueWork(() -> ClientMain.arrowFlight(packet)));
        r.playToClient(VehicleRewind.TYPE, VehicleRewind.CODEC, (packet, ctx) -> ctx.enqueueWork(() -> ClientMain.rewindVehicle(packet)));
    }
    public static void action(int id,int value){ClientMain.beforeAction(id);PacketDistributor.sendToServer(new Action(id,value));}
    public static void bombs(ServerPlayer player,CompoundTag snapshot){PacketDistributor.sendToPlayer(player,new BombSync(snapshot));}
    public static void sync(ServerPlayer p) {
        pendingSync.add(p);
    }

    static void flush(ServerPlayer p, boolean heartbeat) {
        if (!pendingSync.remove(p) && !heartbeat) return;
        PacketDistributor.sendToPlayer(p,new Sync(AbilitySnapshot.forPlayer(p)));
    }
    public static void motion(Entity e){
        var v=e.getDeltaMovement();
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(e,new Motion(e.getId(),v.x,v.y,v.z,
            MomentumService.remainingInertia(e),MomentumService.remainingLightStep(e),MomentumService.selfDashTailTicks(e)));
    }
    static void bowAmmo(ServerPlayer archer, ServerPlayer viewer, boolean netherite) {
        var packet = new BowAmmo(archer.getId(), netherite);
        if (viewer == null) PacketDistributor.sendToPlayersTrackingEntity(archer, packet);
        else PacketDistributor.sendToPlayer(viewer, packet);
    }

    static void arrowFlight(AbstractArrow arrow) {
        PacketDistributor.sendToPlayersTrackingEntity(arrow, new ArrowFlight(arrow.getId(), arrow.position(),
            arrow.getDeltaMovement(), ((ArrowFlightAccess)arrow).conceptpowers$isEmbedded()));
    }
    static void rewindVehicle(Entity root, java.util.List<Entity> group) {
        var packet = new ClientboundCustomPayloadPacket(new VehicleRewind(root.getId(), root.position(), root.getYRot(), root.getXRot()));
        var watchers = ((ServerLevel) root.level()).getChunkSource().chunkMap.getPlayersWatching(root);
        var recipients = new java.util.HashSet<>(watchers);
        // Riders also need the correction when boarding and rewinding in the same tracking tick.
        for (Entity member : group) if (member instanceof ServerPlayer rider) recipients.add(rider);
        for (ServerPlayer recipient : recipients) recipient.connection.send(packet);
    }
}
