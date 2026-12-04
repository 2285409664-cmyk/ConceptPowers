package dev.conceptpowers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Private, bounded waypoints: one return destination and at most two quiet history rings. */
@EventBusSubscriber(modid = ConceptPowers.MODID, value = Dist.CLIENT)
public final class RestorationMarkers {
    private static final int READY = 0xFF92E8D1;
    private static final int TOO_FAR = 0xFFE8B778;
    private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static ClientLevel renderedLevel;
    private static long renderedTick;
    private static boolean projected;

    private static boolean visible(Minecraft mc) {
        return mc.player != null && mc.level != null && !mc.player.isSpectator()
            && !mc.options.hideGui && mc.screen == null
            && ClientMain.data.getInt("power") == 3 && ClientMain.data.getInt("mode") == 2;
    }

    private static ListTag markers() {
        return ClientMain.data.getCompound("positionMarkers").getList("markers", Tag.TAG_COMPOUND);
    }

    private static boolean current(Minecraft mc, CompoundTag marker) {
        return marker.getLong("remaining") > ClientMain.snapshotAgeTicks()
            && mc.level.dimension().location().toString().equals(marker.getString("dimension"))
            && Double.isFinite(marker.getDouble("x")) && Double.isFinite(marker.getDouble("y"))
            && Double.isFinite(marker.getDouble("z"));
    }

    @SubscribeEvent
    public static void world(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var mc = Minecraft.getInstance();
        projected = false;
        if (!visible(mc)) { renderedLevel = null; return; }
        ListTag records = markers();
        if (records.isEmpty()) return;
        VIEW_PROJECTION.set(event.getProjectionMatrix()).mul(event.getPoseStack().last().pose());
        camera = event.getCamera().getPosition();
        renderedLevel = mc.level;
        renderedTick = mc.level.getGameTime();
        projected = true;
        var source = mc.renderBuffers().bufferSource();
        var type = RenderType.lines();
        VertexConsumer vertices = null;
        PoseStack pose = event.getPoseStack();
        // The stage's model-view already contains camera rotation. Positions are camera-relative
        // doubles before conversion to floats, so distant world coordinates do not jitter.
        for (int i = 0; i < Math.min(3, records.size()); i++) {
            CompoundTag marker = records.getCompound(i);
            if (!current(mc, marker)) continue;
            Vec3 point = new Vec3(marker.getDouble("x"), marker.getDouble("y"), marker.getDouble("z"));
            boolean primary = marker.getBoolean("primary");
            double distance = point.distanceTo(camera);
            double limit = primary ? 96 : 32;
            if (distance > limit || !event.getFrustum().isVisible(new AABB(point.x - .6, point.y, point.z - .6,
                    point.x + .6, point.y + 1.2, point.z + .6))) continue;
            if (vertices == null) vertices = source.getBuffer(type);
            Vec3 relative = point.subtract(camera).add(0, .035, 0);
            float alpha = primary ? .85f : (float)(.3 * Math.min(1, (32 - distance) / 12));
            int color = marker.getBoolean("inRange") ? READY : TOO_FAR;
            ring(pose, vertices, relative, primary ? .42 : .23, color, alpha);
            if (primary) {
                segment(pose, vertices, relative.add(-.14, 0, 0), relative.add(.14, 0, 0), color, alpha);
                segment(pose, vertices, relative.add(0, 0, -.14), relative.add(0, 0, .14), color, alpha);
                for (int dash = 0; dash < 3; dash++) {
                    double y = .12 + dash * .19;
                    segment(pose, vertices, relative.add(0, y, 0), relative.add(0, y + .09, 0), color, alpha * .75f);
                }
            }
        }
        if (vertices != null) source.endBatch(type);
    }

    private static void ring(PoseStack pose, VertexConsumer vertices, Vec3 center, double radius, int color, float alpha) {
        for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10, b = (i + 1) * Math.PI / 10;
            segment(pose, vertices, center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius),
                center.add(Math.cos(b) * radius, 0, Math.sin(b) * radius), color, alpha);
        }
    }

    private static void segment(PoseStack pose, VertexConsumer vertices, Vec3 from, Vec3 to, int color, float alpha) {
        Vec3 normal = to.subtract(from).normalize();
        int a = net.minecraft.util.Mth.clamp(Math.round(alpha * 255), 0, 255);
        var p = pose.last();
        vertices.vertex(p.pose(), (float)from.x, (float)from.y, (float)from.z)
            .color(color >> 16 & 255, color >> 8 & 255, color & 255, a)
            .normal(p.normal(), (float)normal.x, (float)normal.y, (float)normal.z).endVertex();
        vertices.vertex(p.pose(), (float)to.x, (float)to.y, (float)to.z)
            .color(color >> 16 & 255, color >> 8 & 255, color & 255, a)
            .normal(p.normal(), (float)normal.x, (float)normal.y, (float)normal.z).endVertex();
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!visible(mc) || !projected || renderedLevel != mc.level
                || Math.abs(mc.level.getGameTime() - renderedTick) > 1) return;
        ListTag records = markers();
        // Only the true stack top gets a screen-space pointer, including through terrain.
        // Older positions remain depth-tested world rings and never cover the screen with labels.
        if (records.isEmpty()) return;
        CompoundTag marker = records.getCompound(0);
        if (!marker.getBoolean("primary") || !current(mc, marker)) return;
        Vec3 point = new Vec3(marker.getDouble("x"), marker.getDouble("y"), marker.getDouble("z"));
        double distance = point.distanceTo(mc.player.position());
        if (distance < 1.3 || point.distanceToSqr(camera) < .25) return;
        Vec3 relative = point.add(0, .8, 0).subtract(camera);
        Vector4f clip = new Vector4f((float)relative.x, (float)relative.y, (float)relative.z, 1).mul(VIEW_PROJECTION);
        var g = event.getGuiGraphics();
        int width = g.guiWidth(), height = g.guiHeight();
        var placement = MarkerProjection.place(clip.x, clip.y, clip.w, width, height,
            Math.max(80, ClientOverlays.reservedHeight(mc) + 30));
        if (placement == null) return;
        int x = (int)Math.round(placement.x()), y = (int)Math.round(placement.y());
        int color = marker.getBoolean("inRange") ? READY : TOO_FAR;
        diamond(g, x, y, 6, 0xC0182428);
        diamond(g, x, y, 4, color);
        g.fill(x, y, x + 1, y + 1, color);
        if (placement.edge()) {
            for (int i = 7; i <= 11; i++) {
                int tx = x - (int)Math.round(placement.directionX() * i);
                int ty = y - (int)Math.round(placement.directionY() * i);
                g.fill(tx, ty, tx + 1, ty + 1, color);
            }
        } else if (Math.abs(x - width / 2.0) < width * .12 && Math.abs(y - height / 2.0) < height * .16) {
            String text = Math.round(distance) + " m" + (marker.getBoolean("inRange") ? "" : " !");
            g.drawString(mc.font, text, x - mc.font.width(text) / 2, y + 10, color);
        }
    }

    private static void diamond(GuiGraphics g, int x, int y, int radius, int color) {
        for (int dx = -radius; dx <= radius; dx++) {
            int dy = radius - Math.abs(dx);
            g.fill(x + dx, y - dy, x + dx + 1, y - dy + 1, color);
            if (dy != 0) g.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, color);
        }
    }
}
