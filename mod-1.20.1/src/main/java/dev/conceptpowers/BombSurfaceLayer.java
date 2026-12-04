package dev.conceptpowers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import dev.conceptpowers.mixin.AddLayersAccess;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidArmorModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.EntityRenderersEvent;

/** Countdown cracks follow the existing posed model without changing its geometry. */
@OnlyIn(Dist.CLIENT)
public final class BombSurfaceLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {
    private final RenderLayer<T, ?> armor;

    @SuppressWarnings("unchecked")
    private BombSurfaceLayer(LivingEntityRenderer<T, M> renderer, EntityRendererProvider.Context context) {
        super(renderer);
        if (renderer.getModel() instanceof HumanoidModel<?>) {
            // The runtime model check keeps this cast paired with the renderer's own entity type.
            var parent = (RenderLayerParent<T, HumanoidModel<T>>)(RenderLayerParent<?, ?>)renderer;
            armor = new HumanoidArmorLayer<>(parent,
                new HumanoidArmorModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidArmorModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager());
        } else armor = null;
    }

    public static void register(EntityRenderersEvent.AddLayers event) {
        Set<EntityRenderer<?>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var renderers = (AddLayersAccess) event;
        for (var renderer : renderers.conceptpowers$renderers().values()) add(renderer, seen, event.getContext());
        for (var renderer : renderers.conceptpowers$skinMap().values()) add(renderer, seen, event.getContext());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void add(EntityRenderer<?> renderer, Set<EntityRenderer<?>> seen, EntityRendererProvider.Context context) {
        if (renderer instanceof LivingEntityRenderer living && seen.add(renderer)) {
            // Renderer and model type stay paired; the event only exposes wildcard types.
            living.addLayer(new BombSurfaceLayer(living, context));
        }
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, T entity,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        if (entity.isInvisible()) return;
        float progress = BombCountdownOverlay.progress(entity, partialTick);
        if (!Float.isFinite(progress) || progress < 0) return;
        // LivingEntityRenderer has already prepared this model and applied all body transforms.
        // Native crumbling projects the cracks onto each surface and supplies polygon offset.
        // Scaling the model here would visibly inflate the target.
        var cracks = new SheetedDecalTextureGenerator(
            buffers.getBuffer(BombCountdownOverlay.surfaceType(progress)), pose.last().pose(), pose.last().normal(), 1.0F);
        getParentModel().renderToBuffer(pose, cracks, packedLight, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        if (armor != null) {
            // Vanilla copies the parent's pose into separate armor models and honors NeoForge
            // item-model hooks, so equipped armor exposes the warning without changing the body.
            armor.render(pose, BombCountdownOverlay.surfaceBuffers(cracks), packedLight, entity,
                limbSwing, limbSwingAmount, partialTick, ageInTicks, netHeadYaw, headPitch);
        }
    }
}
