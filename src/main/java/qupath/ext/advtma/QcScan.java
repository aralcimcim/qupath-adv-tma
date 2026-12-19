package qupath.ext.advtma;

import qupath.lib.images.ImageData;
import qupath.lib.images.servers.ImageServer;
import qupath.lib.images.servers.ImageServerMetadata;
import qupath.lib.objects.TMACoreObject;
import qupath.lib.regions.RegionRequest;
import qupath.lib.roi.interfaces.ROI;

import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Captured on FX. The worker uses immutable ROIs and the image server, never live grid state. */
final class QcScan {
    private record Site(TMACoreObject key, ROI roi) {}
    private final List<Site> sites;
    private final ImageServer<BufferedImage> server;
    private final ImageServerMetadata metadata;
    private final ImageData.ImageType type;
    private final Review source;
    final QcRules rules;

    QcScan(ImageData<BufferedImage> image, Review review, QcRules rules) {
        server = image.getServer();
        metadata = server.getMetadata();
        type = image.getImageType();
        source = review;
        this.rules = rules;
        sites = review.rows.stream().map(row -> new Site(row.core, row.core.getROI())).toList();
    }

    static String blocked(ImageData<?> image) {
        if (image == null || !image.getServer().isRGB()) return "QC requires an RGB brightfield H&E slide.";
        return switch (image.getImageType()) {
            case BRIGHTFIELD_H_E, UNSET -> "";
            default -> "Unsupported image type. QC is for RGB brightfield H&E only.";
        };
    }

    boolean matches(ImageData<?> image, Review review) {
        return review == source && image != null && image.getServer() == server
                && metadata == server.getMetadata() && image.getImageType() == type && source.valid(image);
    }

    Map<TMACoreObject, Tissue> read(BooleanSupplier stopped, IntConsumer progress) {
        var results = new IdentityHashMap<TMACoreObject, Tissue>();
        for (var site : sites) {
            if (stopped.getAsBoolean()) throw new CancellationException();
            Tissue result;
            try {
                result = read(site);
            } catch (IOException | RuntimeException e) {
                result = Tissue.unavailable("Region read or geometry failed");
            }
            if (stopped.getAsBoolean()) throw new CancellationException();
            results.put(site.key(), result);
            progress.accept(results.size());
        }
        return results;
    }

    private Tissue read(Site site) throws IOException {
        var roi = site.roi();
        if (roi == null || !roi.isArea() || roi.isEmpty() || !Double.isFinite(roi.getCentroidX())
                || !Double.isFinite(roi.getCentroidY()) || !(Tissue.diameter(roi) > 0))
            return Tissue.unavailable("Invalid or absent area ROI");
        if (roi.getZ() < 0 || roi.getZ() >= server.nZSlices() || roi.getT() < 0 || roi.getT() >= server.nTimepoints())
            return Tissue.unavailable("Invalid image plane");
        double margin = Tissue.BAND * Tissue.diameter(roi);
        int x = Math.max(0, (int)Math.floor(roi.getBoundsX() - margin));
        int y = Math.max(0, (int)Math.floor(roi.getBoundsY() - margin));
        int right = Math.min(server.getWidth(), (int)Math.ceil(roi.getBoundsX() + roi.getBoundsWidth() + margin));
        int bottom = Math.min(server.getHeight(), (int)Math.ceil(roi.getBoundsY() + roi.getBoundsHeight() + margin));
        if (right <= x || bottom <= y) return Tissue.unavailable("ROI outside slide");
        double downsample = Math.max(1, Math.max(roi.getBoundsWidth(), roi.getBoundsHeight()) / 192);
        var request = RegionRequest.createInstance(server.getPath(), downsample, x, y, right - x, bottom - y,
                roi.getZ(), roi.getT());
        var neighbours = new ArrayList<Shape>();
        for (var other : sites) {
            var r = other.roi();
            if (other != site && r != null && r.isArea() && r.getZ() == roi.getZ() && r.getT() == roi.getT()
                    && r.getBoundsX() < right && r.getBoundsY() < bottom && r.getBoundsX() + r.getBoundsWidth() > x
                    && r.getBoundsY() + r.getBoundsHeight() > y)
                neighbours.add(r.getShape());
        }
        var pixels = server.readRegion(request);
        if (pixels == null) return Tissue.unavailable("Empty server response");
        if (pixels.getWidth() > 512 || pixels.getHeight() > 512)
            return Tissue.unavailable("Server did not downsample");
        return Tissue.measure(pixels, x, y, right - x, bottom - y, roi, neighbours);
    }
}
