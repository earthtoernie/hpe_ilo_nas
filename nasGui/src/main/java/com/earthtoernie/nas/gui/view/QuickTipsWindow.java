package com.earthtoernie.nas.gui.view;

import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.secrets.NasCredentials;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.net.URL;

/**
 * Compact cheat-sheet window showing copyable SSH commands for the NAS OS and HPE iLO 5 VSP,
 * plus common HPE iLO 5 Redfish REST {@code curl} commands populated with the user's configured hosts.
 */
public final class QuickTipsWindow {

    private Stage stage;
    private VBox contentBox;
    private Label copiedStatusLabel;

    public void show(Stage owner, NasConfig config, NasCredentials credentials) {
        if (stage == null) {
            BorderPane root = new BorderPane();

            HBox header = new HBox(10);
            header.getStyleClass().add("vault-header-bar");
            header.setAlignment(Pos.CENTER_LEFT);
            VBox titles = new VBox(2);
            Label title = new Label("Quick SSH, VSP & Redfish REST Tips");
            title.getStyleClass().add("vault-window-title");
            Label sub = new Label("Click Copy on any command to copy it to your Ubuntu clipboard.");
            sub.getStyleClass().add("card-subtitle");
            titles.getChildren().addAll(title, sub);
            header.getChildren().add(titles);
            root.setTop(header);

            contentBox = new VBox(10);
            contentBox.setPadding(new Insets(12, 16, 14, 16));
            ScrollPane scroll = new ScrollPane(contentBox);
            scroll.setFitToWidth(true);
            root.setCenter(scroll);

            HBox footer = new HBox(10);
            footer.getStyleClass().add("vault-footer-bar");
            footer.setAlignment(Pos.CENTER_LEFT);
            copiedStatusLabel = new Label("Ready");
            copiedStatusLabel.getStyleClass().add("hint-label");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            Button closeBtn = new Button("Close");
            closeBtn.getStyleClass().add("primary-action-button");
            closeBtn.setOnAction(e -> stage.close());
            footer.getChildren().addAll(copiedStatusLabel, spacer, closeBtn);
            root.setBottom(footer);

            Scene scene = new Scene(root, 720, 560);
            URL cssUrl = ViewFactory.class.getResource("/css/nas-manager.css");
            if (cssUrl != null) {
                scene.getStylesheets().add(cssUrl.toExternalForm());
            }

            stage = new Stage();
            stage.setTitle("Quick CLI & Redfish REST Tips");
            stage.initOwner(owner);
            stage.initModality(Modality.NONE);
            stage.setMinWidth(560);
            stage.setMinHeight(420);
            stage.setScene(scene);
        }

        populate(config, credentials);
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        stage.requestFocus();
    }

    public void closeIfOpen() {
        if (stage != null) {
            stage.close();
        }
    }

    private void populate(NasConfig cfg, NasCredentials creds) {
        contentBox.getChildren().clear();

        IloTarget iloTarget = creds.target().isEmpty() ? cfg.target() : creds.target();
        String iloSshHost = iloTarget.isEmpty() ? "ilo.localdomain" : iloTarget.sshHost();
        String iloBaseUrl = iloTarget.isEmpty() ? "https://ilo.localdomain" : iloTarget.redfishBaseUrl();
        String iloUser = !creds.iloUsername().isBlank() ? creds.iloUsername()
                : (cfg.iloUsername().isBlank() ? "Administrator" : cfg.iloUsername());
        String nasHost = creds.effectiveNasHost(cfg, "");
        if (nasHost.isBlank()) {
            nasHost = "nas.localdomain";
        }
        String nasUser = creds.effectiveNasUsername(cfg);
        String iloPortFlag = cfg.sshPort() != 22 ? " -p " + cfg.sshPort() : "";
        String nasPortFlag = cfg.nasOsSshPort() != 22 ? " -p " + cfg.nasOsSshPort() : "";

        // 1. NAS Host SSH
        VBox nasCard = createCard("1. SSH to Booted NAS Linux Host (Post-Boot)");
        addTipRow(nasCard, "SSH as NAS Administrator",
                "ssh" + nasPortFlag + " " + nasUser + "@" + nasHost);
        addTipRow(nasCard, "Verify Dual Display + Serial Consoles on NAS",
                "cat /sys/class/tty/console/active && cat /proc/cmdline");

        // 2. HPE iLO 5 SSH & VSP
        VBox iloSshCard = createCard("2. SSH to HPE iLO 5 & Virtual Serial Port (Pre-Boot LUKS)");
        addTipRow(iloSshCard, "SSH to HPE iLO 5 (Password Auth)",
                "ssh" + iloPortFlag + " " + iloUser + "@" + iloSshHost);
        addTipRow(iloSshCard, "SSH to HPE iLO 5 (2048-bit RSA Key Auth)",
                "ssh -o PubkeyAcceptedAlgorithms=+ssh-rsa -o HostKeyAlgorithms=+ssh-rsa"
                        + iloPortFlag + " " + iloUser + "@" + iloSshHost);
        Label vspNote = new Label("Inside </>hpiLO-> CLI:  'vsp' = attach serial COM1  |  'Esc (' = detach VSP  |  "
                + "'vsp log' (then 'D', 'Ctrl-Q') = dump VSP buffer  |  'stop /system1/oemHPE_vsp1' = free stuck VSP lock");
        vspNote.getStyleClass().add("hint-label");
        vspNote.setWrapText(true);
        iloSshCard.getChildren().add(vspNote);

        // 3. HPE iLO 5 Redfish REST API
        VBox redfishCard = createCard("3. HPE iLO 5 Redfish REST Commands (curl)");
        addTipRow(redfishCard, "Probe Redfish Root (No Auth)",
                "curl -sk " + iloBaseUrl + "/redfish/v1/ | jq .");
        addTipRow(redfishCard, "Check Server Power, BIOS POST State & Health",
                "curl -sk -u " + iloUser + " " + iloBaseUrl + "/redfish/v1/Systems/1/ | "
                        + "jq '{PowerState, PostState: .Oem.Hpe.PostState, Health: .Status.HealthRollup}'");
        addTipRow(redfishCard, "Check Live Power Draw (Watts)",
                "curl -sk -u " + iloUser + " " + iloBaseUrl + "/redfish/v1/Chassis/1/Power/ | "
                        + "jq '.PowerControl[0].PowerConsumedWatts'");
        addTipRow(redfishCard, "Power On Server via Redfish REST",
                "curl -sk -u " + iloUser + " -X POST " + iloBaseUrl
                        + "/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ "
                        + "-H 'Content-Type: application/json' -d '{\"ResetType\":\"On\"}'");
        addTipRow(redfishCard, "Graceful Shutdown Whole System via Redfish REST",
                "curl -sk -u " + iloUser + " -X POST " + iloBaseUrl
                        + "/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ "
                        + "-H 'Content-Type: application/json' -d '{\"ResetType\":\"GracefulShutdown\"}'");

        contentBox.getChildren().addAll(nasCard, iloSshCard, redfishCard);
    }

    private static VBox createCard(String heading) {
        VBox card = new VBox(7);
        card.getStyleClass().add("secret-group-card");
        Label lbl = new Label(heading);
        lbl.getStyleClass().add("secret-group-title");
        card.getChildren().add(lbl);
        return card;
    }

    private void addTipRow(VBox parent, String caption, String command) {
        VBox box = new VBox(2);
        Label lbl = new Label(caption);
        lbl.getStyleClass().add("card-title");

        TextField cmdField = new TextField(command);
        cmdField.setEditable(false);
        cmdField.getStyleClass().add("quick-cmd-field");
        HBox.setHgrow(cmdField, Priority.ALWAYS);

        Button copyBtn = new Button("Copy");
        copyBtn.getStyleClass().add("secondary-action-button");
        copyBtn.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(command);
            Clipboard.getSystemClipboard().setContent(cc);
            copiedStatusLabel.setText("Copied: " + caption);
        });

        HBox row = new HBox(6, cmdField, copyBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        box.getChildren().addAll(lbl, row);
        parent.getChildren().add(box);
    }
}
