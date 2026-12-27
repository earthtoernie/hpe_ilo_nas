package com.earthtoernie.nas.gui.runner;

import com.earthtoernie.nas.gui.view.ToastManager;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.ConventionToken;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptDescriptionReport;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.ubuntu.ScriptHeaderParser;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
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
import javafx.util.StringConverter;

import java.net.URL;
import java.util.List;

/**
 * Dedicated Help &amp; Interactive "Describe" Decoder window for the Script Filename Convention
 * ({@code [NN_]<tokens>__<action>.sh}, e.g. {@code 20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh}).
 */
public class ScriptConventionsHelpWindow {

    private Stage stage;
    private TabPane tabPane;
    private ComboBox<RemoteScriptDescriptor> discoveredCombo;
    private TextField filenameInputField;
    private TextArea describeOutputArea;
    private List<RemoteScriptDescriptor> knownScripts = List.of();
    private RunnerProfileConfig currentProfile = RunnerProfileConfig.defaults();

    public void show(
            Stage owner,
            int initialTabIndex,
            List<RemoteScriptDescriptor> discoveredScripts,
            RemoteScriptDescriptor initialScript,
            RunnerProfileConfig profile
    ) {
        this.currentProfile = profile != null ? profile : RunnerProfileConfig.defaults();
        this.knownScripts = discoveredScripts != null ? List.copyOf(discoveredScripts) : List.of();
        if (stage == null) {
            buildStage(owner);
        }

        discoveredCombo.setItems(FXCollections.observableArrayList(this.knownScripts));

        if (initialScript != null) {
            discoveredCombo.getSelectionModel().select(initialScript);
            filenameInputField.setText(initialScript.fileName());
            updateDescribeOutput(initialScript.fileName(),
                    "# @name: " + initialScript.name() + "\n# @description: " + initialScript.description());
        } else if (filenameInputField.getText().isBlank()) {
            String sample = "20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh";
            filenameInputField.setText(sample);
            updateDescribeOutput(sample, null);
        } else {
            updateDescribeOutput(filenameInputField.getText(), null);
        }

        if (initialTabIndex >= 0 && initialTabIndex < tabPane.getTabs().size()) {
            tabPane.getSelectionModel().select(initialTabIndex);
        }

        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        stage.requestFocus();
    }

    private void buildStage(Stage owner) {
        tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        Tab conventionsTab = new Tab("1 · Filename Conventions & Status Codes", buildConventionsReferenceTab());
        Tab describeTab = new Tab("2 · Interactive Describe / Filename Decoder", buildInteractiveDescribeTab());
        tabPane.getTabs().addAll(conventionsTab, describeTab);

        BorderPane root = new BorderPane(tabPane);
        HBox bottomBar = new HBox(10.0);
        bottomBar.setAlignment(Pos.CENTER_RIGHT);
        bottomBar.setPadding(new Insets(8, 12, 10, 12));
        Label docHint = new Label("Full docs maintained in repo: docs/SCRIPT_CONVENTIONS.md & docs/DESKTOP_SMB_CLIENT.md");
        docHint.getStyleClass().add("hint-label");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        Button closeBtn = new Button("Close");
        closeBtn.getStyleClass().add("primary-action-button");
        closeBtn.setOnAction(e -> stage.close());
        bottomBar.getChildren().addAll(docHint, sp, closeBtn);
        root.setBottom(bottomBar);

        Scene scene = ToastManager.createSceneWithToasts(root, 900, 660);
        URL cssUrl = ScriptConventionsHelpWindow.class.getResource("/css/nas-manager.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        stage = new Stage();
        stage.setTitle("Script Conventions & Describe Decoder — HPE iLO NAS Manager");
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.NONE);
        stage.setMinWidth(760);
        stage.setMinHeight(520);
        stage.setScene(scene);
    }

    private ScrollPane buildConventionsReferenceTab() {
        VBox content = new VBox(12.0);
        content.setPadding(new Insets(14));

        VBox grammarCard = new VBox(6.0);
        grammarCard.getStyleClass().add("summary-card");
        Label gTitle = new Label("FILENAME CONVENTION GRAMMAR");
        gTitle.getStyleClass().add("section-header");
        Label gPattern = new Label("[NN_]<token1>[_<token2>...]__<action-slug>.sh");
        gPattern.getStyleClass().add("front-tip-code");
        gPattern.setStyle("-fx-font-size: 13px;");
        Label gExample = new Label("Example: 20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh\n"
                + "• Leading number (20) sets menu sort order; '__' separates capability tokens from the action slug.\n"
                + "• Single-underscore filenames (e.g. isadmin_hddkey1_hddsn1_hddsn2_hddkey2_unlock_both.sh) also parse automatically.\n"
                + "• Helper scripts starting with '_' (e.g. _lib_nas.sh) stay hidden from the menu.");
        gExample.getStyleClass().add("hint-label");
        gExample.setWrapText(true);
        grammarCard.getChildren().addAll(gTitle, gPattern, gExample);

        Label tokHeader = new Label("FILENAME CAPABILITY TOKENS");
        tokHeader.getStyleClass().add("section-header");

        TableView<ConventionToken> tokenTable = new TableView<>(
                FXCollections.observableArrayList(ConventionToken.values()));
        tokenTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tokenTable.setPrefHeight(245);

        TableColumn<ConventionToken, String> tokCol = new TableColumn<>("Token");
        tokCol.setMinWidth(95);
        tokCol.setMaxWidth(115);
        tokCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().token()));

        TableColumn<ConventionToken, String> catCol = new TableColumn<>("Role");
        catCol.setMinWidth(135);
        catCol.setMaxWidth(165);
        catCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().shortCategory()));

        TableColumn<ConventionToken, String> descCol = new TableColumn<>("Runner Behavior");
        descCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().explanation()));

        tokenTable.getColumns().add(tokCol);
        tokenTable.getColumns().add(catCol);
        tokenTable.getColumns().add(descCol);

        Label codeHeader = new Label("CONFIRMATION EXIT STATUS CODES & TOAST OUTCOMES");
        codeHeader.getStyleClass().add("section-header");

        List<ScriptExitCode> documentedCodes = List.of(
                ScriptExitCode.OK_UNLOCKED,
                ScriptExitCode.OK_ALREADY_UNLOCKED,
                ScriptExitCode.OK_LOCKED,
                ScriptExitCode.OK_ALREADY_LOCKED,
                ScriptExitCode.OK_SYNCED,
                ScriptExitCode.OK_GENERIC,
                ScriptExitCode.ERR_ENV_MISSING,
                ScriptExitCode.ERR_DEVICE_NOT_FOUND,
                ScriptExitCode.ERR_LUKS_UNLOCK_FAILED,
                ScriptExitCode.ERR_MOUNT_OR_BUSY,
                ScriptExitCode.ERR_PREREQ_NOT_MOUNTED,
                ScriptExitCode.ERR_SYNC_FAILED
        );
        TableView<ScriptExitCode> codeTable = new TableView<>(FXCollections.observableArrayList(documentedCodes));
        codeTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        codeTable.setPrefHeight(240);

        TableColumn<ScriptExitCode, String> numCol = new TableColumn<>("Code");
        numCol.setMinWidth(65);
        numCol.setMaxWidth(75);
        numCol.setCellValueFactory(c -> new SimpleStringProperty(Integer.toString(c.getValue().code())));

        TableColumn<ScriptExitCode, String> headCol = new TableColumn<>("Toast Headline");
        headCol.setMinWidth(195);
        headCol.setMaxWidth(225);
        headCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().headline()));

        TableColumn<ScriptExitCode, String> meaningCol = new TableColumn<>("Verified Post-Condition / Meaning");
        meaningCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().defaultDescription()));

        codeTable.getColumns().add(numCol);
        codeTable.getColumns().add(headCol);
        codeTable.getColumns().add(meaningCol);

        content.getChildren().addAll(grammarCard, tokHeader, tokenTable, codeHeader, codeTable);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private VBox buildInteractiveDescribeTab() {
        VBox pane = new VBox(10.0);
        pane.setPadding(new Insets(14));

        Label intro = new Label("Pick a discovered script or type any filename / token string (e.g. isadmin_hddkey1_hddsn1_hddsn2_hddkey2) to inspect everything the runner will inject and verify:");
        intro.getStyleClass().add("hint-label");
        intro.setWrapText(true);

        discoveredCombo = new ComboBox<>();
        discoveredCombo.setPromptText("Select a discovered script to describe...");
        discoveredCombo.setMaxWidth(Double.MAX_VALUE);
        discoveredCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(RemoteScriptDescriptor d) {
                return d == null ? "" : d.fileName() + "  —  " + d.name();
            }

            @Override
            public RemoteScriptDescriptor fromString(String s) {
                return null;
            }
        });
        discoveredCombo.setOnAction(e -> {
            RemoteScriptDescriptor sel = discoveredCombo.getValue();
            if (sel != null) {
                filenameInputField.setText(sel.fileName());
                updateDescribeOutput(sel.fileName(),
                        "# @name: " + sel.name() + "\n# @description: " + sel.description());
            }
        });

        HBox inputRow = new HBox(8.0);
        inputRow.setAlignment(Pos.CENTER_LEFT);
        Label fnLbl = new Label("Filename / Tokens:");
        filenameInputField = new TextField();
        filenameInputField.getStyleClass().add("quick-cmd-field");
        filenameInputField.setPromptText("e.g. 20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh");
        HBox.setHgrow(filenameInputField, Priority.ALWAYS);
        filenameInputField.textProperty().addListener((obs, oldV, newV) -> updateDescribeOutput(newV, null));

        Button sampleBtn = new Button("Load Sample");
        sampleBtn.getStyleClass().add("secondary-action-button");
        sampleBtn.setOnAction(e -> filenameInputField.setText("20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh"));

        Button desktopSampleBtn = new Button("Desktop Sample");
        desktopSampleBtn.getStyleClass().add("secondary-action-button");
        desktopSampleBtn.setOnAction(e -> filenameInputField.setText("60_local_smbuser__mount-smb-stuff.sh"));

        Button copyBtn = new Button("Copy Description");
        copyBtn.getStyleClass().add("secondary-action-button");
        copyBtn.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(describeOutputArea.getText());
            Clipboard.getSystemClipboard().setContent(cc);
            ToastManager.show(stage, ToastManager.Variant.INFO, "Copied Breakdown", "Copied Describe output to clipboard.");
        });

        inputRow.getChildren().addAll(fnLbl, filenameInputField, sampleBtn, desktopSampleBtn, copyBtn);

        describeOutputArea = new TextArea();
        describeOutputArea.setEditable(false);
        describeOutputArea.setWrapText(true);
        describeOutputArea.getStyleClass().add("console-area");
        VBox.setVgrow(describeOutputArea, Priority.ALWAYS);

        pane.getChildren().addAll(intro, discoveredCombo, inputRow, describeOutputArea);
        return pane;
    }

    private void updateDescribeOutput(String rawFileName, String optionalHeader) {
        if (describeOutputArea == null) {
            return;
        }
        String effectiveHeader = optionalHeader;
        if (effectiveHeader == null && rawFileName != null) {
            String trimmed = rawFileName.trim();
            for (RemoteScriptDescriptor d : knownScripts) {
                if (d.fileName().equalsIgnoreCase(trimmed)) {
                    effectiveHeader = "# @name: " + d.name() + "\n# @description: " + d.description();
                    break;
                }
            }
        }
        ScriptDescriptionReport report = ScriptHeaderParser.describeFilename(
                rawFileName, effectiveHeader, currentProfile);
        describeOutputArea.setText(report.formatFullExplanation());
    }

    public void closeIfOpen() {
        if (stage != null) {
            stage.close();
        }
    }
}
