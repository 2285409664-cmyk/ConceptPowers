package dev.conceptpowers;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;

@EventBusSubscriber(modid = ConceptPowers.MODID, value = Dist.CLIENT)
final class ClientNet {
    @SubscribeEvent
    public static void register(RegisterClientPayloadHandlersEvent event) {
        event.register(Net.Sync.TYPE, (packet, ctx) -> ClientMain.accept(packet.data()));
        event.register(Net.BombSync.TYPE, (packet, ctx) -> BombCountdownOverlay.accept(packet.data()));
        event.register(Net.VehicleRewind.TYPE, (packet, ctx) -> {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            if (level == null) return;
            var root = level.getEntity(packet.id());
            if (root != null) RidingRewind.correctClient(root, packet);
        });
        event.register(Net.BowAmmo.TYPE, (packet, ctx) -> ClientMain.bowAmmo(packet));
        event.register(Net.ArrowFlight.TYPE, (packet, ctx) -> ClientMain.arrowFlight(packet));
        event.register(Net.Motion.TYPE, (packet, ctx) -> ClientMain.motion(packet));
    }

    static void action(int id, int value) {
        ClientMain.beforeAction(id);
        ClientPacketDistributor.sendToServer(new Net.Action(id, value));
    }
}
