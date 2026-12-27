package com.earthtoernie.nas.gui.view;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.nas.gui.controller.BaseController;
import com.earthtoernie.nas.gui.controller.MainWindowController;
import com.earthtoernie.nas.gui.controller.SecretsWindowController;
import com.earthtoernie.nas.gui.runner.ScriptRunnerWindow;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.util.function.BiConsumer;

public class ViewFactory {
    private static final Logger log = LoggerFactory.getLogger(ViewFactory.class);

    private final NasManagerService nasManagerService;
    private final Stage primaryStage;

    private Stage secretsStage;
    private SecretsWindowController secretsController;
    private final QuickTipsWindow quickTipsWindow = new QuickTipsWindow();
    private final ScriptRunnerWindow scriptRunnerWindow;

    public ViewFactory(NasManagerService nasManagerService, Stage primaryStage) {
        this.nasManagerService = nasManagerService;
        this.primaryStage = primaryStage;
        this.scriptRunnerWindow = new ScriptRunnerWindow(nasManagerService);
    }

    public ScriptRunnerWindow getScriptRunnerWindow() {
        return scriptRunnerWindow;
    }

    public Stage getPrimaryStage() {
        return primaryStage;
    }

    public void showMainWindow() {
        MainWindowController controller = new MainWindowController(nasManagerService, this, "MainWindow.fxml");
        initializePrimaryStage(controller, "HPE iLO NAS Manager");
    }

    public void showSecretsWindow(
            int initialTabIndex,
            NasConfig currentConfig,
            NasCredentials currentCredentials,
            BiConsumer<NasConfig, NasCredentials> onApplied
    ) {
        if (secretsStage != null && secretsController != null) {
            secretsController.refreshWithState(currentConfig, currentCredentials);
            secretsController.selectTab(initialTabIndex);
            if (!secretsStage.isShowing()) {
                secretsStage.show();
            }
            secretsStage.toFront();
            secretsStage.requestFocus();
            return;
        }

        SecretsWindowController controller = new SecretsWindowController(
                nasManagerService,
                this,
                "SecretsWindow.fxml",
                currentConfig,
                currentCredentials,
                onApplied
        );
        Parent root = loadRoot(controller);
        Scene scene = createStyledScene(root, 900, 790);

        Stage dialogStage = new Stage();
        dialogStage.setTitle("Connection & Secrets — HPE iLO NAS Manager");
        dialogStage.initOwner(primaryStage);
        dialogStage.initModality(Modality.NONE);
        dialogStage.setMinWidth(760);
        dialogStage.setMinHeight(620);
        dialogStage.setScene(scene);

        controller.setStage(dialogStage);
        controller.selectTab(initialTabIndex);

        dialogStage.setOnHidden(e -> {
            controller.shutdown();
            this.secretsStage = null;
            this.secretsController = null;
        });

        this.secretsStage = dialogStage;
        this.secretsController = controller;
        dialogStage.show();
    }

    public void showQuickTipsWindow(NasConfig currentConfig, NasCredentials currentCredentials) {
        quickTipsWindow.show(primaryStage, currentConfig, currentCredentials);
    }

    public void showScriptRunnerWindow(
            int initialTabIndex,
            NasConfig currentConfig,
            NasCredentials currentCredentials,
            String fallbackHost
    ) {
        scriptRunnerWindow.show(primaryStage, initialTabIndex, currentConfig, currentCredentials, fallbackHost);
    }

    private void initializePrimaryStage(BaseController controller, String title) {
        Parent root = loadRoot(controller);
        Scene scene = createStyledScene(root, 1280, 840);

        primaryStage.setTitle(title);
        primaryStage.setMinWidth(1060);
        primaryStage.setMinHeight(660);
        primaryStage.setScene(scene);
        primaryStage.setOnCloseRequest(event -> {
            quickTipsWindow.closeIfOpen();
            scriptRunnerWindow.shutdown();
            if (secretsStage != null) {
                secretsStage.close();
            }
            if (controller instanceof MainWindowController mainCtrl) {
                mainCtrl.shutdown();
            }
        });
        primaryStage.show();
    }

    private Parent loadRoot(BaseController controller) {
        URL fxmlUrl = ViewFactory.class.getResource("/fxml/" + controller.getFxmlName());
        if (fxmlUrl == null) {
            throw new IllegalStateException("Missing FXML resource: /fxml/" + controller.getFxmlName());
        }
        try {
            FXMLLoader loader = new FXMLLoader(fxmlUrl);
            loader.setController(controller);
            return loader.load();
        } catch (IOException e) {
            log.error("Failed to load FXML {}", controller.getFxmlName(), e);
            throw new IllegalStateException("Failed to load UI: " + e.getMessage(), e);
        }
    }

    private static Scene createStyledScene(Parent root, double width, double height) {
        Scene scene = ToastManager.createSceneWithToasts(root, width, height);
        URL cssUrl = ViewFactory.class.getResource("/css/nas-manager.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }
        return scene;
    }
}
