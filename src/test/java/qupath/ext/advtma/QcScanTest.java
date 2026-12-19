package qupath.ext.advtma;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import qupath.lib.images.ImageData;
import qupath.lib.images.servers.WrappedBufferedImageServer;
import qupath.lib.objects.PathObjects;
import qupath.lib.objects.TMACoreObject;
import qupath.lib.objects.hierarchy.DefaultTMAGrid;
import qupath.lib.regions.ImagePlane;
import qupath.lib.regions.RegionRequest;
import qupath.lib.roi.ROIs;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class QcScanTest {
    private static class Instrumented extends WrappedBufferedImageServer {
        final List<RegionRequest> requests = new ArrayList<>();
        int fail = -1;

        Instrumented() {
            super("instrumented", new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
        }

        @Override public int getWidth() { return 100_000; }
        @Override public int getHeight() { return 80_000; }
        @Override public int nZSlices() { return 3; }
        @Override public int nTimepoints() { return 5; }

        @Override public BufferedImage readRegion(RegionRequest r) throws IOException {
            requests.add(r);
            if (requests.size() == fail) throw new IOException("synthetic read failure");
            assertTrue(r.getDownsample() >= 1);
            int w = (int)Math.ceil(r.getWidth() / r.getDownsample());
            int h = (int)(r.getHeight() / r.getDownsample());
            assertTrue(w <= 252 && h <= 252);
            var pixels = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            var g = pixels.createGraphics();
            g.setColor(new Color(0x651e72));
            g.fillRect(0, 0, w, h);
            g.dispose();
            return pixels;
        }
    }

    private final Instrumented server = new Instrumented();
    private final ImageData<BufferedImage> image = new ImageData<>(server, ImageData.ImageType.BRIGHTFIELD_H_E);
    private final List<TMACoreObject> cores = new ArrayList<>();
    private Review review;
    private QcScan scan;

    @BeforeEach void setup() {
        for (int i = 0; i < 6; i++) {
            var o = PathObjects.createTMACoreObject(7000 + i * 12000, 30000, i == 0 ? 80 : 4100,
                    i % 2 == 0, ImagePlane.getPlane(2, 4));
            o.setName("duplicate");
            o.setCaseID("test");
            o.getMeasurementList().put("test", 42);
            o.getMetadata().put("test", "value");
            o.setColor(0x112233);
            cores.add(o);
        }
        cores.getFirst().addChildObject(PathObjects.createAnnotationObject(
                ROIs.createRectangleROI(7000, 30000, 2, 2, ImagePlane.getPlane(2, 4))));
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(cores, 3));
        review = new Review(image);
        scan = new QcScan(image, review, QcRules.DEFAULTS);
        image.setChanged(false);
    }

    private QcResults read() {
        var result = new QcResults(scan.read(() -> false, i -> {}));
        result.classify(review, QcRules.DEFAULTS);
        return result;
    }

    @Test void boundedRequestsAndFailures() {
        server.fail = 3;
        var result = read();
        assertEquals(6, server.requests.size());
        assertEquals(1, server.requests.getFirst().getDownsample());
        assertEquals(4100.0 / 192, server.requests.getLast().getDownsample());
        assertEquals(5330, server.requests.getLast().getWidth());
        assertEquals(104, server.requests.getFirst().getWidth());
        assertEquals(5, result.analyzed());
        assertEquals(1, result.unavailable());
        assertEquals(3, result.needsReview());
        assertTrue(Double.isNaN(result.tissue(review.rows.get(2)).coverage()));
        assertTrue(result.decision(review.rows.get(2)).reasons().contains("failed"));
        for (int i = 0; i < 6; i++) {
            var r = server.requests.get(i);
            assertEquals(2, r.getZ());
            assertEquals(4, r.getT());
            if (i == 2) continue;
            var t = result.tissue(review.rows.get(i));
            assertEquals(100, t.coverage());
            assertEquals(7000 + 12000 * i, t.x(), 0.1);
            assertEquals(30000, t.y(), 0.1);
        }
    }

    @Test void queueFiltersAndChangedReasonsWithoutReads() {
        var results = read();
        var rows = review.rows;
        var a = rows.get(0);
        var b = rows.get(2);
        var c = rows.get(4);
        var reversed = rows.reversed();
        assertSame(b, review.adjacent(a, reversed, 1, results::queued));
        assertSame(c, review.adjacent(a, reversed, -1, results::queued));
        assertSame(a, review.adjacent(c, reversed, 1, results::queued));
        assertSame(c, review.adjacent(a, List.of(c, a), 1, results::queued));
        assertNull(review.adjacent(null, List.of(), 1, results::queued));
        results.dismiss(b);
        assertSame(c, review.adjacent(a, reversed, 1, results::queued));
        assertEquals(1, results.dismissedCount());
        results.restore();
        assertTrue(results.queued(b));
        results.dismiss(b);
        review.mark(List.of(b), false);
        results.classify(review, new QcRules(1, 3, 90, 30));
        assertEquals(0, results.dismissedCount());
        assertFalse(results.queued(b));
        review.discard();
        results.classify(review, QcRules.DEFAULTS);
        assertTrue(results.queued(b));
        assertEquals(6, server.requests.size());
    }

    @Test void repeatedMeasurementRetainsOnlyUnchangedDismissals() {
        var first = read();
        var a = review.rows.get(0);
        var b = review.rows.get(2);
        first.dismiss(a);
        first.dismiss(b);
        server.fail = 9;
        var second = read();
        second.retainDismissals(first);
        assertTrue(second.dismissed(a));
        assertFalse(second.dismissed(b));
        assertTrue(second.queued(b));
        assertEquals(1, second.dismissedCount());
    }

    @Test void pendingAndNativeObjectsSurviveUntilExplicitApply() {
        var a = review.rows.getFirst();
        var o = a.core;
        var id = o.getID();
        var roi = o.getROI();
        var grid = image.getHierarchy().getTMAGrid();
        var child = o.getChildObjects().iterator().next();
        review.mark(List.of(a), false);
        var before = review.counts();
        var results = read();
        results.dismiss(review.rows.get(2));
        results.restore();
        assertTrue(review.refresh(image));
        assertEquals(before, review.counts());
        assertTrue(a.changed());
        assertFalse(results.queued(a));
        assertFalse(image.isChanged());
        assertSame(grid, image.getHierarchy().getTMAGrid());
        for (int i = 0; i < 6; i++) {
            assertSame(cores.get(i), grid.getTMACore(i / 3, i % 3));
            assertEquals(i % 2 == 0, cores.get(i).isMissing());
        }
        assertTrue(review.apply(image));
        assertFalse(o.isMissing());
        for (int i = 1; i < 6; i++) assertEquals(i % 2 == 0, cores.get(i).isMissing());
        assertSame(roi, o.getROI());
        assertEquals(id, o.getID());
        assertEquals("duplicate", o.getName());
        assertEquals("test", o.getCaseID());
        assertEquals("value", o.getMetadata().get("test"));
        assertEquals(42, o.getMeasurementList().get("test"));
        assertEquals(0x112233, o.getColor());
        assertSame(o, child.getParent());
        assertTrue(scan.matches(image, review));
    }

    @Test void cancelDiscardsIncompleteRun() {
        assertThrows(CancellationException.class,
                () -> scan.read(() -> server.requests.size() >= 2, i -> assertEquals(1, i)));
        assertEquals(2, server.requests.size());
        assertFalse(image.isChanged());
    }

    @Test void staleWorkerAndSession() {
        var roi = cores.getFirst().getROI();
        scan.read(() -> false, i -> {
            if (i == 1) cores.getFirst().setROI(roi.translate(2, 2));
        });
        assertFalse(scan.matches(image, review));
        cores.getFirst().setROI(roi);
        assertTrue(scan.matches(image, review));
        assertFalse(scan.matches(new ImageData<>(server), review));
        assertFalse(scan.matches(image, new Review(image)));
        cores.getFirst().setROI(roi.updatePlane(ImagePlane.getPlane(1, 1)));
        assertFalse(scan.matches(image, review));
        cores.getFirst().setROI(roi);
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(cores, 3));
        assertFalse(scan.matches(image, review));
    }

    @Test void invalidGeometryAndUnsupportedImages() {
        cores.set(0, new TMACoreObject());
        image.getHierarchy().setTMAGrid(DefaultTMAGrid.create(cores, 3));
        cores.get(1).setROI(cores.get(2).getROI().updatePlane(ImagePlane.getPlane(5, 6)));
        var fresh = new Review(image);
        var result = new QcScan(image, fresh, QcRules.DEFAULTS).read(() -> false, i -> {});
        assertFalse(result.get(cores.get(0)).readable());
        assertFalse(result.get(cores.get(1)).readable());
        assertEquals(4, server.requests.size());
        assertTrue(QcScan.blocked(image).isEmpty());
        image.setImageType(ImageData.ImageType.FLUORESCENCE);
        assertFalse(QcScan.blocked(image).isEmpty());
        assertFalse(scan.matches(image, review));
    }
}
