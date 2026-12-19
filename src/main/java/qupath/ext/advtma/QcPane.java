package qupath.ext.advtma;

import javafx.concurrent.Task;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import qupath.lib.gui.viewer.QuPathViewer;
import qupath.lib.images.ImageData;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static qupath.ext.advtma.ControlPanel.button;
import static qupath.ext.advtma.ControlPanel.line;
import static qupath.ext.advtma.CoreTable.display;

/** FX-thread session owner. A single worker reads pixels, with no access to the panel. */
final class QcPane {
    private static final System.Logger LOG = System.getLogger(QcPane.class.getName());
    private final java.util.concurrent.ExecutorService worker =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Advanced TMA QC").factory());
    private final QuPathActions host;
    private final CoreTable table;
    private final Runnable refresh, render;
    private final Consumer<Review.Row> jump;
    private ImageData<BufferedImage> image;
    private Review review;
    private QuPathViewer viewer;
    private QcOverlay overlay;
    private QcRules rules = QcRules.DEFAULTS;
    private QcScan complete, running;
    private QcResults results;
    private Task<QcResults> task;
    private long generation;
    private String notice = "";

    private final Button run = button("Run QC", this::start);
    private final Button cancel = button("Cancel", this::cancel);
    private final Button clear = button("Clear QC", this::clear);
    private final CheckBox assume = new CheckBox("Assume H&E for untyped RGB");
    private final ProgressBar progress = new ProgressBar();
    private final CheckBox show = new CheckBox("Show QC overlay");
    private final Button previous = button("Previous issue", () -> navigate(-1));
    private final Button next = button("Next issue", () -> navigate(1));
    private final Button dismiss = button("Dismiss issue", this::dismiss);
    private final Button restore = button("Restore dismissed", this::restore);
    private final TextField veryLittle = field("Very little below");
    private final TextField low = field("Low below");
    private final TextField substantial = field("Substantial from");
    private final TextField offset = field("Possible offset above");
    private final Label validation = label("qc-validation");
    final CheckBox only = new CheckBox("Needs review only");
    final Label status = label("qc-summary");
    final Label details = label("qc-details");
    final Label legend = label("qc-legend");
    final HBox controls = line(run, cancel, clear, progress, assume, show);
    final HBox actions = line(previous, next, dismiss, restore, new Label("Visible issues · Grid order · Wraps"));
    final TitledPane settings = new TitledPane();

    QcPane(QuPathActions host, CoreTable table, Runnable refresh, Runnable render, Consumer<Review.Row> jump) {
        this.host = host;
        this.table = table;
        this.refresh = refresh;
        this.render = render;
        this.jump = jump;
        run.setStyle("-fx-font-weight: bold;");
        status.setTooltip(new Tooltip("Analyzed includes limited reads. Unavailable has no coverage. "
                + "Needs review counts all undismissed issues, including failed reads."));
        legend.setText("Grey limited/unavailable · Purple flag conflict · Red very little · Orange offset · Yellow low/partial");
        show.setSelected(true);
        assume.setOnAction(e -> {
            if (!assume.isSelected()) reset("");
            render.run();
        });
        show.setOnAction(e -> paint());
        only.setOnAction(e -> render.run());
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> selection());
        settings.setText("Experimental QC thresholds (%)");
        settings.setExpanded(false);
        var explanation = label("qc-explanation");
        explanation.setText("Coverage is visible tissue inside the ROI. Partial spans low to substantial. "
                + "Offset is tissue-centroid distance as % of diameter. Outside band is supporting evidence only.");
        settings.setContent(new VBox(4, explanation,
                line(new Label("Very little <"), veryLittle, new Label("Low <"), low,
                        new Label("Substantial ≥"), substantial, new Label("Offset >"), offset),
                line(button("Update thresholds", this::thresholds), button("Reset defaults", () -> {
                    defaults();
                    thresholds();
                }), validation)));
        defaults();
        progress.setPrefWidth(100);
        progress.managedProperty().bind(progress.visibleProperty());
        assume.managedProperty().bind(assume.visibleProperty());
        for (var node : List.of(legend, details, actions)) node.managedProperty().bind(node.visibleProperty());
    }

    private static TextField field(String label) {
        var field = new TextField();
        field.setPrefColumnCount(4);
        field.setAccessibleText(label);
        return field;
    }

    private static Label label(String id) {
        var label = new Label();
        label.setId(id);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }

    private void clear() {
        reset("");
        render.run();
    }

    private void defaults() {
        var d = QcRules.DEFAULTS;
        veryLittle.setText(display(d.veryLittle()));
        low.setText(display(d.low()));
        substantial.setText(display(d.substantial()));
        offset.setText(display(d.offset()));
    }

    private void thresholds() {
        try {
            rules = new QcRules(Double.parseDouble(veryLittle.getText()), Double.parseDouble(low.getText()),
                    Double.parseDouble(substantial.getText()), Double.parseDouble(offset.getText()));
            validation.setText(results == null ? "Ready for QC" : "Applied to cached measurements");
            render.run();
        } catch (NumberFormatException e) {
            validation.setText("Enter percentages as numbers with a decimal point.");
        } catch (IllegalArgumentException e) {
            validation.setText(e.getMessage());
        }
    }

    void sync(ImageData<BufferedImage> active, Review current, boolean invalidated) {
        var target = host.gui.getViewer();
        if (invalidated || image != active || viewer != target || review != current
                || complete != null && !complete.matches(active, current)
                || running != null && !running.matches(active, current)) {
            reset(complete != null || running != null ? "Image, viewer or grid changed. QC cleared." : "");
            assume.setSelected(false);
        }
        image = active;
        review = current;
        viewer = target;
    }

    private String blocked() {
        if (review == null || review.rows.isEmpty()) return "Open an image with a TMA grid to run QC.";
        String reason = QcScan.blocked(image);
        if (!reason.isEmpty()) return reason;
        if (image.getImageType() == ImageData.ImageType.UNSET && !assume.isSelected())
            return "Confirm the H&E assumption for this untyped RGB image.";
        return "";
    }

    private void start() {
        refresh.run();
        if (task != null || !host.active(image) || !blocked().isEmpty()) return;
        long token = ++generation;
        var scan = new QcScan(image, review, rules);
        running = scan;
        int total = review.rows.size();
        long started = System.nanoTime();
        var job = new Task<QcResults>() {
            @Override protected QcResults call() {
                long[] last = {0};
                return new QcResults(scan.read(this::isCancelled, count -> {
                    long now = System.nanoTime();
                    if (count == total || now - last[0] >= 100_000_000) {
                        updateProgress(count, total);
                        last[0] = now;
                    }
                }));
            }
        };
        task = job;
        job.setOnSucceeded(e -> {
            if (token != generation) return;
            refresh.run();
            if (token != generation) return;
            finish();
            if (host.active(image) && scan.matches(image, review) && scan.rules.equals(rules)) {
                var accepted = job.getValue();
                accepted.classify(review, rules);
                accepted.retainDismissals(results);
                results = accepted;
                complete = scan;
                notice = "";
                LOG.log(System.Logger.Level.INFO, "QC: {0} positions, {1} unavailable, {2} ms",
                        total, results.unavailable(), (System.nanoTime() - started) / 1_000_000);
            } else reset("QC discarded because the source changed.");
            render.run();
        });
        job.setOnFailed(e -> {
            if (token != generation) return;
            finish();
            notice = "Run failed. Check image availability.";
            refresh.run();
        });
        progress.progressProperty().bind(job.progressProperty());
        notice = "";
        render.run();
        worker.execute(job);
    }

    private void finish() {
        generation++;
        progress.progressProperty().unbind();
        task = null;
        running = null;
    }

    private void cancel() {
        if (task == null) return;
        task.cancel();
        finish();
        notice = "Cancelled." + (results == null ? "" : " Previous run retained.");
        refresh.run();
    }

    private void reset(String message) {
        if (task != null) task.cancel();
        finish();
        results = null;
        complete = null;
        notice = message;
        only.setSelected(false);
        detach();
    }

    void close() {
        reset("");
        worker.shutdownNow();
    }

    QcResults classify() {
        if (results != null) results.classify(review, rules);
        return results;
    }

    void update(List<Review.Row> visible) {
        boolean ready = results != null, busy = task != null;
        var reason = blocked();
        assume.setVisible(review != null && image.getImageType() == ImageData.ImageType.UNSET && image.getServer().isRGB());
        assume.setDisable(busy);
        settings.setDisable(busy);
        run.setDisable(busy || !reason.isEmpty());
        progress.setVisible(busy);
        cancel.setDisable(!busy);
        clear.setDisable(!ready || busy);
        only.setDisable(!ready);
        show.setDisable(!ready);
        details.setVisible(ready);
        actions.setVisible(ready);
        long count = ready ? visible.stream().filter(results::queued).count() : 0;
        previous.setDisable(count == 0);
        next.setDisable(count == 0);
        restore.setDisable(!ready || results.dismissedCount() == 0);
        String summary = ready ? "Analyzed %d · Needs review %d · Dismissed %d · Unavailable %d · Visible issues %d"
                .formatted(results.analyzed(), results.needsReview(), results.dismissedCount(), results.unavailable(), count)
                : "Not run" + (reason.isEmpty() ? "" : " · " + reason);
        status.setText((busy ? "Running… " : notice.isEmpty() ? "" : notice + " ") + summary);
        selection();
        if (results == null || results.takeOverlayChange()) paint();
    }

    private void selection() {
        var row = table.getSelectionModel().getSelectedItem();
        dismiss.setDisable(results == null || !results.queued(row));
        if (results == null || row == null) {
            details.setText("Select a position for measured values and all concerns.");
            return;
        }
        var t = results.tissue(row);
        details.setText("R" + (row.row + 1) + " C" + (row.column + 1) + " · " + (results.dismissed(row) ? "Dismissed · " : "") + results.decision(row).reasons()
                + " · Tissue " + percent(t.coverage()) + " · Tissue-centroid offset " + percent(t.offset())
                + " · Centroid (" + display(t.x()) + ", " + display(t.y()) + ") px"
                + "\nOutside " + percent(t.outside()) + " · Components " + (t.readable() ? t.components() : "—")
                + " · Largest " + percent(t.largestPercent()) + " · Dark " + percent(t.darkPercent())
                + "\nCoverage cutoffs " + rules.veryLittle() + " / " + rules.low() + " / " + rules.substantial()
                + "% · Offset > " + rules.offset() + "% of diameter · Layout unknown");
    }

    private static String percent(double value) {
        return Double.isFinite(value) ? display(value) + "%" : "—";
    }

    private void navigate(int direction) {
        if (results == null) return;
        var row = review.adjacent(table.getSelectionModel().getSelectedItem(), table.getItems(), direction, results::queued);
        if (row != null) jump.accept(row);
    }

    private void dismiss() {
        results.dismiss(table.getSelectionModel().getSelectedItem());
        render.run();
    }

    private void restore() {
        results.restore();
        render.run();
    }

    private void detach() {
        if (overlay != null) {
            viewer.getCustomOverlayLayers().remove(overlay);
            viewer.repaint();
            overlay = null;
        }
    }

    private void paint() {
        detach();
        legend.setVisible(results != null && show.isSelected());
        if (!legend.isVisible() || viewer == null || viewer.getImageData() != image) return;
        overlay = new QcOverlay(image, review, results);
        viewer.getCustomOverlayLayers().add(overlay);
        viewer.repaint();
    }
}
