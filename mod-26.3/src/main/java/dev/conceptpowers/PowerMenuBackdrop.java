package dev.conceptpowers;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import org.jspecify.annotations.Nullable;

/** GUI-only adapter, with a 100 ms visual tail that never delays returning player input. */
public final class PowerMenuBackdrop {
    private record Rect(int left, int top, int right, int bottom, int color) {}
    private record Key(int width, int height, PowerMenuEffects.Bounds bounds, int power, int tier, boolean reduced) {}
    private static Key cachedKey;
    private static List<Rect> base = List.of(), tint = List.of();
    private static PowerScreen closing;
    private static long closedAt;
    private static double closeAlpha;
    static boolean reducedMotion;
    private PowerMenuBackdrop() {}

    static void renderFade(GuiGraphicsExtractor g, float partial) {
        if (closing == null) return;
        Minecraft mc = Minecraft.getInstance();
        double elapsed = (System.nanoTime() - closedAt) / 1_000_000_000.0;
        if (elapsed >= .1 || mc.gui.screen() != null || mc.player == null || mc.level == null || mc.gui.hud.isHidden()) {
            closing = null; return;
        }
        closing.renderFadeOut(g, partial,
            closeAlpha * (1 - PowerMenuEffects.smooth(0, .1, elapsed)));
    }

    static void opened() { closing = null; }
    static void closed(PowerScreen screen, double opacity) {
        closing = screen; closedAt = System.nanoTime(); closeAlpha = opacity;
    }

    static void draw(GuiGraphicsExtractor graphics, PowerMenuLayout layout, PowerMenuEffects.Bounds self,
                     PowerMenuEffects.Settings settings, double elapsed, double modeElapsed) {
        // Keep the approved animation's composition independent of the larger controls.
        // Its original top-half gradient must not be stretched into a tall menu rectangle.
        int artWidth = Math.min(400, Math.max(0, layout.viewportWidth() - 16));
        int artLeft = (layout.viewportWidth() - artWidth) / 2;
        PowerMenuEffects.Bounds bounds = new PowerMenuEffects.Bounds(artLeft, 4, artLeft + artWidth, 174);
        Key key = new Key(layout.viewportWidth(), layout.viewportHeight(), bounds, settings.power(),
            settings.tier() >= 3 ? 3 : 0, settings.reduced());
        if (!key.equals(cachedKey)) {
            cachedKey = key;
            base = background(key, false);
            tint = background(key, true);
        }
        double tintOpacity = 0;
        int period = PowerMenuEffects.pulsePeriod(settings.power(), settings.mode());
        if (!settings.reduced() && settings.tier() >= 1 && period > 0) {
            double pulse = .5 - .5 * Math.cos(Math.max(0, modeElapsed) / period * Math.PI * 2);
            tintOpacity = settings.opacity() * (.06 + .12 * pulse);
        }
        var pixels = new ArrayList<Rect>();
        PowerMenuEffects.generate(key.width, key.height, bounds, self, settings, elapsed,
            (x1,y1,x2,y2,color) -> pixels.add(new Rect(x1,y1,x2,y2,color)));
        var pose = new Matrix3x2f(graphics.pose());
        var boundsOnScreen = new ScreenRectangle(0, 0, key.width, key.height).transformAxisAligned(pose);
        var scissor = graphics.peekScissorStack();
        if (scissor != null) boundsOnScreen = boundsOnScreen.intersection(scissor);
        if (boundsOnScreen != null) graphics.submitGuiElementRenderState(
            new Frame(pose, base, tint, pixels, settings.opacity(), tintOpacity, scissor, boundsOnScreen));
    }

    private static List<Rect> background(Key key, boolean tintOnly) {
        var runs = new ArrayList<Rect>();
        PowerMenuEffects.background(key.width, key.height, key.bounds, key.power, key.tier, key.reduced, tintOnly,
            (x1,y1,x2,y2,color) -> runs.add(new Rect(x1,y1,x2,y2,color)));
        return List.copyOf(runs);
    }

    // Submit one element for the entire backdrop. Thousands of individual fills would each
    // trigger an overlap search in the GUI layer sorter. Cached runs never change after extraction.
    private record Frame(Matrix3x2fc pose, List<Rect> base, List<Rect> tint, List<Rect> accents,
                         double opacity, double tintOpacity, @Nullable ScreenRectangle scissorArea,
                         ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }

        @Override public void buildVertices(VertexConsumer vertices) {
            emit(vertices, base, opacity);
            if (tintOpacity > 0) emit(vertices, tint, tintOpacity);
            emit(vertices, accents, 1);
        }

        private void emit(VertexConsumer vertices, List<Rect> rectangles, double opacity) {
            for (Rect r : rectangles) {
                int color = PowerMenuEffects.alpha(r.color, opacity);
                if ((color >>> 24) == 0) continue;
                vertices.addVertexWith2DPose(pose, r.left, r.top).setColor(color);
                vertices.addVertexWith2DPose(pose, r.left, r.bottom).setColor(color);
                vertices.addVertexWith2DPose(pose, r.right, r.bottom).setColor(color);
                vertices.addVertexWith2DPose(pose, r.right, r.top).setColor(color);
            }
        }
    }
}
