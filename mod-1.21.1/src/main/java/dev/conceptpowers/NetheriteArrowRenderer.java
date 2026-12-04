package dev.conceptpowers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

public final class NetheriteArrowRenderer extends ArrowRenderer<NetheriteArrowEntity> {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
        ConceptPowers.MODID, "textures/entity/projectiles/netherite_arrow.png");

    public NetheriteArrowRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(NetheriteArrowEntity entity) {
        return TEXTURE;
    }

    @Override
    public void vertex(PoseStack.Pose pose, VertexConsumer vertices, int x, int y, int z,
                       float u, float v, int normalX, int normalY, int normalZ, int light) {
        // Vanilla shares the tail cap on both faces. The forward view includes the metal point.
        float faceU = normalX == 1 ? u + 5.0F / 32.0F : u;
        super.vertex(pose, vertices, x, y, z, faceU, v, normalX, normalY, normalZ, light);
    }
}
