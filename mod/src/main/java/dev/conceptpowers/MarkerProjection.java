package dev.conceptpowers;

/** Screen placement without Minecraft dependencies, shared with regression checks. */
final class MarkerProjection {
    record Point(double x, double y, boolean edge, double directionX, double directionY) {}

    static Point place(double clipX, double clipY, double clipW, int width, int height, int bottomInset) {
        if (!Double.isFinite(clipX) || !Double.isFinite(clipY) || !Double.isFinite(clipW)
                || width < 40 || height < 40) return null;
        double cx = width / 2.0, cy = height / 2.0;
        double divisor = Math.max(1.0e-6, Math.abs(clipW));
        double dx = clipX / divisor * cx, dy = -clipY / divisor * cy;
        double minX = 14, maxX = width - 14;
        double minY = 14, maxY = Math.max(cy + 12, height - Math.max(22, bottomInset));
        boolean edge = clipW <= 0 || cx + dx < minX || cx + dx > maxX || cy + dy < minY || cy + dy > maxY;
        if (!edge) return new Point(cx + dx, cy + dy, false, 0, 0);
        // A point directly behind the camera still has an unambiguous back indicator.
        if (Math.abs(dx) + Math.abs(dy) < 1.0e-6) dy = 1;
        double scaleX = Math.abs(dx) < 1.0e-6 ? Double.POSITIVE_INFINITY
            : (dx > 0 ? maxX - cx : cx - minX) / Math.abs(dx);
        double scaleY = Math.abs(dy) < 1.0e-6 ? Double.POSITIVE_INFINITY
            : (dy > 0 ? maxY - cy : cy - minY) / Math.abs(dy);
        double scale = Math.min(scaleX, scaleY);
        double length = Math.hypot(dx, dy);
        return new Point(cx + dx * scale, cy + dy * scale, true, dx / length, dy / length);
    }
}
