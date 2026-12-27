package com.earthtoernie.nas.gui;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.nas.gui.view.ViewFactory;
import javafx.application.Application;
import javafx.stage.Stage;

public class Launcher extends Application {

    private NasManagerService nasManagerService;

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        this.nasManagerService = new NasManagerService();
        ViewFactory viewFactory = new ViewFactory(nasManagerService, primaryStage);
        viewFactory.showMainWindow();
    }

    @Override
    public void stop() {
        if (nasManagerService != null) {
            nasManagerService.close();
        }
    }
}
