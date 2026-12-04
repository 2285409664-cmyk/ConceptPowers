package dev.conceptpowers;

/** Full-screen overlay controls in logical GUI coordinates; drawing and input share one scale. */
public record PowerMenuLayout(int left, int top, int right, int bottom, double scale,
                              int viewportWidth, int viewportHeight) {
    public static PowerMenuLayout fit(int width, int height) {
        double scale = Math.min(1, Math.min(Math.max(1, height) / 360.0, Math.max(1, width) / 512.0));
        int virtualWidth = Math.max(512, (int)Math.floor(Math.max(1, width) / scale + 1e-9));
        int virtualHeight = Math.max(360, (int)Math.floor(Math.max(1, height) / scale + 1e-9));
        int contentWidth = Math.min(480, Math.max(0, virtualWidth - 32));
        int left = (virtualWidth - contentWidth) / 2;
        return new PowerMenuLayout(left, 20, left + contentWidth, 316, scale, virtualWidth, virtualHeight);
    }
    public int contentLeft() { return left + 12; }
    public int contentRight() { return right - 12; }
    public int titleY() { return 24; }
    public int xpLabelY() { return 44; }
    public int xpBarY() { return 58; }
    public int xpBarHeight() { return 8; }
    public int hintY() { return 76; }
    public int buttonTop() { return 98; }
    public int buttonHeight() { return 26; }
    public int columnGap() { return 10; }
    public int rowGap() { return 34; }
    public int buttonWidth(int count) { return Math.min(140, (contentRight() - contentLeft() - (count - 1) * columnGap()) / count); }
    public int buttonX(int count, int index) {
        int width = buttonWidth(count), total = count * width + (count - 1) * columnGap();
        return (viewportWidth - total) / 2 + index * (width + columnGap());
    }
    public int secondaryWidth() { return Math.min(240, contentRight() - contentLeft()); }
    public int confirmTop() { return buttonTop() + rowGap() * 2; }
    public int detailsTop() { return 244; }
    public int detailsBottom() { return bottom; }
    public int detailsHintY() { return detailsBottom() + 5; }
    public int footerButtonY() { return viewportHeight - 30; }
}
