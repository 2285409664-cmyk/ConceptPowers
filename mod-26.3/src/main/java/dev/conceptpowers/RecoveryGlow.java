package dev.conceptpowers;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Stationary recovery light: opacity changes, while the geometry stays anchored to the bar. */
final class RecoveryGlow {
    private RecoveryGlow() {}

    static void draw(GuiGraphicsExtractor g, int x, int y, int width, int filled, int abilityColor, double ageTicks) {
        double age = Math.max(0, ageTicks);
        // One gentle breath every 1.6 seconds, with a brief brighter onset.
        double breath = .5 + .5 * Math.cos(age * Math.PI / 16);
        double onset = Math.max(0, 1 - age / 10);
        int light = tintWhite(abilityColor);
        int rim = (int)Math.round(75 + 110 * breath + 35 * onset);
        int halo = (int)Math.round(6 + 22 * breath + 10 * onset);
        g.fill(x - 1, y - 2, x + width + 1, y, rgba(light, halo));
        g.fill(x - 1, y + 6, x + width + 1, y + 8, rgba(light, halo));
        g.fill(x - 2, y, x, y + 6, rgba(light, halo));
        g.fill(x + width, y, x + width + 2, y + 6, rgba(light, halo));
        g.fill(x, y, x + width, y + 1, rgba(light, rim));
        g.fill(x, y + 5, x + width, y + 6, rgba(light, rim));
        g.fill(x, y + 1, x + 1, y + 5, rgba(light, rim));
        g.fill(x + width - 1, y + 1, x + width, y + 5, rgba(light, rim));
        int amount = Math.max(0, Math.min(filled, width - 2));
        if (amount == 0) return;
        // Unfilled mana stays dark: animation must not imply resources the player does not have.
        g.fill(x + 1, y + 1, x + 1 + amount, y + 5, rgba(light, (int)(12 + 38 * breath + 15 * onset)));
        for (int i = 0; i < 9; i++) {
            int px = 7 + i * (width - 16) / 9;
            if (px >= amount) break;
            // Irregular phases avoid a travelling wave; each glint only brightens in place.
            double phase = (i * i * 13 + i * 7) % 23 * Math.PI / 11.5;
            double shimmer = Math.pow(.5 + .5 * Math.sin(age * Math.PI / 12 + phase), 4);
            int alpha = (int)Math.round(15 + 125 * shimmer);
            int py = y + 2 + (i % 2);
            g.fill(x + 1 + px, py, x + 1 + Math.min(amount, px + 2), py + 1, rgba(0xF2FFFF, alpha));
        }
    }

    private static int tintWhite(int color) {
        int r = ((color >> 16 & 255) + 255) / 2;
        int g = ((color >> 8 & 255) + 255) / 2;
        int b = ((color & 255) + 255) / 2;
        return r << 16 | g << 8 | b;
    }

    private static int rgba(int color, int alpha) {
        return Math.max(0, Math.min(alpha, 255)) << 24 | color & 0xFFFFFF;
    }
}
