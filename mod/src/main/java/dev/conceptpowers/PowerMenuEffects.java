package dev.conceptpowers;

/** Pixel renderer ported from the approved quick-overlay-v1 preview. No world particles. */
final class PowerMenuEffects {
    static final int MAX_ALPHA = 76, MAX_PARTICLES = 33;
    private static final int W = 640, CELL = 2, COLS = W / CELL;
    private static final int[] THEMES = {0xD4DEE6, 0xF5AC70, 0x8FDAE6, 0xBEA5E5};
    private static final int[][] PALETTES = {{0}, {0xF5AC70,0xDD9867,0xF4D8A3,0xECD09A},
        {0xA9E2EA,0x76BBC9,0xEDF8F3,0xECD09A}, {0xBEA5E5,0xA18CBD,0xE6D6AD,0xECD09A}};
    @FunctionalInterface interface Sink { void rectangle(int left, int top, int right, int bottom, int argb); }
    record Bounds(double left, double top, double right, double bottom) {
        double width() { return right - left; }
        double height() { return bottom - top; }
        Bounds scaled(double scale) { return new Bounds(left / scale, top / scale, right / scale, bottom / scale); }
    }
    record Settings(int power, int tier, int mode, int strength, boolean terrain, boolean reduced, double opacity) {}
    record Statistics(int particles, int rectangles, int maximumAlpha) {}
    private PowerMenuEffects() {}
    static double clamp(double value) { return Math.max(0, Math.min(1, value)); }
    static double smooth(double start, double end, double value) {
        double u = clamp((value - start) / (end - start)); return u * u * (3 - 2 * u);
    }
    private static double frac(double n) { return n - Math.floor(n); }
    private static double noise(int i) { return frac(Math.sin(i * 77.73 + 9.2) * 43758.21); }
    static int alpha(int color, double opacity) {
        return (int)Math.round((color >>> 24) * clamp(opacity)) << 24 | color & 0xFFFFFF;
    }
    static int pulsePeriod(int power, int mode) { return power == 1 ? mode == 1 ? 3 : mode == 2 ? 8 : 0 : 0; }

    /** Cached four-pixel color runs: soft corners and a transparent theme column, never a panel slab. */
    static void background(int width, int height, Bounds panel, int power, int tier, boolean reduced,
                           boolean tintOnly, Sink sink) {
        if (width <= 0 || height <= 0) return;
        int theme = THEMES[Math.max(0, Math.min(power, 3))], cell = 4;
        double cx = (panel.left + panel.right) / 2, columnWidth = Math.max(90, panel.width() * .67);
        for (int y = 0; y < height; y += cell) {
            int run = 0, previous = 0;
            for (int x = 0; x <= ((width + cell - 1) / cell) * cell; x += cell) {
                int color = 0;
                if (x < width && !(y + cell > height * .5 && x + cell > width * .12 && x < width * .88)) {
                    double nx = Math.abs(x + 2 - width / 2.0) / (width / 2.0);
                    double ny = Math.abs(y + 2 - height / 2.0) / (height / 2.0);
                    double clear = 1 - smooth(height * .44, height * .50, y + 2)
                        * smooth(width * .06, width * .12, x + 2) * (1 - smooth(width * .88, width * .94, x + 2));
                    double edges = (.15 * Math.max(Math.pow(nx, 6), Math.pow(ny, 8)) + .15 * Math.pow(nx * ny, 3)) * clear;
                    double vertical = (.60 + .40 * smooth(0, 20, y + 2))
                        * (1 - smooth(panel.top + panel.height() * .68, Math.min(panel.bottom + 18, height * .50), y + 2));
                    double column = Math.exp(-Math.pow((x + 2 - cx) / columnWidth, 4)) * vertical * clear;
                    double glow = !reduced && tier >= 3 ? Math.exp(-Math.pow((Math.abs(x + 2 - cx) - panel.width() * .50) / 15, 2)) * vertical * .035 : 0;
                    double dark = Math.min(.32, edges + .14 * column), tint = .025 * edges / .3 + .012 * column + glow;
                    double opacity = tintOnly ? column * .25 : Math.min(.35, dark + tint);
                    int a = (int)Math.round(opacity * 255);
                    if (a > 0) {
                        double ratio = tintOnly ? 1 : tint / opacity;
                        int rgb = (int)Math.round((theme >> 16 & 255) * ratio) << 16
                            | (int)Math.round((theme >> 8 & 255) * ratio) << 8 | (int)Math.round((theme & 255) * ratio);
                        color = a << 24 | rgb;
                    }
                }
                if (color != previous || x >= width) {
                    if (previous != 0) sink.rectangle(run, y, Math.min(x, width), Math.min(y + cell, height), previous);
                    run = x; previous = color;
                }
            }
        }
    }

    static Statistics generate(int width, int height, Bounds bounds, Bounds self, Settings s, double elapsed, Sink sink) {
        boolean selfDestruct = s.power == 1 && s.mode == 3;
        if (width <= 0 || height <= 0 || s.power < 1 || s.power > 3 || s.tier < (selfDestruct ? 0 : 1) || s.reduced
            || !Double.isFinite(elapsed) || s.opacity <= 0) return new Statistics(0, 0, 0);
        double factor = width / (double)W, h = height / factor;
        Bounds panel = bounds.scaled(factor);
        Raster raster = new Raster(width, height, h, panel, s);
        double t = Math.max(0, elapsed) % 24, scale = Math.min(1.5, 1 + Math.max(0, Math.min(s.strength, 2)) * .25);
        int particles = s.tier == 0 ? 12 : 24;
        for (int i = 0; i < particles; i++) {
            int side = i % 2 == 1 ? 1 : -1;
            double rand = noise(i + 1), seed = noise(i + 31), size = (2 + i % 3) * scale;
            if (s.power == 1) {
                double p = frac(t / (i % 3 == 0 ? 24 : 12) + rand), life = smooth(.02, .15, p) * (1 - smooth(.76, .99, p));
                double x = side < 0 ? 16 + seed * 100 : 624 - seed * 100, y = h * (.46 - p * .43);
                raster.block(x + Math.sin(p * Math.PI * 2 + seed * 4) * 6, y, size, size,
                    life * (.15 + seed * .13), i % 5 == 0 ? 1 : 0, s.terrain);
            } else if (s.power == 2) {
                double p = frac(t / 6 + rand), life = smooth(.015, .15, p) * (1 - smooth(.80, .98, p));
                raster.block(side < 0 ? -22 + p * 142 : 508 + p * 142, 14 + seed * (h * .41 - 14),
                    (7 + i % 3 * 3) * scale, 2, life * (.12 + seed * .10), i % 4 == 0 ? 2 : 0, false);
            } else {
                double p = frac(t / 12 + rand), u = 1 - Math.pow(1 - p, 1.35);
                double start = side < 0 ? 12 : 628, target = (panel.left + panel.right) / 2;
                double y = 14 + seed * (h * .41 - 14), life = smooth(.02, .14, p) * (1 - smooth(.72, .96, p));
                raster.block(start + (target - start) * u, y + (panel.top + panel.height() * .4 - y) * u,
                    size, size, life * (.14 + seed * .13), i % 6 == 0 ? 2 : 0, false);
            }
        }
        if (s.tier >= 2) {
            if (s.power == 1) {
                double p = frac(t / 8 + .23), grow = smooth(.02, .54, p);
                double life = smooth(.02, .14, p) * (1 - smooth(.40, .65, p)), radius = (24 + grow * 160) * scale;
                for (int i = 0; i < 160; i++) {
                    double a = i / 160.0 * Math.PI * 2;
                    raster.block((panel.left + panel.right) / 2 + Math.cos(a) * radius,
                        panel.top + panel.height() * .43 + Math.sin(a) * radius * .46, 2, 2, life * .058, 0, false);
                }
            } else for (int i = 0; i < 8; i++) {
                particles++;
                double rand = noise(i + 101);
                if (s.power == 2) {
                    double p = frac(t / 3 + rand), life = smooth(.03, .16, p) * (1 - smooth(.78, .98, p));
                    raster.block(i % 2 == 1 ? -38 + p * 168 : 490 + p * 168, 14 + noise(i + 90) * (h * .41 - 14),
                        (16 + rand * 10) * scale, 2, life * .15, 2, false);
                } else {
                    double p = frac(t / 12 + noise(i + 1)), u = 1 - Math.pow(1 - Math.max(0, p - .035), 1.35);
                    double start = i % 2 == 1 ? 628 : 12, y = 14 + noise(i + 31) * (h * .41 - 14);
                    double life = smooth(.08, .19, p) * (1 - smooth(.65, .90, p));
                    raster.block(start + ((panel.left + panel.right) / 2 - start) * u,
                        y + (panel.top + panel.height() * .4 - y) * u, 4 * scale, 4 * scale, life * .09, 1, false);
                }
            }
        }
        if (s.tier >= 4) {
            double p = frac(t / 24), a = smooth(.20, .24, p) * (1 - smooth(.31, .36, p));
            if (a > 0) { particles++; raster.block(42 + Math.sin(p * 8) * 3, h * .24 - p * 18, 3, 3, a * .28, 3, false); }
        }
        Statistics frame = raster.flush(particles, sink);
        if (!selfDestruct || self == null) return frame;
        int markerAlpha = (int)Math.round(.075 * 255 * clamp(s.opacity));
        if (markerAlpha == 0) return frame;
        sink.rectangle(Math.max(0, (int)self.left - 4), Math.max(0, (int)self.top - 4),
            Math.min(width, (int)self.right + 4), Math.min(height, (int)self.bottom + 4), markerAlpha << 24 | THEMES[1]);
        return new Statistics(frame.particles(), frame.rectangles() + 1, Math.max(frame.maximumAlpha(), markerAlpha));
    }

    private static final class Raster {
        private final int width, height, rows;
        private final double h, factor;
        private final Bounds panel;
        private final Settings style;
        private final byte[] opacity, ink;
        Raster(int width, int height, double h, Bounds panel, Settings style) {
            this.width = width; this.height = height; this.h = h; this.panel = panel; this.style = style;
            factor = width / (double)W; rows = (int)Math.ceil(h / CELL);
            opacity = new byte[COLS * rows]; ink = new byte[opacity.length];
        }
        double mask(double x, double y) {
            if (y + 1 >= h * .49 || x + 1 > panel.left && x - 1 < panel.right && y + 1 > panel.top && y - 1 < panel.bottom) return 0;
            double low = 1 - smooth(h * .43, h * .49, y);
            double edge = Math.max(1 - smooth(70, 165, Math.min(x, W - x)), 1 - smooth(12, 48, y));
            double dx = Math.max(Math.max(panel.left - x, x - panel.right), 0), dy = Math.max(Math.max(panel.top - y, y - panel.bottom), 0);
            return low * edge * smooth(0, 12, Math.hypot(dx, dy));
        }
        void block(double x, double y, double w, double height, double a, int color, boolean fragment) {
            if (a < .002) return;
            int x0 = Math.max(0, (int)Math.round(x / CELL)), x1 = Math.min(COLS, (int)Math.round((x + w) / CELL));
            int y0 = Math.max(0, (int)Math.round(y / CELL)), y1 = Math.min(rows, (int)Math.round((y + height) / CELL));
            for (int yy = y0; yy < y1; yy++) for (int xx = x0; xx < x1; xx++) {
                if (fragment && xx == x1 - 1 && yy == y0) continue;
                int n = yy * COLS + xx, v = (int)Math.floor(Math.min(.30, a) * mask(xx * CELL + 1, yy * CELL + 1) * 255);
                if (v > (opacity[n] & 255)) { opacity[n] = (byte)v; ink[n] = (byte)color; }
            }
        }
        Statistics flush(int particles, Sink sink) {
            int rectangles = 0, maximum = 0;
            for (int yy = 0; yy < rows; yy++) for (int xx = 0; xx < COLS;) {
                int at = yy * COLS + xx, a = opacity[at] & 255, color = ink[at];
                if (a == 0) { xx++; continue; }
                int end = xx + 1;
                while (end < COLS && opacity[yy * COLS + end] == opacity[at] && ink[yy * COLS + end] == color) end++;
                int left = (int)Math.floor(xx * CELL * factor), right = Math.min(width, (int)Math.floor(end * CELL * factor));
                int top = (int)Math.floor(yy * CELL * factor), bottom = Math.min(height, (int)Math.floor((yy + 1) * CELL * factor));
                int actualAlpha = (int)Math.round(a * clamp(style.opacity));
                if (actualAlpha > 0 && right > left && bottom > top && bottom <= height * .5) {
                    sink.rectangle(left, top, right, bottom, actualAlpha << 24 | PALETTES[style.power][color]);
                    rectangles++; maximum = Math.max(maximum, actualAlpha);
                }
                xx = end;
            }
            return new Statistics(particles, rectangles, maximum);
        }
    }
}
