package dev.conceptpowers;

/** Readable overlay spacing, complete detail rows and matching scaled hit targets. */
public final class PowerMenuLayoutChecks {
    private static final int FONT_HEIGHT = 9, TEXT_ROW = 12, FOOTER_HEIGHT = 22;
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        int[][] viewports = {{320,180}, {320,240}, {400,225}, {426,240}, {480,270},
            {640,360}, {960,540}, {1280,720}, {3440,1440}, {320,480}, {256,512},
            {240,320}, {512,256}, {640,186}, {359,201}};
        for (int[] viewport : viewports) {
            int width = viewport[0], height = viewport[1];
            var box = PowerMenuLayout.fit(width, height);
            String size = " at " + width + "x" + height;
            require(Double.isFinite(box.scale()) && box.scale() > 0 && box.scale() <= 1,
                "invalid GUI/input scale" + size);
            require(box.left() >= 0 && box.right() * box.scale() <= width + 1e-8
                    && box.bottom() * box.scale() <= height + 1e-8,
                "overlay outside the visible GUI" + size);
            require(box.top() > 4 && box.titleY() >= box.top() && box.titleY() >= 20
                    && box.xpLabelY() >= 40 && box.buttonTop() >= 90,
                "controls or progress bar did not move down from the crowded top edge" + size);
            require(box.titleY() + FONT_HEIGHT + 8 <= box.xpLabelY()
                    && box.xpLabelY() + FONT_HEIGHT + 4 <= box.xpBarY(),
                "title/progress labels lack separation" + size);
            require(box.xpBarHeight() >= 8 && box.xpBarY() + box.xpBarHeight() + 8 <= box.hintY()
                    && box.hintY() + FONT_HEIGHT + 10 <= box.buttonTop(),
                "progress or control hint is crowded" + size);
            require(box.buttonHeight() >= 24 && box.columnGap() >= 8,
                "enlarged button targets or horizontal spacing were lost" + size);
            for (int row = 0; row < 3; row++)
                require(box.buttonTop() + row * box.rowGap() + box.buttonHeight() + 8
                        <= box.buttonTop() + (row + 1) * box.rowGap(),
                    "control rows have less than eight pixels of separation" + size);
            require(box.buttonTop() + box.rowGap() * 3 + box.buttonHeight() + 12 <= box.detailsTop(),
                "details are too close to the secondary button" + size);

            // Reserve six complete normal-font rows. The renderer must only select whole rows,
            // rather than drawing a seventh line into the remaining clip pixels.
            int visibleRows = (box.detailsBottom() - box.detailsTop()) / TEXT_ROW;
            require(visibleRows >= 6 && box.detailsTop() + (visibleRows - 1) * TEXT_ROW + FONT_HEIGHT
                    <= box.detailsBottom(), "six complete detail lines unavailable" + size);
            require(box.detailsBottom() + 4 <= box.detailsHintY()
                    && box.detailsHintY() + FONT_HEIGHT <= box.footerButtonY(),
                "detail text, scroll hint or footer overlap" + size);
            require(box.footerButtonY() + FOOTER_HEIGHT <= box.viewportHeight() - 8
                    && (box.footerButtonY() + FOOTER_HEIGHT) * box.scale() <= height + 1e-8,
                "footer control is clipped" + size);

            require(box.secondaryWidth() >= 200 && box.secondaryWidth() <= box.contentRight() - box.contentLeft(),
                "secondary/confirmation button is too narrow or escapes content" + size);
            require(box.confirmTop() >= box.buttonTop() + 4 * TEXT_ROW
                    && box.confirmTop() + box.buttonHeight() + 8 <= box.confirmTop() + box.rowGap()
                    && box.confirmTop() + box.rowGap() + box.buttonHeight() <= box.detailsTop(),
                "record-switch warning or confirmation controls overlap" + size);
            for (int count = 1; count <= 5; count++) {
                int buttonWidth = box.buttonWidth(count);
                require(buttonWidth >= 64 && box.buttonX(count, 0) >= box.contentLeft()
                        && box.buttonX(count, count - 1) + buttonWidth <= box.contentRight(),
                    "a one-to-five-button row is truncated" + size);
                int leftMargin = box.buttonX(count, 0);
                int rightMargin = box.viewportWidth() - box.buttonX(count, count - 1) - buttonWidth;
                require(Math.abs(leftMargin - rightMargin) <= 1, "button row is not centered" + size);
                for (int index = 0; index < count; index++) {
                    int left = box.buttonX(count, index);
                    if (index > 0) require(left - box.buttonX(count, index - 1) - buttonWidth >= 8,
                        "neighboring buttons are crowded" + size);
                    // Same inverse transform is used by click, drag, release, scroll and hover.
                    for (int row = 0; row < 4; row++) {
                        int top = box.buttonTop() + row * box.rowGap();
                        double targetX = (left + buttonWidth / 2.0) * box.scale();
                        double targetY = (top + box.buttonHeight() / 2.0) * box.scale();
                        require(targetX >= 0 && targetX < width && targetY >= 0 && targetY < height
                                && targetX / box.scale() > left && targetX / box.scale() < left + buttonWidth
                                && targetY / box.scale() > top && targetY / box.scale() < top + box.buttonHeight(),
                            "scaled hit target is outside its visible button" + size);
                    }
                }
            }
        }
        require(PowerMenuLayout.fit(640, 720).titleY() == PowerMenuLayout.fit(640, 360).titleY(),
            "the full-screen overlay became a vertically centered window");
        System.out.println("PASS: fifteen landscape/portrait/narrow GUI sizes, larger separated controls, complete detail rows, confirmation/footer clearance and input scaling");
    }
}
