package dev.conceptpowers;

import java.util.ArrayList;
import java.util.List;

/** Visibility limits and selected-preview phases are gameplay invariants, not screenshot snapshots. */
public final class PowerMenuEffectsChecks {
    private record Rect(int left, int top, int right, int bottom, int color) {}
    private record Sample(List<Rect> rectangles, PowerMenuEffects.Statistics statistics) {}
    private static Sample sample(int width, int height, PowerMenuEffects.Bounds bounds, int power, int tier,
                                 int mode, double time, boolean reduced, double opacity) {
        var button = new PowerMenuEffects.Bounds(bounds.left() + 25, 77, bounds.left() + 137, 97);
        return sample(width, height, bounds, power, tier, mode, time, reduced, opacity, button);
    }
    private static Sample sample(int width, int height, PowerMenuEffects.Bounds bounds, int power, int tier,
                                 int mode, double time, boolean reduced, double opacity, PowerMenuEffects.Bounds button) {
        List<Rect> rectangles = new ArrayList<>();
        var statistics = PowerMenuEffects.generate(width, height, bounds, button,
            new PowerMenuEffects.Settings(power,tier,mode,2,true,reduced,opacity),time,
            (x1,y1,x2,y2,argb) -> rectangles.add(new Rect(x1,y1,x2,y2,argb)));
        return new Sample(rectangles, statistics);
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void checkSelfDestruct(PowerMenuEffects.Bounds panel) {
        var button = new PowerMenuEffects.Bounds(145, 77, 257, 97);
        for (int tier = 0; tier < 5; tier++) {
            var selected = sample(640,360,panel,1,tier,3,5.8,false,1,button);
            var particles = sample(640,360,panel,1,tier,3,5.8,false,1,null);
            require(!particles.rectangles.isEmpty() && particles.statistics.particles() > 0,
                "self-destruct needs visible particles even without the self-target button, tier " + (tier + 1));
            require(!particles.rectangles.equals(sample(640,360,panel,1,tier,3,7.1,false,1,null).rectangles),
                "self-destruct particles must move, tier " + (tier + 1));
            require(particles.statistics.particles() <= PowerMenuEffects.MAX_PARTICLES, "self-destruct particle budget");
            if (tier > 0) {
                require(particles.rectangles.equals(sample(640,360,panel,1,tier,0,5.8,false,1,null).rectangles),
                    "self-destruct should retain this tier's Explosion animation");
            }
            var withoutMarker = new ArrayList<>(selected.rectangles);
            boolean markerFound = withoutMarker.removeIf(r -> r.left <= button.left() && r.top <= button.top()
                && r.right >= button.right() && r.bottom >= button.bottom() && (r.color >>> 24) > 0);
            require(markerFound && selected.rectangles.size() == particles.rectangles.size() + 1
                    && withoutMarker.equals(particles.rectangles),
                "self-destruct must add one local button marker without covering up its particles");
        }
        require(sample(640,360,panel,1,4,3,5.8,true,1,button).rectangles.isEmpty(), "reduced self-destruct still animates");
        require(sample(640,360,panel,1,4,3,5.8,false,0,button).rectangles.isEmpty(), "fully faded self-destruct still paints");
    }
    public static void main(String[] args) {
        for (int[] viewport : new int[][]{{426,360},{640,360},{960,540},{1280,720}}) {
            int width = viewport[0], height = viewport[1], left = (width - Math.min(400,width - 16)) / 2;
            var bounds = new PowerMenuEffects.Bounds(left,4,width-left,174);
            for (int power = 1; power <= 3; power++) for (int tier = 0; tier < 5; tier++) {
                for (double time : new double[]{0,.1,.6,1.2,5.8,8,12,23.9,24,24.1,100_000}) {
                    var sample = sample(width,height,bounds,power,tier,0,time,false,1);
                    require(sample.statistics.particles() <= PowerMenuEffects.MAX_PARTICLES, "unbounded particle count");
                    int area = 0;
                    for (Rect rect : sample.rectangles) {
                        require(rect.left >= 0 && rect.top >= 0 && rect.right <= width && rect.bottom <= height * .5,
                            "particle escaped the clear upper half");
                        require(rect.right <= bounds.left() || rect.left >= bounds.right()
                            || rect.bottom <= bounds.top() || rect.top >= bounds.bottom(), "particle covers controls");
                        require((rect.color >>> 24) > 0 && (rect.color >>> 24) <= PowerMenuEffects.MAX_ALPHA, "particle opacity limit");
                        area += (rect.right - rect.left) * (rect.bottom - rect.top);
                    }
                    require(area < width * height / 50, "effects cover too much of the view");
                    if (tier == 0) require(sample.rectangles.isEmpty(), "tier one must be static");
                }
            }
            List<Rect> background = new ArrayList<>();
            PowerMenuEffects.background(width,height,bounds,1,4,false,false,
                (x1,y1,x2,y2,color) -> background.add(new Rect(x1,y1,x2,y2,color)));
            for (Rect rect : background) {
                require((rect.color >>> 24) <= 90, "base tint too opaque");
                require(rect.left >= 0 && rect.right <= width && rect.top >= 0 && rect.bottom <= height, "base outside viewport");
                require(rect.bottom <= height * .5 || rect.right <= width * .12 || rect.left >= width * .88,
                    "base shades central lower world");
            }
        }
        var bounds = new PowerMenuEffects.Bounds(120,4,520,174);
        for (int power = 1; power <= 3; power++) {
            var high = sample(640,360,bounds,power,4,0,5.8,false,1);
            require(!high.rectangles.isEmpty(), "ability has no visible effect");
            require(high.rectangles.equals(sample(640,360,bounds,power,4,0,29.8,false,1).rectangles), "24-second discontinuity");
            require(sample(640,360,bounds,power,4,0,5.8,true,1).rectangles.isEmpty(), "reduced motion still animates");
            require(sample(640,360,bounds,power,4,0,5.8,false,0).rectangles.isEmpty(), "fully faded menu still paints");
            require(sample(640,360,bounds,power,4,0,Double.NaN,false,1).rectangles.isEmpty(), "invalid time accepted");
            require(sample(640,360,bounds,power,4,0,5.8,false,.25).statistics.maximumAlpha() < high.statistics.maximumAlpha(),
                "fade opacity ignored");
        }
        require(sample(640,360,bounds,2,4,0,5.8,false,1).statistics.particles() == 33, "missing rare gold layer");
        checkSelfDestruct(bounds);
        require(PowerMenuEffects.pulsePeriod(1,0) == 0 && PowerMenuEffects.pulsePeriod(1,1) == 3
            && PowerMenuEffects.pulsePeriod(1,2) == 8 && PowerMenuEffects.pulsePeriod(2,1) == 0, "mode pulse mismatch");
        System.out.println("PASS: three abilities/five tiers, particle/alpha caps, protected controls, clean world, mode cues and periodic fade");
    }
}
