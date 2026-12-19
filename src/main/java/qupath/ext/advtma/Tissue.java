package qupath.ext.advtma;

import qupath.lib.roi.interfaces.ROI;

import java.awt.BasicStroke;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.util.List;

import static java.lang.Double.NaN;

/** Pure sampled measurements. All positions are in the full-resolution image coordinate system. */
record Tissue(double coverage, double x, double y, double offset, double outside,
              int components, double largestPercent, double darkPercent, String limitation) {
    static final double BAND = 0.15;

    static Tissue unavailable(String reason) {
        return new Tissue(NaN, NaN, NaN, NaN, NaN, 0, NaN, NaN, reason);
    }

    boolean readable() { return Double.isFinite(coverage); }

    static double diameter(ROI roi) { return 2 * Math.sqrt(roi.getArea() / Math.PI); }

    // Fixed white reference. Near-black pixels are ambiguous even with a colour cast.
    private static int category(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        int max = Math.max(r, Math.max(g, b));
        int spread = max - Math.min(r, Math.min(g, b));
        int sum = r + g + b;
        if (max < 55 || (sum < 3 * 85 && spread < 20)) return -1;
        return sum <= 3 * 243 && spread >= 14 ? 1 : 0;
    }

    static Tissue measure(BufferedImage pixels, int left, int top, int width, int height,
                          ROI roi, List<Shape> neighbours) {
        int w = pixels.getWidth(), h = pixels.getHeight();
        double sx = (double) width / w, sy = (double) height / h;
        double d = diameter(roi);
        double expected = roi.getArea() / (sx * sy);
        if (!Double.isFinite(expected) || expected < 100 || d / Math.max(sx, sy) < 12)
            return unavailable("Too few samples");
        Shape mask = roi.getShape();
        var band = new BasicStroke((float)(2 * BAND * d), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                .createStrokedShape(mask);
        boolean[] tissue = new boolean[w * h];
        int inside = 0, dark = 0, around = 0, external = 0;
        for (int j = 0; j < h; j++) {
            double y = top + (j + 0.5) * sy;
            sample: for (int i = 0; i < w; i++) {
                double x = left + (i + 0.5) * sx;
                int rgb = pixels.getRGB(i, j);
                if ((rgb >>> 24) != 255) continue;
                if (mask.contains(x, y)) {
                    inside++;
                    int kind = category(rgb);
                    if (kind < 0) dark++;
                    if (kind > 0) tissue[j * w + i] = true;
                } else if (band.contains(x, y)) {
                    for (var other : neighbours)
                        if (other.contains(x, y)) continue sample;
                    around++;
                    if (category(rgb) > 0) external++;
                }
            }
        }
        if (inside < 0.8 * expected) return unavailable("Clipped or invalid pixels (over 20%)");
        if (inside < 100) return unavailable("Too few valid samples");

        // Eight-connected components inside the ROI only. No hole filling or closing.
        int cutoff = Math.max(3, (int)Math.ceil(inside * 0.002));
        int[] queue = new int[tissue.length];
        int total = 0, count = 0, largest = 0;
        double sumX = 0, sumY = 0;
        for (int start = 0; start < tissue.length; start++) {
            if (!tissue[start]) continue;
            tissue[start] = false;
            queue[0] = start;
            int size = 1;
            for (int k = 0; k < size; k++) {
                int i = queue[k] % w, j = queue[k] / w;
                for (int b = Math.max(0, j - 1); b <= Math.min(h - 1, j + 1); b++) {
                    for (int a = Math.max(0, i - 1); a <= Math.min(w - 1, i + 1); a++) {
                        int n = b * w + a;
                        if (tissue[n]) {
                            queue[size++] = n;
                            tissue[n] = false;
                        }
                    }
                }
            }
            if (size < cutoff) continue;
            count++;
            largest = Math.max(largest, size);
            total += size;
            for (int k = 0; k < size; k++) {
                sumX += queue[k] % w + 0.5;
                sumY += queue[k] / w + 0.5;
            }
        }

        double coverage = 100.0 * total / inside, darkPercent = 100.0 * dark / inside;
        boolean clipped = inside < 0.97 * expected;
        boolean ambiguous = darkPercent >= 5;
        boolean enough = total >= 16 && coverage >= 2;
        String limitation = ambiguous ? "Dark pixels may obscure tissue" : "";
        if (clipped) limitation += (ambiguous ? " · " : "") + "Partially clipped or invalid pixels";
        if (!enough && coverage >= 2) limitation += " Insufficient centroid samples";
        boolean reliable = enough && !clipped && !ambiguous;
        double cx = reliable ? left + sx * sumX / total : NaN;
        double cy = reliable ? top + sy * sumY / total : NaN;
        double offset = 100 * Math.hypot(cx - roi.getCentroidX(), cy - roi.getCentroidY()) / d;
        double outside = around < Math.max(32, 0.1 * expected) ? NaN : 100.0 * external / around;
        return new Tissue(coverage, cx, cy, offset, outside, count,
                total == 0 ? NaN : 100.0 * largest / total, darkPercent, limitation.strip());
    }
}
