package dev.conceptpowers;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.event.RenderLevelStageEvent;

/** Fuse progress painted onto the target's existing geometry, never onto a bounding-box shell. */
@EventBusSubscriber(modid = ConceptPowers.MODID, value = Dist.CLIENT)
public final class BombCountdownOverlay {
    private record Mark(int entityId, UUID uuid, BlockPos block, int blockState, int remaining, int duration) {}
    private static final Map<Integer, Mark> ENTITIES = new HashMap<>();
    private static final Map<BlockPos, Mark> BLOCKS = new HashMap<>();
    private static ClientLevel snapshotLevel;
    private static long snapshotTick;

    public static void accept(CompoundTag snapshot) {
        ENTITIES.clear();
        BLOCKS.clear();
        var mc = Minecraft.getInstance();
        snapshotLevel = mc.level;
        if (snapshot == null || mc.level == null
                || !mc.level.dimension().location().toString().equals(snapshot.getString("dimension"))) return;
        snapshotTick = mc.level.getGameTime();
        var bombs = snapshot.getList("bombs", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(64, bombs.size()); i++) {
            CompoundTag bomb = bombs.getCompound(i);
            int remaining = bomb.getInt("remaining"), duration = bomb.getInt("duration");
            if (remaining <= 0 || (duration != 60 && duration != 160) || remaining > duration) continue;
            if (bomb.contains("entityId") && bomb.hasUUID("entityUuid")) {
                int id = bomb.getInt("entityId");
                Mark mark = new Mark(id, bomb.getUUID("entityUuid"), null, 0, remaining, duration);
                ENTITIES.merge(id, mark, BombCountdownOverlay::sooner);
            } else if (bomb.contains("block") && bomb.contains("state")) {
                BlockPos pos = BlockPos.of(bomb.getLong("block"));
                Mark mark = new Mark(-1, null, pos, bomb.getInt("state"), remaining, duration);
                BLOCKS.merge(pos, mark, BombCountdownOverlay::sooner);
            }
        }
    }

    private static Mark sooner(Mark left, Mark right) {
        return left.remaining() <= right.remaining() ? left : right;
    }

    private static float progress(Mark mark, float partialTick) {
        var level = Minecraft.getInstance().level;
        if (mark == null || level == null || level != snapshotLevel) return -1;
        return BombFuseVisual.progress(mark.remaining(), mark.duration(),
                Math.max(0, level.getGameTime() - snapshotTick) + partialTick);
    }

    public static float progress(Entity entity, float partialTick) {
        Mark mark = ENTITIES.get(entity.getId());
        if (mark == null || !entity.getUUID().equals(mark.uuid()) || !entity.isAlive()) return -1;
        return progress(mark, partialTick);
    }

    public static RenderType surfaceType(float progress) {
        return ModelBakery.DESTROY_TYPES.get(BombFuseVisual.stage(progress));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (Minecraft.getInstance().level != snapshotLevel) {
            ENTITIES.clear();
            BLOCKS.clear();
            snapshotLevel = null;
        }
    }

    @SubscribeEvent public static void world(RenderLevelStageEvent event) {
        // Match vanilla block-breaking overlays. AFTER_PARTICLES uses a separate target in
        // Fabulous mode, where the multiplicative crack shader cannot blend with target surfaces.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != snapshotLevel || (BLOCKS.isEmpty() && ENTITIES.isEmpty())) return;
        float partialTick = event.getPartialTick();
        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        // Share vanilla's crumbling buffer at its normal world-rendering stage.
        var buffers = mc.renderBuffers().crumblingBufferSource();
        boolean rendered = false;
        for (Mark mark : BLOCKS.values()) {
            float fraction = progress(mark, partialTick);
            BlockPos pos = mark.block();
            if (fraction < 0 || Vec3.atCenterOf(pos).distanceToSqr(camera) > 64 * 64
                    || !mc.level.hasChunkAt(pos) || !event.getFrustum().isVisible(new AABB(pos))) continue;
            var state = mc.level.getBlockState(pos);
            if (Block.getId(state) != mark.blockState()) continue;
            pose.pushPose();
            pose.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
            VertexConsumer decal = new SheetedDecalTextureGenerator(buffers.getBuffer(surfaceType(fraction)), pose.last().pose(), pose.last().normal(), 1);
            ModelData modelData = mc.level.getModelDataManager().getAt(pos);
            mc.getBlockRenderer().renderBreakingTexture(state, pos, mc.level, pose, decal, modelData == null ? ModelData.EMPTY : modelData);
            var blockEntity = mc.level.getBlockEntity(pos);
            if (blockEntity != null) mc.getBlockEntityRenderDispatcher().render(blockEntity, partialTick, pose, surfaceBuffers(decal));
            pose.popPose();
            rendered = true;
        }
        for (Mark mark : ENTITIES.values()) {
            Entity entity = mc.level.getEntity(mark.entityId());
            if (entity == null || entity.isInvisible()) continue;
            float fraction = progress(entity, partialTick);
            if (fraction < 0 || entity.position().distanceToSqr(camera) > 64 * 64
                    || !event.getFrustum().isVisible(entity.getBoundingBox())) continue;
            var renderer = mc.getEntityRenderDispatcher().getRenderer(entity);
            if (renderer == null || renderer instanceof LivingEntityRenderer<?, ?>) continue; // Already painted by its layer.
            pose.pushPose();
            Vec3 offset = renderer.getRenderOffset(entity, partialTick);
            pose.translate(Mth.lerp(partialTick, entity.xOld, entity.getX()) - camera.x + offset.x,
                    Mth.lerp(partialTick, entity.yOld, entity.getY()) - camera.y + offset.y,
                    Mth.lerp(partialTick, entity.zOld, entity.getZ()) - camera.z + offset.z);
            VertexConsumer decal = new SheetedDecalTextureGenerator(buffers.getBuffer(surfaceType(fraction)), pose.last().pose(), pose.last().normal(), 1);
            // Replay only actual model geometry for arrows, dropped items and other non-living renderers.
            // Labels, leashes, outlines and glint passes are discarded instead of becoming floating warnings.
            renderer.render(entity, Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot()), partialTick,
                    pose, surfaceBuffers(decal), mc.getEntityRenderDispatcher().getPackedLightCoords(entity, partialTick));
            pose.popPose();
            rendered = true;
        }
        if (rendered) buffers.endBatch();
    }

    static MultiBufferSource surfaceBuffers(VertexConsumer decal) {
        return type -> type.affectsCrumbling() && type.mode() == VertexFormat.Mode.QUADS
                && (type.format() == DefaultVertexFormat.NEW_ENTITY || type.format() == DefaultVertexFormat.BLOCK)
                ? decal : DISCARD;
    }

    private static final VertexConsumer DISCARD = new VertexConsumer() {
        public VertexConsumer vertex(double x, double y, double z) { return this; }
        public VertexConsumer color(int red, int green, int blue, int alpha) { return this; }
        public VertexConsumer uv(float u, float v) { return this; }
        public VertexConsumer overlayCoords(int u, int v) { return this; }
        public VertexConsumer uv2(int u, int v) { return this; }
        public VertexConsumer normal(float x, float y, float z) { return this; }
        public void endVertex() {}
        public void defaultColor(int r, int g, int b, int a) {}
        public void unsetDefaultColor() {}
    };
}
