package dev.conceptpowers;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** GUI-only adapter, with a 100 ms visual tail that never delays returning player input. */
public final class PowerMenuBackdrop {
    private record Rect(int left, int top, int right, int bottom, int color) {}
    private record Key(int width, int height, PowerMenuEffects.Bounds bounds, int power, int tier, boolean reduced) {}
    private static Key cachedKey;
    private static final List<Rect> base = new ArrayList<>(), tint = new ArrayList<>();
    private static PowerScreen closing;
    private static long closedAt;
    private static double closeAlpha;
    static boolean reducedMotion;
    private PowerMenuBackdrop() {}

    static void renderFade(GuiGraphics g, float partial) {
        if (closing == null) return;
        Minecraft mc = Minecraft.getInstance();
        double elapsed = (System.nanoTime() - closedAt) / 1_000_000_000.0;
        if (elapsed >= .1 || mc.screen != null || mc.player == null || mc.level == null || mc.options.hideGui) {
            closing = null; return;
        }
        closing.renderFadeOut(g, partial,
            closeAlpha * (1 - PowerMenuEffects.smooth(0, .1, elapsed)));
    }

    static void opened() { closing = null; }
    static void closed(PowerScreen screen, double opacity) {
        closing = screen; closedAt = System.nanoTime(); closeAlpha = opacity;
    }

    @SuppressWarnings("deprecation") // GuiGraphics batches this pass into a single submission.
    static void draw(GuiGraphics graphics, PowerMenuLayout layout, PowerMenuEffects.Bounds self,
                     PowerMenuEffects.Settings settings, double elapsed, double modeElapsed) {
        // Keep the approved animation's composition independent of the larger controls.
        // Its original top-half gradient must not be stretched into a tall menu rectangle.
        int artWidth = Math.min(400, Math.max(0, layout.viewportWidth() - 16));
        int artLeft = (layout.viewportWidth() - artWidth) / 2;
        PowerMenuEffects.Bounds bounds = new PowerMenuEffects.Bounds(artLeft, 4, artLeft + artWidth, 174);
        Key key = new Key(layout.viewportWidth(), layout.viewportHeight(), bounds, settings.power(),
            settings.tier() >= 3 ? 3 : 0, settings.reduced());
        if (!key.equals(cachedKey)) {
            cachedKey = key; base.clear(); tint.clear();
            PowerMenuEffects.background(key.width, key.height, bounds, key.power, key.tier, key.reduced, false,
                (x1,y1,x2,y2,color) -> base.add(new Rect(x1,y1,x2,y2,color)));
            PowerMenuEffects.background(key.width, key.height, bounds, key.power, key.tier, key.reduced, true,
                (x1,y1,x2,y2,color) -> tint.add(new Rect(x1,y1,x2,y2,color)));
        }
        // Without batching GuiGraphics.fill submits each tiny color run separately.
        graphics.drawManaged(() -> {
            paint(graphics, base, settings.opacity());
            int period = PowerMenuEffects.pulsePeriod(settings.power(), settings.mode());
            if (!settings.reduced() && settings.tier() >= 1 && period > 0) {
                double pulse = .5 - .5 * Math.cos(Math.max(0, modeElapsed) / period * Math.PI * 2);
                paint(graphics, tint, settings.opacity() * (.06 + .12 * pulse));
            }
            // Widgets and text are drawn afterwards; retain the original particle mask and motion.
            PowerMenuEffects.generate(key.width, key.height, bounds, self, settings, elapsed, graphics::fill);
        });
    }

    private static void paint(GuiGraphics graphics, List<Rect> rectangles, double opacity) {
        for (Rect rectangle : rectangles) {
            int color = PowerMenuEffects.alpha(rectangle.color, opacity);
            if ((color >>> 24) > 0) graphics.fill(rectangle.left, rectangle.top, rectangle.right, rectangle.bottom, color);
        }
    }
}
