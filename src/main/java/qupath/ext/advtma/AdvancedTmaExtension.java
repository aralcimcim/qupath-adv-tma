package qupath.ext.advtma;

import javafx.scene.control.MenuItem;
import javafx.stage.Stage;
import qupath.lib.common.Version;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.gui.extensions.QuPathExtension;
import qupath.lib.gui.localization.QuPathResources;

/** Installs the Advanced TMA review panel in QuPath. */
public final class AdvancedTmaExtension implements QuPathExtension {
    private static final String MENU_ID = "qupath.ext.advtma.controlPanel";

    @Override public String getName() { return "Advanced TMA"; }
    @Override public String getDescription() { return "Inspect H&E tissue, review TMA grids and correct missing core flags."; }
    @Override public Version getQuPathVersion() { return Version.parse("0.7.0"); }

    @Override
    public void installExtension(QuPathGUI qupath) {
        var menu = qupath.getMenu(QuPathResources.getString("Menu.Extensions") + ">" + getName(), true);
        if (menu.getItems().stream().anyMatch(item -> MENU_ID.equals(item.getId()))) return;

        var actions = new QuPathActions(qupath);
        var item = new MenuItem("Control Panel");
        item.setId(MENU_ID);
        item.setOnAction(event -> {
            Stage stage = (Stage) item.getUserData();
            if (stage == null) {
                stage = new ControlPanel(actions).stage;
                item.setUserData(stage);
                stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> item.setUserData(null));
                stage.show();
            }
            stage.setIconified(false);
            stage.toFront();
            stage.requestFocus();
        });
        menu.getItems().add(item);
    }
}
