package qupath.ext.advtma;

import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.images.ImageData;
import qupath.lib.objects.hierarchy.PathObjectHierarchy;
import qupath.lib.objects.hierarchy.events.PathObjectHierarchyListener;
import qupath.lib.objects.hierarchy.events.PathObjectSelectionListener;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

final class ControlPanel {
    final Stage stage = new Stage();
    private final QuPathActions host;
    private final QuPathGUI gui;
    private ImageData<BufferedImage> image;
    private PathObjectHierarchy hierarchy;
    private Review review;
    private final QcPane qc;
    private final AtomicBoolean pixelsChanged = new AtomicBoolean();
    private final java.beans.PropertyChangeListener dataChanged = event -> {
        if ("imageType".equals(event.getPropertyName()) || "serverMetadata".equals(event.getPropertyName())) {
            pixelsChanged.set(true);
            queueRefresh();
        }
    };
    private boolean closed;
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final AtomicBoolean selectionQueued = new AtomicBoolean();
    private final AtomicBoolean imageChanged = new AtomicBoolean();
    private final ChangeListener<Object> activeChanged = (obs, old, current) -> {
        // Even a switch away and back within one JavaFX pulse must invalidate the preview.
        if (old instanceof ImageData<?> || current instanceof ImageData<?>) imageChanged.set(true);
        queueRefresh();
    };
    private final PathObjectHierarchyListener objectsChanged = e -> queueRefresh();
    private final PathObjectSelectionListener selectionChanged = (current, old, all) -> queueSelection();

    private final Label title = new Label();
    private final Label totals = new Label();
    private final Label message = new Label();
    private final Label hint = new Label();
    private final Label results = new Label();
    private final Label empty = new Label();
    private final TextField search = new TextField();
    private final ComboBox<Review.Filter> filter = new ComboBox<>();
    private final CoreTable table = new CoreTable(this::jump);
    private final Button detect = button("Detect cores…", () -> create(true));
    private final Button specify = button("Specify grid…", () -> create(false));
    private final Button previous = button("Previous missing", () -> navigate(-1));
    private final Button next = button("Next missing", () -> navigate(1));
    private final Button missing = button("Mark missing", () -> mark(true));
    private final Button present = button("Mark present", () -> mark(false));
    private final Button discard = button("Discard changes", this::discard);
    private final Button apply = button("Apply changes", this::apply);
    private final Button measurements = button("Measurements", () -> hostTable(false));
    private final Button gridView = button("Grid view", () -> hostTable(true));

    ControlPanel(QuPathActions host) {
        this.host = host;
        gui = host.gui;
        qc = new QcPane(host, table, this::refresh, this::render, this::jump);
        stage.initOwner(gui.getStage());
        stage.setTitle("Advanced TMA — Control Panel");
        stage.setScene(new Scene(content(), 978, 658));
        stage.setMinWidth(520);
        stage.setMinHeight(380);
        stage.setOnCloseRequest(event -> {
            if (pending() && !confirm("Discard the pending changes?", "The preview will be lost.", "Discard", "Stay"))
                event.consume();
        });
        stage.setOnHidden(event -> {
            closed = true;
            qc.close();
            if (image != null) image.removePropertyChangeListener(dataChanged);
            gui.imageDataProperty().removeListener(activeChanged);
            gui.viewerProperty().removeListener(activeChanged);
            listen(null);
        });
        gui.imageDataProperty().addListener(activeChanged);
        gui.viewerProperty().addListener(activeChanged);
        refresh();
        queueSelection();
    }

    private ScrollPane content() {
        title.setStyle("-fx-font-size: 1.25em; -fx-font-weight: bold;");
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);
        totals.setStyle("-fx-font-weight: bold;");
        hint.setWrapText(true);
        hint.setMinHeight(Region.USE_PREF_SIZE);
        hint.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(hint, Priority.ALWAYS);
        message.setWrapText(true);
        message.setMinHeight(Region.USE_PREF_SIZE);
        message.setStyle("-fx-font-weight: bold;");
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        var notice = line(message, button("Dismiss", () -> message.setText("")));
        notice.visibleProperty().bind(message.textProperty().isNotEmpty());
        notice.managedProperty().bind(notice.visibleProperty());

        search.setPromptText("Search core name");
        search.setAccessibleText("Search core name");
        HBox.setHgrow(search, Priority.ALWAYS);
        filter.getItems().setAll(Review.Filter.values());
        filter.setValue(Review.Filter.All);
        filter.setAccessibleText("Filter by proposed status");
        filter.valueProperty().addListener((o, a, b) -> render());
        search.textProperty().addListener((o, a, b) -> render());
        var cases = new CheckBox("Case ID");
        cases.selectedProperty().bindBidirectional(table.caseId.visibleProperty());
        table.setPlaceholder(empty);
        table.setMinHeight(145);
        VBox.setVgrow(table, Priority.ALWAYS);
        missing.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        present.disableProperty().bind(missing.disableProperty());
        apply.setStyle("-fx-font-weight: bold;");
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var root = new VBox(6,
                line(title, button("Refresh", this::refresh)),
                totals, notice,
                line(detect, specify, hint),
                new Separator(),
                qc.controls, qc.status, qc.actions, qc.legend,
                line(search, filter, cases, qc.only, results), qc.settings,
                table, qc.details,
                line(previous, next, new Label("Visible missing cores only · Grid order · Wraps")),
                line(missing, present, spacer, discard, apply),
                new Separator(),
                line(measurements, gridView, new Label("Native views show applied flags only.")));
        root.setPadding(new Insets(11));
        root.setMinWidth(775);
        var scroll = new ScrollPane(root);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        return scroll;
    }

    static HBox line(javafx.scene.Node... nodes) {
        var box = new HBox(9, nodes);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    static Button button(String text, Runnable action) {
        var button = new Button(text);
        button.setMinWidth(Region.USE_PREF_SIZE);
        button.setOnAction(event -> action.run());
        return button;
    }

    private void listen(PathObjectHierarchy nextHierarchy) {
        if (hierarchy != null) {
            hierarchy.removeListener(objectsChanged);
            hierarchy.getSelectionModel().removePathObjectSelectionListener(selectionChanged);
        }
        hierarchy = nextHierarchy;
        if (hierarchy != null) {
            hierarchy.addListener(objectsChanged);
            hierarchy.getSelectionModel().addPathObjectSelectionListener(selectionChanged);
        }
    }

    private void queueRefresh() {
        if (refreshQueued.compareAndSet(false, true)) Platform.runLater(() -> {
            refreshQueued.set(false);
            if (!closed) refresh();
        });
    }

    private void queueSelection() {
        if (selectionQueued.compareAndSet(false, true)) Platform.runLater(() -> {
            selectionQueued.set(false);
            if (!closed && hierarchy != null && host.active(image))
                table.reveal(hierarchy.getSelectionModel().getSelectedObject());
        });
    }

    private boolean pending() {
        return review != null && review.counts().pending() > 0;
    }

    private void refresh() {
        if (closed) return;
        var active = gui.getImageData();
        var current = active == null ? null : active.getHierarchy();
        boolean switched = imageChanged.getAndSet(false) || image != active || hierarchy != current;
        if (switched) {
            message.setText("");
            if (image != null) image.removePropertyChangeListener(dataChanged);
            image = active;
            if (image != null) image.addPropertyChangeListener(dataChanged);
            listen(current);
            queueSelection();
        }
        boolean grid = hierarchy != null && hierarchy.getTMAGrid() != null;
        if (review != null && (switched || !grid || !review.refresh(active))) {
            if (pending()) message.setText("Slide, grid or staged core changed externally. Preview discarded. No edits applied.");
            review = null;
        }
        if (grid && review == null) {
            try {
                review = new Review(image);
            } catch (IllegalArgumentException | IndexOutOfBoundsException error) {
                message.setText("Grid membership is inconsistent. Check the grid in QuPath before reviewing.");
            }
        }
        boolean invalidated = pixelsChanged.getAndSet(false);
        qc.sync(image, review, switched || invalidated);
        title.setText(image == null ? "Open a TMA slide in QuPath" : CoreTable.display(gui.getDisplayedImageName(image)));
        boolean allow = !grid && QuPathActions.clean(image);
        detect.setDisable(!allow);
        specify.setDisable(!allow);
        measurements.setDisable(!grid);
        gridView.setDisable(!grid);
        hint.setText(image == null ? "Grid creation and review require an active slide."
                : grid ? "Double-click a row or press Enter to centre the viewer."
                : allow ? "Both open QuPath dialogs. Grid creation is separate from pending edits."
                : QuPathActions.CLEAN);
        render();
    }

    private void render() {
        boolean ready = review != null;
        search.setDisable(!ready);
        filter.setDisable(!ready);
        empty.setText(ready ? "No matching cores" : image == null ? "Open a TMA slide in QuPath" : "No grid available for review");
        var evidence = qc.classify();
        List<Review.Row> visible = ready ? review.rows.stream()
                .filter(row -> row.matches(search.getText(), filter.getValue()))
                .filter(row -> !qc.only.isSelected() || evidence == null || evidence.queued(row)).toList() : List.of();
        table.showRows(visible, evidence);
        qc.update(visible);
        results.setText(ready ? visible.size() + " of " + review.rows.size() + " cores" : "— cores");
        previous.setDisable(visible.stream().noneMatch(Review.Row::missing));
        next.setDisable(previous.isDisabled());
        var counts = ready ? review.counts() : null;
        apply.setDisable(counts == null || counts.pending() == 0);
        discard.setDisable(apply.isDisabled());
        if (ready) {
            totals.setText("%d × %d   ·   Total %d   ·   Present %d   ·   Missing %d (%s)   ·   Pending %d%s"
                    .formatted(review.height, review.width, counts.total(), counts.present(), counts.missing(),
                            counts.percent(), counts.pending(), counts.pending() == 0 ? "" : "   ·   Preview"));
        } else {
            totals.setText("Grid —   ·   Total —   ·   Present —   ·   Missing —   ·   Pending —");
        }
    }

    private boolean current() {
        if (!imageChanged.get() && review != null && host.active(image) && review.refresh(image)) return true;
        refresh();
        return false;
    }

    private void create(boolean automatic) {
        host.create(image, automatic);
        refresh();
    }

    private void hostTable(boolean gridView) {
        host.showTable(image, gridView);
    }

    private void jump(Review.Row row) {
        if (row == null || !current() || !review.rows.contains(row)) return;
        table.reveal(row.core);
        if (!host.jump(row)) message.setText("This core has no usable centre. The viewer has not moved.");
    }

    private void navigate(int direction) {
        if (current()) jump(review.adjacentMissing(table.getSelectionModel().getSelectedItem(), table.getItems(), direction));
    }

    private void mark(boolean value) {
        if (!current()) return;
        var selected = table.getSelectionModel().getSelectedItems();
        // A previous apply or discard notice no longer describes the new preview.
        if (selected.stream().anyMatch(row -> row.missing() != value)) message.setText("");
        review.mark(selected, value);
        render();
    }

    private void discard() {
        review.discard();
        refresh();
    }

    private void apply() {
        if (!current() || !pending()) return;
        var snapshot = review;
        var n = snapshot.counts();
        String details = "Present → Missing: %d%nMissing → Present: %d%n%nSave in QuPath to keep applied changes."
                .formatted(n.toMissing(), n.toPresent());
        if (!confirm("Apply changes to " + gui.getDisplayedImageName(image) + "?", details, "Apply", "Cancel")) return;
        // A modal dialog runs a nested event loop. Never substitute a newly loaded review.
        if (closed || imageChanged.get() || snapshot != review || !host.active(image) || !snapshot.apply(gui.getImageData())) {
            message.setText("The slide or grid changed. No edits applied. Review the current flags.");
        } else {
            gui.getViewer().repaint();
            message.setText("Flags applied. Use QuPath’s Save command to keep them.");
        }
        refresh();
    }

    private boolean confirm(String heading, String details, String action, String cancel) {
        var accept = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
        var stay = new ButtonType(cancel, ButtonBar.ButtonData.CANCEL_CLOSE);
        var alert = new Alert(Alert.AlertType.CONFIRMATION, details, stay, accept);
        alert.initOwner(stage);
        alert.setTitle("Advanced TMA");
        alert.setHeaderText(heading);
        ((Button) alert.getDialogPane().lookupButton(accept)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(stay)).setDefaultButton(true);
        return alert.showAndWait().orElse(stay) == accept;
    }
}
