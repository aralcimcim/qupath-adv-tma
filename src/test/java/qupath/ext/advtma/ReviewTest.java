package qupath.ext.advtma;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import qupath.lib.images.ImageData;
import qupath.lib.images.servers.WrappedBufferedImageServer;
import qupath.lib.objects.PathObject;
import qupath.lib.objects.PathObjects;
import qupath.lib.objects.TMACoreObject;
import qupath.lib.objects.hierarchy.DefaultTMAGrid;
import qupath.lib.objects.hierarchy.TMAGrid;
import qupath.lib.regions.ImagePlane;
import qupath.lib.roi.ROIs;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReviewTest {
    private final ImageData<BufferedImage> image = blank();
    private final List<TMACoreObject> cores = new ArrayList<>();
    private Review review;
    private Review.Row a2, b3, c4;

    private static ImageData<BufferedImage> blank() {
        return new ImageData<>(new WrappedBufferedImageServer("Synthetic",
                new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB)));
    }

    @BeforeEach
    void setup() {
        for (int i = 0; i < 12; i++) {
            var core = PathObjects.createTMACoreObject(50 + i % 4 * 100, 50 + i / 4 * 100, 80, i == 1 || i == 11);
            core.setName("ABC".charAt(i / 4) + Integer.toString(i % 4 + 1));
            cores.add(core);
        }
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(cores, 4));
        review = new Review(image);
        a2 = review.rows.get(1);
        b3 = review.rows.get(6);
        c4 = review.rows.get(11);
        image.setChanged(false);
    }

    @Test void physicalOrderSurvivesSortAndFilter() {
        assertEquals(3, review.height);
        assertEquals(4, review.width);
        assertEquals(new Review.Counts(12, 2, 0, 0), review.counts());
        assertEquals(10, review.counts().present());
        assertEquals("16.7%", review.counts().percent());
        assertEquals("A2", a2.core.getName());
        assertEquals(150, a2.x());
        assertEquals(50, a2.y());
        var reversed = review.rows.reversed();
        assertSame(a2, review.adjacentMissing(null, reversed, 1));
        assertSame(c4, review.adjacentMissing(null, reversed, -1));
        assertSame(a2, review.adjacentMissing(c4, reversed, 1));
        assertSame(c4, review.adjacentMissing(a2, reversed, -1));
        assertSame(a2, review.adjacentMissing(b3, List.of(a2, b3), 1));
        assertNull(review.adjacentMissing(a2, List.of(), 1));
        assertTrue(review.rows.stream().noneMatch(r -> r.matches("xyz", Review.Filter.All)));
    }

    @Test void previewAndDiscardDoNotWrite() {
        review.mark(List.of(a2), false);
        review.mark(List.of(b3), true);
        assertTrue(review.refresh(image));
        assertEquals(new Review.Counts(12, 2, 1, 1), review.counts());
        assertTrue(a2.matches(" a2 ", Review.Filter.Present));
        assertTrue(b3.matches("", Review.Filter.Missing));
        assertTrue(b3.matches("", Review.Filter.Changed));
        assertFalse(a2.matches("", Review.Filter.Missing));
        assertEquals("Missing", a2.current());
        assertEquals("Present", a2.proposal());
        review.mark(List.of(a2), true);
        assertEquals(1, review.counts().pending());
        review.discard();
        assertEquals(0, review.counts().pending());
        assertTrue(a2.core.isMissing());
        assertFalse(b3.core.isMissing());
        assertFalse(image.isChanged());
    }

    @Test void applyNotifiesOnceAndPreservesPositionsMetadataAndDescendants() {
        var hierarchy = image.getHierarchy();
        var grid = hierarchy.getTMAGrid();
        a2.core.setName("Repeated");
        b3.core.setName("Repeated");
        b3.core.setCaseID("Synthetic");
        b3.core.getMeasurementList().put("Example", 42);
        var roi = b3.core.getROI();
        var id = b3.core.getID();
        var annotation = PathObjects.createAnnotationObject(ROIs.createRectangleROI(240, 140, 20, 20, ImagePlane.getDefaultPlane()));
        var detection = PathObjects.createDetectionObject(ROIs.createEllipseROI(245, 145, 5, 5, ImagePlane.getDefaultPlane()));
        annotation.addChildObject(detection);
        b3.core.addChildObject(annotation);
        var events = new ArrayList<List<PathObject>>();
        hierarchy.addListener(e -> events.add(e.getChangedObjects()));
        review.mark(List.of(a2), false);
        review.mark(List.of(b3), true);
        assertTrue(review.apply(image));
        assertTrue(image.isChanged());
        assertEquals(List.of(List.of(a2.core, b3.core)), events);
        assertSame(grid, hierarchy.getTMAGrid());
        for (int i = 0; i < cores.size(); i++) {
            assertSame(cores.get(i), grid.getTMACore(i / 4, i % 4));
            assertEquals(i == 6 || i == 11, cores.get(i).isMissing());
        }
        assertSame(roi, b3.core.getROI());
        assertEquals(id, b3.core.getID());
        assertEquals("Repeated", b3.core.getName());
        assertEquals("Synthetic", b3.core.getCaseID());
        assertEquals(42, b3.core.getMeasurementList().get("Example"));
        assertSame(annotation, detection.getParent());
        assertSame(b3.core, annotation.getParent());
        assertEquals(0, review.counts().pending());
    }

    @Test void conflictAtEndRejectsWholeBatch() {
        review.mark(List.of(a2, c4), false);
        c4.core.setMissing(false);
        assertFalse(review.refresh(image));
        assertFalse(review.apply(image));
        assertTrue(a2.core.isMissing());
        assertFalse(image.isChanged());
    }

    @Test void changedIdentityOrGeometryInvalidatesSnapshot() {
        review.mark(List.of(a2, c4), false);
        c4.core.refreshID();
        assertFalse(review.apply(image));
        var fresh = new Review(image);
        fresh.mark(fresh.rows, false);
        c4.core.setROI(a2.core.getROI());
        assertFalse(fresh.apply(image));
        assertTrue(a2.core.isMissing());
    }

    @Test void switchAndReplacementRejectEditsEvenIfSameCoresRemain() {
        review.mark(List.of(a2), false);
        var other = blank();
        assertFalse(review.apply(other));
        assertTrue(other.getHierarchy().isEmpty());
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(cores, 4));
        assertFalse(review.apply(image));
        assertTrue(a2.core.isMissing());
    }

    @Test void positionChangeInsideSameGridRejectsAll() {
        var mutable = new TMAGrid() {
            public int nCores() { return cores.size(); }
            public int getGridWidth() { return 4; }
            public int getGridHeight() { return 3; }
            public TMACoreObject getTMACore(int r, int c) { return cores.get(4 * r + c); }
            public TMACoreObject getTMACore(String name) { throw new UnsupportedOperationException(); }
            public List<TMACoreObject> getTMACoreList() { return List.copyOf(cores); }
        };
        image.getHierarchy().setTMAGrid(mutable);
        var fresh = new Review(image);
        fresh.mark(fresh.rows, false);
        Collections.swap(cores, 1, 11);
        assertFalse(fresh.apply(image));
        assertTrue(a2.core.isMissing());
    }

    @Test void missingValuesAndEmptyGeometry() {
        var empty = new TMACoreObject();
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(List.of(empty), 1));
        var row = new Review(image).rows.getFirst();
        assertNull(row.core.getCaseID());
        assertNull(row.core.getName());
        assertFalse(row.matches("a", Review.Filter.All));
        assertTrue(Double.isNaN(row.x()));
        assertTrue(Double.isNaN(row.y()));
        assertEquals("—", new Review.Counts(0, 0, 0, 0).percent());
    }

    @Test void bulkEditAndExternalUnstagedChange() {
        review.mark(List.of(a2, c4), false);
        assertEquals(0, review.counts().missing());
        assertNull(review.adjacentMissing(null, review.rows, 1));
        b3.core.setMissing(true);
        assertTrue(review.refresh(image));
        assertEquals(new Review.Counts(12, 1, 0, 2), review.counts());
        assertTrue(review.apply(image));
        assertTrue(b3.core.isMissing());
    }

    @Test void creationRequiresEmptyHierarchy() {
        assertFalse(QuPathActions.clean(null));
        assertFalse(QuPathActions.clean(image));
        var clean = blank();
        assertTrue(QuPathActions.clean(clean));
        clean.getHierarchy().addObject(PathObjects.createAnnotationObject(a2.core.getROI()));
        assertFalse(QuPathActions.clean(clean));
    }
}
