package qupath.ext.advtma;

import qupath.lib.images.ImageData;
import qupath.lib.objects.PathObjectTools;
import qupath.lib.objects.TMACoreObject;
import qupath.lib.objects.hierarchy.PathObjectHierarchy;
import qupath.lib.objects.hierarchy.TMAGrid;
import qupath.lib.roi.interfaces.ROI;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** One grid snapshot. Only apply writes to QuPath. All coordinates in this model are zero-based. */
final class Review {
    enum Filter { All, Present, Missing, Changed }

    record Counts(int total, int missing, int toMissing, int toPresent) {
        int present() { return total - missing; }
        int pending() { return toMissing + toPresent; }
        String percent() {
            return total == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * missing / total);
        }
    }

    static final class Row {
        final int row, column;
        final TMACoreObject core;
        private final UUID id;
        private final ROI roi;
        private boolean original, proposed;

        private Row(int row, int column, TMACoreObject core) {
            this.row = row;
            this.column = column;
            this.core = core;
            id = core.getID();
            roi = core.getROI();
            original = proposed = core.isMissing();
        }

        boolean changed() { return proposed != original; }
        boolean missing() { return proposed; }
        String current() { return original ? "Missing" : "Present"; }
        String proposal() { return !changed() ? "—" : proposed ? "Missing" : "Present"; }
        double x() { return roi == null ? Double.NaN : roi.getCentroidX(); }
        double y() { return roi == null ? Double.NaN : roi.getCentroidY(); }

        boolean matches(String query, Filter filter) {
            var name = core.getName();
            return (query.isBlank() || name != null &&
                    name.toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT)))
                    && switch (filter) {
                        case All -> true;
                        case Present -> !missing();
                        case Missing -> missing();
                        case Changed -> changed();
                    };
        }
    }

    private final ImageData<?> image;
    private final PathObjectHierarchy hierarchy;
    private final TMAGrid grid;
    final int height, width;
    final List<Row> rows;

    Review(ImageData<?> image) {
        this.image = image;
        hierarchy = image.getHierarchy();
        grid = hierarchy.getTMAGrid();
        height = grid.getGridHeight();
        width = grid.getGridWidth();
        if ((long) height * width != grid.nCores() || width < 0 || height < 0)
            throw new IllegalArgumentException("Incomplete grid");
        var snapshot = new ArrayList<Row>();
        Set<TMACoreObject> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int r = 0; r < height; r++) {
            for (int c = 0; c < width; c++) {
                var core = grid.getTMACore(r, c);
                if (!seen.add(core) || !PathObjectTools.hierarchyContainsObject(hierarchy, core))
                    throw new IllegalArgumentException("Invalid grid membership");
                snapshot.add(new Row(r, c, core));
            }
        }
        rows = List.copyOf(snapshot);
    }

    Counts counts() {
        int missing = 0, toMissing = 0, toPresent = 0;
        for (var row : rows) {
            if (row.missing()) missing++;
            if (row.changed()) {
                if (row.missing()) toMissing++;
                else toPresent++;
            }
        }
        return new Counts(rows.size(), missing, toMissing, toPresent);
    }

    void mark(Collection<Row> selected, boolean missing) {
        for (var row : selected)
            row.proposed = missing;
    }

    void discard() {
        for (var row : rows)
            row.proposed = row.original;
    }

    // Only the visibility set comes from the table. Sorting never affects traversal.
    Row adjacentMissing(Row from, Collection<Row> visible, int direction) {
        return adjacent(from, visible, direction, Row::missing);
    }

    Row adjacent(Row from, Collection<Row> visible, int direction, java.util.function.Predicate<Row> eligible) {
        var candidates = Set.copyOf(visible);
        int start = from == null ? (direction > 0 ? -1 : 0) : from.row * width + from.column;
        for (int step = 1; step <= rows.size(); step++) {
            var row = rows.get(Math.floorMod(start + direction * step, rows.size()));
            if (candidates.contains(row) && eligible.test(row)) return row;
        }
        return null;
    }

    boolean valid(ImageData<?> active) {
        if (image != active || image.getHierarchy() != hierarchy || hierarchy.getTMAGrid() != grid
                || grid.getGridHeight() != height || grid.getGridWidth() != width || grid.nCores() != rows.size())
            return false;
        for (var row : rows) {
            var core = grid.getTMACore(row.row, row.column);
            if (core != row.core || !row.id.equals(core.getID()) || core.getROI() != row.roi
                    || !PathObjectTools.hierarchyContainsObject(hierarchy, core)
                    || row.changed() && core.isMissing() != row.original)
                return false;
        }
        return true;
    }

    /** Refresh unstaged flags without re-basing edits over external changes. */
    boolean refresh(ImageData<?> active) {
        if (!valid(active)) return false;
        for (var row : rows)
            if (!row.changed()) row.original = row.proposed = row.core.isMissing();
        return true;
    }

    boolean apply(ImageData<?> active) {
        var changed = new ArrayList<TMACoreObject>();
        synchronized (hierarchy) {
            // Validate the entire batch before touching even the first flag.
            if (!valid(active)) return false;
            for (var row : rows) {
                if (row.changed()) {
                    row.core.setMissing(row.proposed);
                    row.original = row.proposed;
                    changed.add(row.core);
                }
            }
        }
        if (!changed.isEmpty()) hierarchy.fireObjectsChangedEvent(this, changed);
        return true;
    }
}
