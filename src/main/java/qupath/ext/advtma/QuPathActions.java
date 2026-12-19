package qupath.ext.advtma;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import qupath.imagej.detect.dearray.TMADearrayerPluginIJ;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.gui.commands.Commands;
import qupath.lib.gui.commands.TMACommands;
import qupath.lib.images.ImageData;
import qupath.lib.plugins.TaskRunner;

import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native commands shared by successive windows of one QuPath instance. */
final class QuPathActions {
    static final String CLEAN = "Creation requires an empty hierarchy. Open a clean duplicate image without a grid, annotations or detections.";
    private static final String UNAVAILABLE = "QuPath’s ImageJ TMA dearrayer is unavailable. Use Specify grid… or open an existing grid.";
    private final AtomicBoolean creating = new AtomicBoolean();
    final QuPathGUI gui;

    QuPathActions(QuPathGUI gui) {
        this.gui = gui;
    }

    static boolean clean(ImageData<?> data) {
        return data != null && data.getHierarchy().getTMAGrid() == null && data.getHierarchy().isEmpty();
    }

    boolean active(ImageData<?> data) {
        return data != null && data == gui.getImageData() && gui.getViewer() != null
                && data == gui.getViewer().getImageData();
    }

    void create(ImageData<BufferedImage> data, boolean automatic) {
        if (!active(data) || !clean(data)) {
            warn(CLEAN);
            return;
        }
        if (!creating.compareAndSet(false, true)) {
            warn("A grid command is already running.");
            return;
        }
        try {
            if (automatic) Detector.open(this, data);
            else TMACommands.promptToCreateTMAGrid(data);
        } catch (LinkageError error) {
            warn(automatic ? UNAVAILABLE : "QuPath’s grid dialog is unavailable.");
        } catch (Exception error) {
            warn("Could not complete the native grid command. Check the slide and grid settings.");
        } finally {
            creating.set(false);
        }
    }

    // Isolate optional ImageJ linkage. QuPath 0.7's modeless dialog resolves the active
    // image again on Run, potentially many times after the original request.
    private static final class Detector extends TMADearrayerPluginIJ {
        private final QuPathActions host;
        private final ImageData<BufferedImage> target;

        private Detector(QuPathActions host, ImageData<BufferedImage> target) {
            this.host = host;
            this.target = target;
        }

        static void open(QuPathActions host, ImageData<BufferedImage> target) throws Exception {
            host.gui.runPlugin(new Detector(host, target), null, true);
        }

        @Override
        public boolean runPlugin(TaskRunner runner, ImageData<BufferedImage> data, String args) {
            if (target != data || !host.creating.compareAndSet(false, true)) {
                host.warn("Slide changed or creation is busy. Close this dialog and start again.");
                return false;
            }
            try {
                if (!clean(data)) {
                    host.warn(CLEAN);
                    return false;
                }
                // Delegate unchanged parameters and record the real native plugin in workflow history.
                boolean completed = new TMADearrayerPluginIJ().runPlugin(runner, data, args);
                if (data.getHierarchy().getTMAGrid() == null) {
                    host.warn("No grid was created. Check the native dearrayer settings or specify a grid manually.");
                    return false;
                }
                return completed;
            } catch (LinkageError error) {
                host.warn(UNAVAILABLE);
                return false;
            } catch (RuntimeException error) {
                host.warn("Detection could not finish. Check the slide and dearrayer settings.");
                return false;
            } finally {
                host.creating.set(false);
            }
        }
    }

    void showTable(ImageData<BufferedImage> data, boolean gridView) {
        if (!active(data) || data.getHierarchy().getTMAGrid() == null) return;
        try {
            if (gridView) Commands.showTMACoreGridView(gui);
            else Commands.showTMAMeasurementTable(gui, data);
        } catch (RuntimeException | LinkageError error) {
            warn("QuPath could not open this native view. Check the active slide and grid.");
        }
    }

    boolean jump(Review.Row row) {
        if (!Double.isFinite(row.x()) || !Double.isFinite(row.y())) return false;
        var viewer = gui.getViewer();
        viewer.setSelectedObject(row.core);
        viewer.centerROI(row.core.getROI());
        return true;
    }

    private void warn(String message) {
        Platform.runLater(() -> {
            var alert = new Alert(Alert.AlertType.WARNING, message);
            alert.initOwner(gui.getStage());
            alert.setHeaderText("Advanced TMA");
            alert.show();
        });
    }
}
