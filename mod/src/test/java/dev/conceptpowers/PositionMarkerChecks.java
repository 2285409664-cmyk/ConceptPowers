package dev.conceptpowers;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Headless checks for sampling a potentially unlimited LIFO record history. */
public final class PositionMarkerChecks {
    private static final String OVERWORLD = "minecraft:overworld";

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static PositionMarkerSelection.Point point(double x) {
        return new PositionMarkerSelection.Point(x, 80, 0, OVERWORLD, 100, true, true);
    }

    public static void main(String[] args) {
        AtomicInteger reads = new AtomicInteger();
        var huge = PositionMarkerSelection.select(1_000_000, 0, OVERWORLD, i -> {
            reads.incrementAndGet();
            return point(i * 3.0);
        });
        require(reads.get() == 64 && huge.inspected() == 64, "large history exceeded read budget");
        require(huge.markers().size() == 3 && huge.truncated(), "large history exceeded display budget");
        require(huge.markers().getFirst().order() == 1
            && huge.markers().getFirst().point().x() == 999_999 * 3.0, "newest point was not primary");

        var dense = PositionMarkerSelection.select(1000, 0, OVERWORLD, i -> point(0));
        require(dense.markers().size() == 1 && dense.markers().getFirst().count() == 64
            && dense.truncated(), "dense history was not visually grouped with a bounded count");

        List<PositionMarkerSelection.Point> trail = List.of(point(12), point(6), point(.8), point(.4), point(0));
        var grouped = PositionMarkerSelection.select(trail.size(), 0, OVERWORLD, trail::get);
        require(grouped.markers().size() == 3 && grouped.markers().getFirst().count() == 3,
            "nearby history did not merge");
        require(grouped.markers().getFirst().point().x() == 0 && grouped.markers().get(1).order() == 4,
            "grouping moved the primary point or changed true LIFO order");
        var popped = PositionMarkerSelection.select(trail.size() - 1, 0, OVERWORLD, trail::get);
        require(popped.markers().getFirst().order() == 1 && popped.markers().getFirst().point().x() == .4,
            "consuming a record did not expose the next real destination");

        for (var blocked : List.of(
            new PositionMarkerSelection.Point(0, 80, 0, "minecraft:the_nether", 100, true, true),
            new PositionMarkerSelection.Point(Double.NaN, 80, 0, OVERWORLD, 100, true, true),
            new PositionMarkerSelection.Point(0, 80, 0, OVERWORLD, 0, true, true),
            new PositionMarkerSelection.Point(0, 80, 0, OVERWORLD, 100, true, false))) {
            var hidden = PositionMarkerSelection.select(2, 0, OVERWORLD, i -> i == 1 ? blocked : point(1));
            require(hidden.markers().isEmpty() && hidden.inspected() == 1,
                "unusable top record was replaced by an older false destination");
        }

        var expiredPrefix = PositionMarkerSelection.select(1000, 998, OVERWORLD, i -> point(i * 3.0));
        require(expiredPrefix.inspected() == 2 && !expiredPrefix.truncated(), "expired records entered sampling");
        var outOfRange = PositionMarkerSelection.select(1, 0, OVERWORLD,
            i -> new PositionMarkerSelection.Point(500, 80, 0, OVERWORLD, 100, false, true));
        require(outOfRange.markers().size() == 1 && !outOfRange.markers().getFirst().point().inRange(),
            "range warning destination disappeared");
        require(PositionMarkerSelection.select(0, 0, OVERWORLD, i -> {
            throw new AssertionError("empty stack accessed");
        }).markers().isEmpty(), "empty stack returned a destination");
        System.out.println("PASS: bounded million-record sampling, three-marker limit, spatial grouping, LIFO identity, invalid-top suppression, expiry and range warnings");
    }
}
