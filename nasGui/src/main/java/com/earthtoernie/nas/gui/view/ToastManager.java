package com.earthtoernie.nas.gui.view;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Non-blocking, Wayland/X11-safe in-window Toast notification overlay anchored at bottom-right.
 */
public final class ToastManager {

    public static final String SCENE_KEY = "nas.toastManager";
    private static final int MAX_VISIBLE_TOASTS = 4;

    public enum Variant {
        UNLOCK_SUCCESS("UNLOCKED", "toast-unlock", Duration.seconds(5.5)),
        LOCK_SUCCESS("LOCKED", "toast-lock", Duration.seconds(5.5)),
        SYNC_SUCCESS("SYNCED", "toast-sync", Duration.seconds(6.0)),
        INFO("STATUS", "toast-info", Duration.seconds(5.0)),
        ERROR("FAILED", "toast-error", Duration.seconds(8.5));

        private final String tagText;
        private final String styleClass;
        private final Duration autoDismiss;

        Variant(String tagText, String styleClass, Duration autoDismiss) {
            this.tagText = tagText;
            this.styleClass = styleClass;
            this.autoDismiss = autoDismiss;
        }
    }

    private final VBox toastColumn;

    private ToastManager(VBox toastColumn) {
        this.toastColumn = toastColumn;
    }

    /**
     * Wraps a window content root in a {@link StackPane} containing the bottom-right toast layer.
     */
    public static StackPane wrapWithToastLayer(Parent contentRoot, Scene targetSceneOut) {
        StackPane wrapper = new StackPane();
        VBox column = new VBox(10.0);
        column.setAlignment(Pos.BOTTOM_RIGHT);
        column.setPadding(new Insets(16, 20, 20, 16));
        column.setPickOnBounds(false);
        column.setMaxWidth(420);
        column.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane.setAlignment(column, Pos.BOTTOM_RIGHT);

        wrapper.getChildren().addAll(contentRoot, column);
        return wrapper;
    }

    public static Scene createSceneWithToasts(Parent contentRoot, double width, double height) {
        VBox column = new VBox(10.0);
        column.setAlignment(Pos.BOTTOM_RIGHT);
        column.setPadding(new Insets(16, 20, 20, 16));
        column.setPickOnBounds(false);
        column.setMaxWidth(430);
        column.setMaxHeight(Region.USE_PREF_SIZE);
        StackPane.setAlignment(column, Pos.BOTTOM_RIGHT);

        StackPane wrapper = new StackPane(contentRoot, column);
        Scene scene = new Scene(wrapper, width, height);
        scene.getProperties().put(SCENE_KEY, new ToastManager(column));
        return scene;
    }

    public static void show(Stage stage, Variant variant, String title, String detail) {
        show(stage, variant, title, detail, null);
    }

    public static void show(Stage stage, Variant variant, String title, String detail, Integer statusCode) {
        if (stage == null) {
            return;
        }
        Runnable task = () -> {
            Scene scene = stage.getScene();
            if (scene == null || !stage.isShowing()) {
                return;
            }
            Object mgr = scene.getProperties().get(SCENE_KEY);
            if (mgr instanceof ToastManager tm) {
                tm.pushToast(variant, title, detail, statusCode);
            }
        };
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    private void pushToast(Variant variant, String title, String detail, Integer statusCode) {
        while (toastColumn.getChildren().size() >= MAX_VISIBLE_TOASTS) {
            toastColumn.getChildren().removeFirst();
        }

        VBox card = new VBox(5.0);
        card.getStyleClass().addAll("toast-card", variant.styleClass);
        card.setMaxWidth(410);

        String badgeLabel = statusCode != null
                ? variant.tagText + " · CODE " + statusCode
                : variant.tagText;
        Label tagPill = new Label(badgeLabel);
        tagPill.getStyleClass().add("toast-badge");

        Label titleLbl = new Label(title);
        titleLbl.getStyleClass().add("toast-title");
        titleLbl.setWrapText(true);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button closeBtn = new Button("×");
        closeBtn.getStyleClass().add("toast-close-btn");

        HBox topRow = new HBox(8.0, tagPill, spacer, closeBtn);
        topRow.setAlignment(Pos.CENTER_LEFT);

        card.getChildren().addAll(topRow, titleLbl);

        if (detail != null && !detail.isBlank()) {
            Label detailLbl = new Label(detail);
            detailLbl.getStyleClass().add("toast-detail");
            detailLbl.setWrapText(true);
            card.getChildren().add(detailLbl);
        }

        card.setOpacity(0.0);
        card.setTranslateY(18.0);
        toastColumn.getChildren().add(card);

        FadeTransition fadeIn = new FadeTransition(Duration.millis(190), card);
        fadeIn.setFromValue(0.0);
        fadeIn.setToValue(1.0);

        TranslateTransition slideIn = new TranslateTransition(Duration.millis(190), card);
        slideIn.setFromY(18.0);
        slideIn.setToY(0.0);

        new ParallelTransition(fadeIn, slideIn).play();

        PauseTransition timer = new PauseTransition(variant.autoDismiss);
        Runnable dismiss = () -> {
            timer.stop();
            FadeTransition fadeOut = new FadeTransition(Duration.millis(220), card);
            fadeOut.setFromValue(card.getOpacity());
            fadeOut.setToValue(0.0);
            fadeOut.setOnFinished(ev -> toastColumn.getChildren().remove(card));
            fadeOut.play();
        };

        closeBtn.setOnAction(e -> dismiss.run());
        timer.setOnFinished(e -> dismiss.run());
        timer.play();
    }
}
