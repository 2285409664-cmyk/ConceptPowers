package dev.conceptpowers.mixin;

import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.client.event.EntityRenderersEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The public 1.20.1 getters cast to LivingEntityRenderer before callers can filter renderers. */
@Mixin(value = EntityRenderersEvent.AddLayers.class, remap = false)
public interface AddLayersAccess {
    @Accessor("renderers")
    Map<EntityType<?>, EntityRenderer<?>> conceptpowers$renderers();

    @Accessor("skinMap")
    Map<String, EntityRenderer<? extends Player>> conceptpowers$skinMap();
}
