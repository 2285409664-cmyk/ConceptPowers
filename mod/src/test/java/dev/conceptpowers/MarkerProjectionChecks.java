package dev.conceptpowers;

public final class MarkerProjectionChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        var center = MarkerProjection.place(0, 0, 1, 640, 360, 80);
        require(center != null && !center.edge() && center.x() == 320 && center.y() == 180,
            "an on-screen destination moved away from its world projection");
        for (int width : new int[]{320, 640, 1280}) {
            int height = width * 9 / 16;
            for (double x : new double[]{-10, -1, 0, 1, 10})
                for (double y : new double[]{-10, -1, 0, 1, 10})
                    for (double w : new double[]{-1, 0, .001, 1}) {
                        var p = MarkerProjection.place(x, y, w, width, height, 80);
                        require(p != null && Double.isFinite(p.x()) && Double.isFinite(p.y()), "invalid projected coordinate");
                        require(p.x() >= 13.99 && p.x() <= width - 13.99 && p.y() >= 13.99 && p.y() <= height - 13.99,
                            "pointer left screen bounds");
                        if (w <= 0) require(p.edge(), "a point behind the camera appeared in front");
                    }
        }
        var right = MarkerProjection.place(5, 0, 1, 640, 360, 80);
        require(right.edge() && right.x() == 626 && right.directionX() > 0, "right edge points the wrong way");
        var back = MarkerProjection.place(0, 0, -1, 640, 360, 80);
        require(back.edge() && back.y() == 280, "directly behind needs a stable back indicator");
        require(MarkerProjection.place(Double.NaN, 0, 1, 640, 360, 80) == null, "non-finite point was accepted");
        System.out.println("PASS: marker projection, three GUI sizes, edge clamping, rear destinations and invalid input");
    }
}
