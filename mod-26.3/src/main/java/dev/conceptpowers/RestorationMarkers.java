package dev.conceptpowers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.context.ContextKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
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
            && !mc.gui.hud.isHidden() && mc.gui.screen() == null
            && ClientMain.data.getIntOr("power", 0) == 3 && ClientMain.data.getIntOr("mode", 0) == 2;
    }

    private static ListTag markers() {
        return ClientMain.data.getCompoundOrEmpty("positionMarkers").getListOrEmpty("markers");
    }

    private static boolean current(Minecraft mc, CompoundTag marker) {
        return marker.getLongOr("remaining", 0L) > ClientMain.snapshotAgeTicks()
            && mc.level.dimension().identifier().toString().equals(marker.getStringOr("dimension", ""))
            && Double.isFinite(marker.getDoubleOr("x", 0D)) && Double.isFinite(marker.getDoubleOr("y", 0D))
            && Double.isFinite(marker.getDoubleOr("z", 0D));
    }

    private record Ring(Vec3 relative, boolean primary, int color, float alpha) {}
    private static final ContextKey<List<Ring>> RINGS =
        new ContextKey<>(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "restoration_markers"));

    @SubscribeEvent
    public static void extract(ExtractLevelRenderStateEvent event) {
        var mc = Minecraft.getInstance();
        projected = false;
        if (!visible(mc)) { renderedLevel = null; return; }
        var records = markers();
        if (records.isEmpty()) return;
        var cameraState = event.getRenderState().cameraRenderState;
        VIEW_PROJECTION.set(cameraState.projectionMatrix).mul(cameraState.viewRotationMatrix);
        camera = event.getCamera().position();
        renderedLevel = event.getLevel();
        renderedTick = renderedLevel.getGameTime();
        projected = true;
        var rings = new ArrayList<Ring>(3);
        for (int i = 0; i < Math.min(3, records.size()); i++) {
            var marker = records.getCompoundOrEmpty(i);
            if (!current(mc, marker)) continue;
            var point = new Vec3(marker.getDoubleOr("x", 0), marker.getDoubleOr("y", 0), marker.getDoubleOr("z", 0));
            boolean primary = marker.getBooleanOr("primary", false);
            double distance = point.distanceTo(camera);
            if (distance > (primary ? 96 : 32) || !event.getFrustum().isVisible(new AABB(
                    point.x - .6, point.y, point.z - .6, point.x + .6, point.y + 1.2, point.z + .6))) continue;
            float alpha = primary ? .85f : (float)(.3 * Math.min(1, (32 - distance) / 12));
            rings.add(new Ring(point.subtract(camera).add(0, .035, 0), primary,
                marker.getBooleanOr("inRange", false) ? READY : TOO_FAR, alpha));
        }
        event.getRenderState().setRenderData(RINGS, List.copyOf(rings));
    }

    @SubscribeEvent
    public static void submit(SubmitCustomGeometryEvent event) {
        var rings = event.getLevelRenderState().getRenderData(RINGS);
        if (rings == null || rings.isEmpty()) return;
        event.getSubmitNodeCollector().submitCustomGeometry(event.getPoseStack(), RenderTypes.lines(), (pose, vertices) -> {
            for (var mark : rings) {
                var relative = mark.relative();
                ring(pose, vertices, relative, mark.primary() ? .42 : .23, mark.color(), mark.alpha());
                if (!mark.primary()) continue;
                segment(pose, vertices, relative.add(-.14, 0, 0), relative.add(.14, 0, 0), mark.color(), mark.alpha());
                segment(pose, vertices, relative.add(0, 0, -.14), relative.add(0, 0, .14), mark.color(), mark.alpha());
                for (int dash = 0; dash < 3; dash++) {
                    double y = .12 + dash * .19;
                    segment(pose, vertices, relative.add(0, y, 0), relative.add(0, y + .09, 0), mark.color(), mark.alpha() * .75f);
                }
            }
        });
    }

    private static void ring(PoseStack.Pose pose, VertexConsumer vertices, Vec3 center, double radius, int color, float alpha) {
        for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10, b = (i + 1) * Math.PI / 10;
            segment(pose, vertices, center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius),
                center.add(Math.cos(b) * radius, 0, Math.sin(b) * radius), color, alpha);
        }
    }

    private static void segment(PoseStack.Pose pose, VertexConsumer vertices, Vec3 from, Vec3 to, int color, float alpha) {
        Vec3 normal = to.subtract(from).normalize();
        int a = Math.clamp(Math.round(alpha * 255), 0, 255);
        var p = pose;
        vertices.addVertex(p, (float)from.x, (float)from.y, (float)from.z)
            .setColor(color >> 16 & 255, color >> 8 & 255, color & 255, a)
            .setNormal(p, (float)normal.x, (float)normal.y, (float)normal.z).setLineWidth(2F);
        vertices.addVertex(p, (float)to.x, (float)to.y, (float)to.z)
            .setColor(color >> 16 & 255, color >> 8 & 255, color & 255, a)
            .setNormal(p, (float)normal.x, (float)normal.y, (float)normal.z).setLineWidth(2F);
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
        CompoundTag marker = records.getCompoundOrEmpty(0);
        if (!marker.getBooleanOr("primary", false) || !current(mc, marker)) return;
        Vec3 point = new Vec3(marker.getDoubleOr("x", 0D), marker.getDoubleOr("y", 0D), marker.getDoubleOr("z", 0D));
        double distance = point.distanceTo(mc.player.position());
        if (distance < 1.3 || point.distanceToSqr(camera) < .25) return;
        Vec3 relative = point.add(0, .8, 0).subtract(camera);
        Vector4f clip = new Vector4f((float)relative.x, (float)relative.y, (float)relative.z, 1).mul(VIEW_PROJECTION);
        var g = event.getGuiGraphics();
        int width = g.guiWidth(), height = g.guiHeight();
        var placement = MarkerProjection.place(clip.x, clip.y, clip.w, width, height,
            Math.max(80, Math.max(mc.gui.hud.leftHeight, mc.gui.hud.rightHeight) + 30));
        if (placement == null) return;
        int x = (int)Math.round(placement.x()), y = (int)Math.round(placement.y());
        int color = marker.getBooleanOr("inRange", false) ? READY : TOO_FAR;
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
            String text = Math.round(distance) + " m" + (marker.getBooleanOr("inRange", false) ? "" : " !");
            g.text(mc.font, text, x - mc.font.width(text) / 2, y + 10, color);
        }
    }

    private static void diamond(GuiGraphicsExtractor g, int x, int y, int radius, int color) {
        for (int dx = -radius; dx <= radius; dx++) {
            int dy = radius - Math.abs(dx);
            g.fill(x + dx, y - dy, x + dx + 1, y - dy + 1, color);
            if (dy != 0) g.fill(x + dx, y + dy, x + dx + 1, y + dy + 1, color);
        }
    }
}
