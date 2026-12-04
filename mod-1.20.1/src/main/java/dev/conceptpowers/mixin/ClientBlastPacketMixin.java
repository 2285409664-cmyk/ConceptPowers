package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.BlastMaterialOptions;
import java.util.ArrayDeque;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientBlastPacketMixin {
    @Shadow private ClientLevel level;
    @Unique private final ArrayDeque<Vec3> conceptpowers$materialBursts = new ArrayDeque<>();

    @Unique private ResourceKey<Level> conceptpowers$dimension;
    @Unique private long conceptpowers$lastMaterialTick;

    @Unique
    private void conceptpowers$discardOldBursts() {
        long age = level.getGameTime() - conceptpowers$lastMaterialTick;
        if (conceptpowers$dimension != level.dimension() || age < 0 || age > 5) conceptpowers$materialBursts.clear();
    }

    @Inject(method = "handleParticleEvent", at = @At("RETURN"))
    private void conceptpowers$markMaterial(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        if (packet.getParticle() instanceof BlastMaterialOptions) {
            conceptpowers$discardOldBursts();
            conceptpowers$dimension = level.dimension();
            conceptpowers$lastMaterialTick = level.getGameTime();
            if (conceptpowers$materialBursts.size() >= 64) conceptpowers$materialBursts.removeFirst();
            conceptpowers$materialBursts.addLast(new Vec3(packet.getX(), packet.getY(), packet.getZ()));
        }
    }

    @WrapOperation(method = "handleExplosion", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Explosion;finalizeExplosion(Z)V"))
    private void conceptpowers$renderMaterial(Explosion explosion, boolean showParticles, Operation<Void> original) {
        conceptpowers$discardOldBursts();
        boolean alreadyRendered = conceptpowers$materialBursts.removeFirstOccurrence(explosion.getPosition());
        original.call(explosion, showParticles && !alreadyRendered);
    }
}
