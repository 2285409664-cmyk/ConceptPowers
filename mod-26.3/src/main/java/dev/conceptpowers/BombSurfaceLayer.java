package dev.conceptpowers;

import com.google.common.reflect.TypeToken;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.RandomSource;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import net.neoforged.neoforge.client.submit.RenderPhaseKey;
import org.joml.Quaternionf;

/** Mirrors only surface geometry to the breaking pass while the original renderer submits each entity once. */
public final class BombSurfaceLayer implements SubmitNodeCollector {
    private static final ContextKey<Integer> STAGE = new ContextKey<>(
        Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "bomb_surface_stage"));
    private final SubmitNodeCollector root;
    private final OrderedSubmitNodeCollector output;
    private final CrumblingOverlay cracks;

    private BombSurfaceLayer(SubmitNodeCollector root, OrderedSubmitNodeCollector output, CrumblingOverlay cracks) {
        this.root = root;
        this.output = output;
        this.cracks = cracks;
    }

    public static void register(RegisterRenderStateModifiersEvent event) {
        event.registerEntityModifier(new TypeToken<EntityRenderer<Entity, EntityRenderState>>() {}, (entity, state) -> {
            int stage = BombCountdownOverlay.stage(entity, Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
            state.setRenderData(STAGE, stage < 0 ? null : stage);
        });
    }

    public static SubmitNodeCollector forEntity(SubmitNodeCollector collector, EntityRenderState state, PoseStack pose) {
        Integer stage = state.getRenderData(STAGE);
        if (stage == null || state.isInvisible || state.distanceToCameraSq > 64 * 64) return collector;
        return new BombSurfaceLayer(collector, collector, new CrumblingOverlay(stage, pose.last().copy()));
    }

    @Override public OrderedSubmitNodeCollector order(int order) {
        return new BombSurfaceLayer(root, root.order(order), cracks);
    }

    @Override public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type,
            int light, int overlay, int color, UvMapping uv, int outline) {
        output.submitModel(model, state, pose, type, light, overlay, color, uv, outline);
        output.submitCrumblingOverlay(model, state, pose, type, light, overlay, -1, cracks);
    }

    @Override public void submitItem(PoseStack pose, ItemDisplayContext display, int light, int overlay, int outline,
            int[] tints, ItemQuads quads, ItemStackRenderState.FoilType foil) {
        output.submitItem(pose, display, light, overlay, outline, tints, quads, foil);
        if (quads.all().isEmpty()) return;
        output.submitCustomGeometry(pose, ModelBakery.DESTROY_TYPES.get(cracks.progress()), (modelPose, vertices) -> {
            var decal = new SheetedDecalTextureGenerator(vertices, cracks.cameraPose(), 1);
            var instance = new QuadInstance();
            instance.setColor(-1);
            instance.setLightCoords(light);
            instance.setOverlayCoords(overlay);
            for (var quad : quads.all()) decal.putBakedQuad(modelPose, quad, instance);
        });
    }

    @Override public void submitBlockModel(PoseStack pose, RenderType type, List<BlockStateModelPart> parts,
            int[] tints, int light, int overlay, int outline) {
        output.submitBlockModel(pose, type, parts, tints, light, overlay, outline);
        if (type.affectsCrumbling()) output.submitBreakingBlockModel(pose, parts, cracks.progress(), type.hasBlending());
    }

    @Override public void submitMultiLayerBlockModel(PoseStack pose, List<BlockStateModelPart> parts,
            boolean translucent, int[] tints, int light, int overlay, int outline) {
        output.submitMultiLayerBlockModel(pose, parts, translucent, tints, light, overlay, outline);
        output.submitBreakingBlockModel(pose, parts, cracks.progress(), translucent);
    }

    @Override public void submitMovingBlock(PoseStack pose, MovingBlockRenderState state, int outline) {
        output.submitMovingBlock(pose, state, outline);
        var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state.blockState);
        var parts = new ArrayList<BlockStateModelPart>();
        model.collectParts(state, state.blockPos, state.blockState,
            RandomSource.create(state.blockState.getSeed(state.randomSeedPos)), parts);
        boolean translucent = parts.stream().anyMatch(part -> (part.materialFlags() & BakedQuad.FLAG_TRANSLUCENT) != 0);
        output.submitBreakingBlockModel(pose, parts, cracks.progress(), translucent);
    }

    @Override public void submitCustomGeometry(PoseStack pose, RenderType type, CustomGeometryRenderer geometry) {
        output.submitCustomGeometry(pose, type, geometry);
        if (!type.affectsCrumbling() || type.primitiveTopology() != PrimitiveTopology.QUADS
                || (type.format() != DefaultVertexFormat.ENTITY && type.format() != DefaultVertexFormat.BLOCK)) return;
        output.submitCustomGeometry(pose, ModelBakery.DESTROY_TYPES.get(cracks.progress()), (modelPose, vertices) ->
            geometry.render(modelPose, new SheetedDecalTextureGenerator(vertices, cracks.cameraPose(), 1)));
    }

    // Keep labels, shadows and third-party feature submissions on their original passes.
    @Override public void submitShadow(PoseStack pose, float radius, List<EntityRenderState.ShadowPiece> parts) { output.submitShadow(pose, radius, parts); }
    @Override public void submitNameTag(PoseStack pose, Vec3 offset, int y, Component name, boolean discrete, int light, CameraRenderState camera) { output.submitNameTag(pose, offset, y, name, discrete, light, camera); }
    @Override public void submitText(PoseStack pose, float x, float y, FormattedCharSequence text, boolean shadow, Font.DisplayMode mode, int light, int color, int background, int outline) { output.submitText(pose, x, y, text, shadow, mode, light, color, background, outline); }
    @Override public void submitTextBackground(PoseStack pose, float left, float top, float right, float bottom, int color, Font.DisplayMode mode, int light) { output.submitTextBackground(pose, left, top, right, bottom, color, mode, light); }
    @Override public void submitFlame(PoseStack pose, EntityRenderState state, Quaternionf orientation) { output.submitFlame(pose, state, orientation); }
    @Override public void submitLeash(PoseStack pose, EntityRenderState.LeashState leash) { output.submitLeash(pose, leash); }
    @Override public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack pose, RenderType type, int light, int overlay, int color, CrumblingOverlay existing) { output.submitCrumblingOverlay(model, state, pose, type, light, overlay, color, existing); }
    @Override public void submitBreakingBlockModel(PoseStack pose, List<BlockStateModelPart> parts, int stage, boolean translucent) { output.submitBreakingBlockModel(pose, parts, stage, translucent); }
    @Override public void submitShapeOutline(PoseStack pose, VoxelShape shape, RenderType type, int color, float width, boolean other) { output.submitShapeOutline(pose, shape, type, color, width, other); }
    @Override public void submitQuadParticleGroup(QuadParticleRenderState state) { output.submitQuadParticleGroup(state); }
    @Override public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState camera, boolean depth) { output.submitGizmoPrimitives(group, camera, depth); }
    @Override public <T extends SubmitNode, S extends T> void submitSpecial(RenderPhaseKey<T> phase, S node) { output.submitSpecial(phase, node); }
}
