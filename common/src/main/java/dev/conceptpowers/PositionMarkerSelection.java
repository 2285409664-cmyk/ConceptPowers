package dev.conceptpowers;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/** Bounded visual sampling only: never removes or rearranges restoration records. */
final class PositionMarkerSelection {
    static final int MAX_INSPECTED = 64;
    static final int MAX_MARKERS = 3;
    private static final double MERGE_DISTANCE_SQUARED = 1.25 * 1.25;

    record Point(double x, double y, double z, String dimension, long remaining,
                 boolean inRange, boolean valid) {
        boolean visibleIn(String currentDimension) {
            return valid && remaining > 0 && currentDimension.equals(dimension)
                && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
        }

        double distanceSquared(Point other) {
            double dx = x - other.x, dy = y - other.y, dz = z - other.z;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    record Marker(Point point, int order, int count) {}
    record Selection(List<Marker> markers, int inspected, boolean truncated) {}

    private PositionMarkerSelection() {}

    static Selection select(int size, int firstUnexpired, String dimension, IntFunction<Point> pointAt) {
        if (size <= 0 || firstUnexpired >= size) return new Selection(List.of(), 0, false);
        int first = Math.max(0, firstUnexpired);
        int lower = Math.max(first, size - MAX_INSPECTED);
        boolean truncated = lower > first;
        ArrayList<Marker> markers = new ArrayList<>(MAX_MARKERS);
        int inspected = 0;
        for (int i = size - 1; i >= lower; i--) {
            Point point = pointAt.apply(i);
            inspected++;
            // R cannot skip a cross-dimensional or malformed top record to use an older point.
            // Showing a historical point as primary would promise the wrong destination.
            if (i == size - 1 && !point.visibleIn(dimension))
                return new Selection(List.of(), inspected, truncated);
            if (!point.visibleIn(dimension)) continue;
            int nearby = -1;
            for (int j = 0; j < markers.size(); j++) {
                if (markers.get(j).point.distanceSquared(point) <= MERGE_DISTANCE_SQUARED) {
                    nearby = j;
                    break;
                }
            }
            if (nearby >= 0) {
                Marker previous = markers.get(nearby);
                markers.set(nearby, new Marker(previous.point, previous.order, previous.count + 1));
            } else if (markers.size() < MAX_MARKERS) {
                markers.add(new Marker(point, size - i, 1));
            } else {
                truncated = true;
            }
        }
        return new Selection(List.copyOf(markers), inspected, truncated);
    }
}
