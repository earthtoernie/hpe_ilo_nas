package com.earthtoernie.nas.gui.view;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.nas.gui.controller.BaseController;
import com.earthtoernie.nas.gui.controller.MainWindowController;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;

public class ViewFactory {
    private static final Logger log = LoggerFactory.getLogger(ViewFactory.class);

    private final NasManagerService nasManagerService;
    private final Stage primaryStage;

    public ViewFactory(NasManagerService nasManagerService, Stage primaryStage) {
        this.nasManagerService = nasManagerService;
        this.primaryStage = primaryStage;
    }

    public Stage getPrimaryStage() {
        return primaryStage;
    }

    public void showMainWindow() {
        MainWindowController controller = new MainWindowController(nasManagerService, this, "MainWindow.fxml");
        initializePrimaryStage(controller, "HPE iLO NAS Manager");
    }

    private void initializePrimaryStage(BaseController controller, String title) {
        URL fxmlUrl = ViewFactory.class.getResource("/fxml/" + controller.getFxmlName());
        if (fxmlUrl == null) {
            throw new IllegalStateException("Missing FXML resource: /fxml/" + controller.getFxmlName());
        }
        try {
            FXMLLoader loader = new FXMLLoader(fxmlUrl);
            loader.setController(controller);
            Parent root = loader.load();

            Scene scene = new Scene(root, 1240, 820);
            URL cssUrl = ViewFactory.class.getResource("/css/nas-manager.css");
            if (cssUrl != null) {
                scene.getStylesheets().add(cssUrl.toExternalForm());
            }

            primaryStage.setTitle(title);
            primaryStage.setMinWidth(980);
            primaryStage.setMinHeight(680);
            primaryStage.setScene(scene);
            primaryStage.setOnCloseRequest(event -> {
                if (controller instanceof MainWindowController mainCtrl) {
                    mainCtrl.shutdown();
                }
            });
            primaryStage.show();
        } catch (IOException e) {
            log.error("Failed to load FXML {}", controller.getFxmlName(), e);
            throw new IllegalStateException("Failed to load UI: " + e.getMessage(), e);
        }
    }
}
