package qupath.ext.advtma;

import qupath.lib.gui.viewer.overlays.PathOverlay;
import qupath.lib.images.ImageData;
import qupath.lib.regions.ImageRegion;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** Paint only cached outlines. The viewer supplies the image transform and handles all input. */
final class QcOverlay implements PathOverlay {
    private record Outline(Shape shape, double x, double y, double radius, int z, int t, Color color) {}
    private final ImageData<?> target;
    private final List<Outline> outlines = new ArrayList<>();

    QcOverlay(ImageData<?> target, Review review, QcResults results) {
        this.target = target;
        for (var row : review.rows) {
            var roi = row.core.getROI();
            if (!results.queued(row) || roi == null || roi.isEmpty()) continue;
            var color = switch (results.decision(row).highlight()) {
                case UNAVAILABLE, LIMITED -> new Color(123, 130, 139);
                case CONFLICT -> new Color(162, 46, 218);
                case VERY_LITTLE -> new Color(226, 44, 49);
                case OFFSET -> new Color(241, 115, 5);
                case LOW -> new Color(255, 207, 10);
                case CLEAR -> throw new IllegalStateException();
            };
            double radius = Math.min(roi.getBoundsWidth(), roi.getBoundsHeight()) * 0.1;
            outlines.add(new Outline(roi.getShape(), roi.getBoundsX() + roi.getBoundsWidth() - radius * 0.5,
                    roi.getBoundsY() + radius * 0.5, radius, roi.getZ(), roi.getT(), color));
        }
    }

    @Override public void paintOverlay(Graphics2D graphics, ImageRegion region, double downsample,
                                       ImageData<BufferedImage> image, boolean complete) {
        if (image != target) return;
        var g = (Graphics2D)graphics.create();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke((float)(1.6 * downsample)));
            for (var outline : outlines) {
                if (outline.z != region.getZ() || outline.t != region.getT()) continue;
                g.setColor(outline.color);
                g.draw(outline.shape);
                // A corner dot stays visible where QuPath draws its own grid over the outline.
                double r = Math.min(outline.radius, 5.5 * downsample);
                var dot = new java.awt.geom.Ellipse2D.Double(outline.x - r, outline.y - r, 2 * r, 2 * r);
                g.fill(dot);
                g.setColor(Color.WHITE);
                g.draw(dot);
            }
        } finally {
            g.dispose();
        }
    }
}
