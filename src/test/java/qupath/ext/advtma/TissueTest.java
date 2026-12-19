package qupath.ext.advtma;

import org.junit.jupiter.api.Test;
import qupath.lib.regions.ImagePlane;
import qupath.lib.roi.ROIs;
import qupath.lib.roi.interfaces.ROI;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.DoubleBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class TissueTest {
    private static final ImagePlane PLANE = ImagePlane.getDefaultPlane();
    private static final ROI CORE = ROIs.createEllipseROI(40, 40, 160, 160, PLANE);
    private static final int PURPLE = 0x572366, PINK = 0xf6ddeb, WHITE = 0xffffff;

    private static BufferedImage patch(DoubleBinaryOperator rgb) {
        var pixels = new BufferedImage(240, 240, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < 240; j++)
            for (int i = 0; i < 240; i++)
                pixels.setRGB(i, j, (int)rgb.applyAsDouble(i + 0.5 - 120, j + 0.5 - 120));
        return pixels;
    }

    private static Tissue measure(DoubleBinaryOperator rgb) {
        return Tissue.measure(patch(rgb), 0, 0, 240, 240, CORE, List.of());
    }

    @Test void backgroundsDustAndCorners() {
        for (int blank : List.of(WHITE, 0xf1f0ef, 0xeeedf2, 0xe9e9e9)) {
            var t = measure((x, y) -> Math.hypot(x, y) > 80 || Math.hypot(x, y) < 2 ? PURPLE : blank);
            assertEquals(0, t.coverage());
            assertEquals(100, t.outside());
            assertEquals(0, t.components());
            assertTrue(Double.isNaN(t.offset()) && Double.isNaN(t.x()));
        }
        var speck = measure((x, y) -> Math.hypot(x, y) < 6 ? PURPLE : WHITE);
        assertTrue(speck.coverage() > 0 && Double.isNaN(speck.x()));
    }

    @Test void colourAndDarkUncertainty() {
        for (int colour : List.of(PINK, PURPLE, 0x38184a))
            assertEquals(100, measure((x, y) -> colour).coverage());
        for (int stripe : List.of(0x282828, 0x290620)) {
            var t = measure((x, y) -> Math.abs(x) < 12 ? stripe : PINK);
            assertTrue(t.darkPercent() > 15 && !t.limitation().isBlank());
            assertTrue(Double.isNaN(t.offset()));
            assertEquals(2, t.components());
            assertEquals(50, t.largestPercent(), 0.01);
        }
    }

    @Test void independentOffsetsAndConstantArea() {
        for (int percent : List.of(0, 10, 20, 25)) {
            double shift = 160.0 * percent / 100;
            var t = measure((x, y) -> Math.hypot(x - shift, y) <= 32 ? PURPLE : WHITE);
            assertEquals(16, t.coverage(), 0.15); // 32² / 80²
            assertEquals(percent, t.offset(), 1e-8);
            assertEquals(120 + shift, t.x(), 1e-8);
            assertEquals(120, t.y(), 1e-8);
            assertEquals(1, t.components());
        }
    }

    @Test void ringSplitAndFragment() {
        var ring = measure((x, y) -> Math.hypot(x, y) >= 40 ? PINK : WHITE);
        assertEquals(75, ring.coverage(), 0.15);
        assertEquals(0, ring.offset(), 1e-8);
        var split = measure((x, y) -> Math.hypot(Math.abs(x) - 40, y) < 30 ? PINK : WHITE);
        assertEquals(2, split.components());
        assertEquals(50, split.largestPercent());
        assertEquals(2 * 100.0 * 30 * 30 / (80 * 80), split.coverage(), 0.15);
        var part = measure((x, y) -> x < 0 ? WHITE : PURPLE);
        assertEquals(50, part.coverage());
        assertEquals(100 * 2 / (3 * Math.PI), part.offset(), 0.1);
        assertEquals(120, CORE.getCentroidX());
    }

    @Test void neighboursAndInsufficientBand() {
        var patch = patch((x, y) -> x >= 80 ? PINK : WHITE);
        var near = ROIs.createRectangleROI(200, 0, 40, 240, PLANE);
        assertTrue(Tissue.measure(patch, 0, 0, 240, 240, CORE, List.of()).outside() > 0);
        assertEquals(0, Tissue.measure(patch, 0, 0, 240, 240, CORE, List.of(near.getShape())).outside());
        assertTrue(Double.isNaN(Tissue.measure(patch, 0, 0, 240, 240, CORE,
                List.of(new java.awt.Rectangle(0, 0, 240, 240))).outside()));
    }

    @Test void equivalentDiameterAndActualReturnedDimensions() {
        var roi = ROIs.createRectangleROI(1000, 500, 300, 180, PLANE);
        var patch = new BufferedImage(100, 90, BufferedImage.TYPE_INT_RGB);
        var g = patch.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 100, 90);
        g.setColor(new Color(PURPLE));
        g.fillRect(50, 0, 50, 90);
        g.dispose();
        var t = Tissue.measure(patch, 1000, 500, 300, 180, roi, List.of());
        assertEquals(50, t.coverage());
        assertEquals(1225, t.x());
        assertEquals(590, t.y());
        assertEquals(7500 / (2 * Math.sqrt(54000 / Math.PI)), t.offset(), 1e-8);
    }

    @Test void insufficientOrClippedSamplesCannotMasqueradeAsEmpty() {
        var pixels = patch((x, y) -> WHITE);
        var major = ROIs.createEllipseROI(-80, 40, 160, 160, PLANE);
        var minor = ROIs.createEllipseROI(-20, 40, 160, 160, PLANE);
        var tiny = ROIs.createEllipseROI(40, 40, 6, 6, PLANE);
        for (var roi : List.of(major, tiny)) {
            var t = Tissue.measure(pixels, 0, 0, 240, 240, roi, List.of());
            assertFalse(t.readable());
            assertFalse(t.limitation().isEmpty());
        }
        var t = Tissue.measure(pixels, 0, 0, 240, 240, minor, List.of());
        assertTrue(t.readable() && t.limitation().contains("clipped"));
    }
}
