package dev.conceptpowers;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;

/** Stage countdowns on the target's existing geometry using the same native cracks as block breaking. */
@EventBusSubscriber(modid = ConceptPowers.MODID, value = Dist.CLIENT)
public final class BombCountdownOverlay {
    private record Mark(UUID uuid, int blockState, int remaining, int duration) {}
    private static final Map<Integer, Mark> ENTITIES = new HashMap<>();
    private static final Map<BlockPos, Mark> BLOCKS = new HashMap<>();
    private static ClientLevel snapshotLevel;
    private static long snapshotTick;

    public static void accept(CompoundTag snapshot) {
        ENTITIES.clear();
        BLOCKS.clear();
        snapshotLevel = Minecraft.getInstance().level;
        if (snapshot == null || snapshotLevel == null
                || !snapshotLevel.dimension().identifier().toString().equals(snapshot.getStringOr("dimension", ""))) return;
        snapshotTick = snapshotLevel.getGameTime();
        var entries = snapshot.getListOrEmpty("bombs");
        for (int i = 0; i < Math.min(64, entries.size()); i++) {
            CompoundTag bomb = entries.getCompoundOrEmpty(i);
            int remaining = bomb.getIntOr("remaining", 0), duration = bomb.getIntOr("duration", 0);
            if (remaining <= 0 || (duration != 60 && duration != 160) || remaining > duration) continue;
            UUID uuid = bomb.read("entityUuid", UUIDUtil.CODEC).orElse(null);
            if (bomb.contains("entityId") && uuid != null) {
                ENTITIES.merge(bomb.getIntOr("entityId", -1), new Mark(uuid, 0, remaining, duration), BombCountdownOverlay::sooner);
            } else if (bomb.contains("block") && bomb.contains("state")) {
                BLOCKS.merge(BlockPos.of(bomb.getLongOr("block", 0L)), new Mark(null, bomb.getIntOr("state", 0), remaining, duration), BombCountdownOverlay::sooner);
            }
        }
    }

    private static Mark sooner(Mark left, Mark right) {
        return left.remaining() <= right.remaining() ? left : right;
    }

    private static int stage(Mark mark, float partialTick) {
        if (snapshotLevel == null || mark == null) return -1;
        float progress = BombFuseVisual.progress(mark.remaining(), mark.duration(),
                Math.max(0, snapshotLevel.getGameTime() - snapshotTick) + partialTick);
        return progress < 0 ? -1 : BombFuseVisual.stage(progress);
    }

    static int stage(Entity entity, float partialTick) {
        Mark mark = ENTITIES.get(entity.getId());
        if (entity.level() != snapshotLevel || mark == null || !entity.getUUID().equals(mark.uuid()) || !entity.isAlive()) return -1;
        return stage(mark, partialTick);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (Minecraft.getInstance().level != snapshotLevel) {
            ENTITIES.clear();
            BLOCKS.clear();
            snapshotLevel = null;
        }
    }

    @SubscribeEvent public static void extract(ExtractLevelRenderStateEvent event) {
        if (event.getLevel() != snapshotLevel || BLOCKS.isEmpty()) return;
        var frame = event.getRenderState();
        Vec3 camera = event.getCamera().position();
        float partial = event.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Map<BlockPos, Integer> stages = new HashMap<>();
        for (var entry : BLOCKS.entrySet()) {
            BlockPos pos = entry.getKey();
            int stage = stage(entry.getValue(), partial);
            if (stage < 0 || Vec3.atCenterOf(pos).distanceToSqr(camera) > 64 * 64 || !snapshotLevel.hasChunkAt(pos)
                    || !event.getFrustum().isVisible(new AABB(pos))) continue;
            if (Block.getId(snapshotLevel.getBlockState(pos)) == entry.getValue().blockState()) stages.put(pos, stage);
        }
        if (stages.isEmpty()) return;
        // Merge simultaneous mining and fuse cracks; never paint the same faces twice.
        frame.blockBreakingRenderStates.removeIf(existing -> {
            if (!stages.containsKey(existing.blockPos())) return false;
            stages.merge(existing.blockPos(), existing.progress(), Math::max);
            return true;
        });
        stages.forEach((pos, progress) -> frame.blockBreakingRenderStates.add(
                new BlockBreakingRenderState(pos, snapshotLevel.getBlockState(pos), progress)));
        for (var entity : frame.blockEntityRenderStates) {
            Integer progress = stages.get(entity.blockPos);
            if (progress == null || entity.breakProgress != null && entity.breakProgress.progress() >= progress) continue;
            var pose = new PoseStack();
            pose.translate(entity.blockPos.getX() - camera.x, entity.blockPos.getY() - camera.y, entity.blockPos.getZ() - camera.z);
            entity.breakProgress = new CrumblingOverlay(progress, pose.last());
        }
    }
}
