package qupath.ext.advtma;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import qupath.lib.objects.PathObject;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Presentation order and selection are independent of grid order. */
final class CoreTable extends TableView<Review.Row> {
    final TableColumn<Review.Row, String> caseId;
    private QcResults qc;
    private final List<TableColumn<Review.Row, ?>> qcColumns;

    CoreTable(Consumer<Review.Row> jump) {
        setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        setStyle("-fx-fixed-cell-size: 2em;");
        setTableMenuButtonVisible(true);
        getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        column("Row", 54, r -> r.row + 1);
        column("Column", 72, r -> r.column + 1);
        column("Core name", 104, r -> r.core.getName());
        caseId = column("Case ID", 110, r -> r.core.getCaseID());
        caseId.setVisible(false);
        column("Current", 84, Review.Row::current);
        var proposed = column("Proposed", 98, Review.Row::proposal);
        proposed.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                boolean changed = !empty && value != null && !value.equals("—");
                setText(empty ? null : changed ? "→ " + value : value);
                setStyle(changed ? "-fx-font-weight: bold; -fx-border-color: transparent transparent transparent -fx-accent; -fx-border-width: 0 0 0 3;" : "");
            }
        });
        column("X (px)", 74, Review.Row::x);
        column("Y (px)", 74, Review.Row::y);
        qcColumns = List.of(
                column("Tissue %", 88, r -> qc == null ? null : qc.tissue(r).coverage()),
                column("Offset %", 88, r -> qc == null ? null : qc.tissue(r).offset()),
                column("QC reason", 200, r -> qc == null ? null :
                        (qc.dismissed(r) ? "Dismissed · " : "") + qc.decision(r).reasons()));
        qcColumns.forEach(c -> c.setVisible(false));
        setRowFactory(t -> {
            var row = new TableRow<Review.Row>();
            row.setOnMouseClicked(e -> {
                if (!row.isEmpty() && e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2)
                    jump.accept(row.getItem());
            });
            return row;
        });
        addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && getEditingCell() == null) {
                jump.accept(getSelectionModel().getSelectedItem());
                e.consume();
            }
        });
    }

    private <T> TableColumn<Review.Row, T> column(String title, double width, Function<Review.Row, T> read) {
        var column = new TableColumn<Review.Row, T>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(read.apply(cell.getValue())));
        column.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(T value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? null : display(value));
            }
        });
        getColumns().add(column);
        return column;
    }

    static String display(Object value) {
        if (value == null || value.toString().isBlank()) return "—";
        if (value instanceof Double d)
            return Double.isFinite(d) ? String.format(Locale.ROOT, "%.1f", d) : "—";
        return value.toString();
    }

    void showRows(List<Review.Row> rows, QcResults results) {
        boolean toggle = (qc == null) != (results == null);
        qc = results;
        if (toggle) {
            if (qc == null) getSortOrder().removeAll(qcColumns);
            // Release Phase 1's stretched columns before showing the additional headings.
            if (qc != null) setColumnResizePolicy(UNCONSTRAINED_RESIZE_POLICY);
            qcColumns.forEach(c -> c.setVisible(qc != null));
            if (qc == null) setColumnResizePolicy(CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            else for (var c : getVisibleLeafColumns()) resizeColumn(c, c.getPrefWidth() - c.getWidth());
        }
        var selection = getSelectionModel();
        var previous = Set.copyOf(selection.getSelectedItems());
        selection.clearSelection();
        getItems().setAll(rows);
        sort();
        refresh();
        if (!previous.isEmpty()) {
            for (int i = 0; i < getItems().size(); i++)
                if (previous.contains(getItems().get(i))) selection.select(i);
        }
    }

    void reveal(PathObject core) {
        for (int i = 0; i < getItems().size(); i++) {
            if (getItems().get(i).core == core) {
                getSelectionModel().clearAndSelect(i);
                // Details may have changed the viewport height since the previous pulse.
                getScene().getRoot().layout();
                scrollTo(i);
                return;
            }
        }
    }
}
