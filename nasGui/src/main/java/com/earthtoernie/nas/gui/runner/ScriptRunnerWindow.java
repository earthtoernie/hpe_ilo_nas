package com.earthtoernie.nas.gui.runner;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.nas.gui.view.ToastManager;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.config.RunnerProfileStore;
import com.earthtoernie.nas.runner.model.DriveLockStatus;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.RunnerSecrets;
import com.earthtoernie.nas.runner.model.ScriptCategory;
import com.earthtoernie.nas.runner.model.ScriptExecutionResult;
import com.earthtoernie.nas.runner.model.ScriptExitCode;
import com.earthtoernie.nas.runner.spi.NasScriptBackend;
import com.earthtoernie.nas.runner.spi.NasScriptBackendRegistry;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Dedicated, system-specific NAS Custom Script Runner window kept decoupled from core iLO/VSP
 * controllers and powered by {@link NasScriptBackend}.
 */
public class ScriptRunnerWindow {
    private static final Logger log = LoggerFactory.getLogger(ScriptRunnerWindow.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final NasManagerService nasManagerService;
    private final RunnerProfileStore profileStore = new RunnerProfileStore();
    private final NasScriptBackendRegistry backendRegistry = new NasScriptBackendRegistry();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nas-script-runner-worker");
        t.setDaemon(true);
        return t;
    });

    private final ObservableList<RemoteScriptDescriptor> discoveredScripts = FXCollections.observableArrayList();
    private final ScriptConventionsHelpWindow conventionsHelpWindow = new ScriptConventionsHelpWindow();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    private Stage stage;
    private Stage ownerStage;
    private NasConfig currentConfig = NasConfig.defaults();
    private NasCredentials currentCredentials = NasCredentials.empty();
    private String fallbackHostName = "nas.localdomain";
    private RunnerProfileConfig currentProfile;
    private Consumer<List<RemoteScriptDescriptor>> onScriptsUpdatedCallback;

    // UI controls
    private Label targetHostLabel;
    private Label dataDriveBadge;
    private Label dataDriveDetailLabel;
    private Label backupDriveBadge;
    private Label backupDriveDetailLabel;
    private ListView<RemoteScriptDescriptor> scriptListView;
    private TextArea outputArea;
    private Label executionBadgeLabel;
    private Label executionSummaryLabel;
    private ProgressIndicator runningSpinner;
    private Button runSelectedButton;
    private Button refreshButton;
    private Button deployButton;
    private Button cancelButton;
    private CheckBox confirmPromptsCheckBox;

    // Env editor controls
    private TextField scriptDirField;
    private TextField dataDriveField;
    private TextField dataMapperField;
    private TextField dataMountField;
    private TextField backupDriveField;
    private TextField backupMapperField;
    private TextField backupMountField;
    private TextField sambaUserField;

    public ScriptRunnerWindow(NasManagerService nasManagerService) {
        this.nasManagerService = nasManagerService;
        this.currentProfile = profileStore.load();
    }

    public void setOnScriptsUpdatedCallback(Consumer<List<RemoteScriptDescriptor>> callback) {
        this.onScriptsUpdatedCallback = callback;
    }

    public ObservableList<RemoteScriptDescriptor> getDiscoveredScripts() {
        return discoveredScripts;
    }

    public void showConventionsHelp(Stage activeOwner, int tabIndex, RemoteScriptDescriptor scriptToDescribe) {
        this.ownerStage = activeOwner;
        currentProfile = readProfileFromFields();
        Stage parent = (stage != null && stage.isShowing()) ? stage : activeOwner;
        conventionsHelpWindow.show(parent, tabIndex, List.copyOf(discoveredScripts), scriptToDescribe, currentProfile);
    }

    public void updateConnectionState(NasConfig config, NasCredentials credentials, String fallbackHost) {
        this.currentConfig = config != null ? config : NasConfig.defaults();
        this.currentCredentials = credentials != null ? credentials : NasCredentials.empty();
        this.fallbackHostName = (fallbackHost == null || fallbackHost.isBlank()) ? "nas.localdomain" : fallbackHost;
        if (targetHostLabel != null) {
            Platform.runLater(this::refreshHeaderTargetLabel);
        }
    }

    public void show(Stage owner, NasConfig config, NasCredentials credentials, String fallbackHost) {
        this.ownerStage = owner;
        updateConnectionState(config, credentials, fallbackHost);

        if (stage == null) {
            buildStage(owner);
        }
        refreshHeaderTargetLabel();
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        stage.requestFocus();

        refreshScriptsAndDrivesAsync(false);
    }

    /**
     * Allows running a discovered script directly from the main window's {@code Scripts} menu bar
     * (emitting Toast feedback on the main window as well).
     */
    public void triggerScriptExecution(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost,
            RemoteScriptDescriptor script
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        executeScriptWithConfirmation(script);
    }

    public void refreshScriptsInBackground(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        refreshScriptsAndDrivesAsync(true);
    }

    private void buildStage(Stage owner) {
        BorderPane root = new BorderPane();
        root.setPadding(new Insets(12));

        // 1. Top Header + Live Dual-Drive Status Strip
        VBox topSection = new VBox(10.0);
        topSection.setPadding(new Insets(0, 0, 10, 0));

        HBox titleBar = new HBox(10.0);
        titleBar.setAlignment(Pos.CENTER_LEFT);

        Label titleLabel = new Label("NAS Custom Script Runner");
        titleLabel.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #f8fafc;");

        targetHostLabel = new Label();
        targetHostLabel.getStyleClass().add("pill-active");

        ComboBox<NasScriptBackend> backendCombo = new ComboBox<>(
                FXCollections.observableArrayList(backendRegistry.allBackends()));
        backendCombo.setConverter(new StringConverter<>() {
            @Override public String toString(NasScriptBackend b) { return b == null ? "" : b.displayName(); }
            @Override public NasScriptBackend fromString(String s) { return null; }
        });
        backendCombo.getSelectionModel().select(activeBackend());
        backendCombo.setOnAction(e -> {
            NasScriptBackend sel = backendCombo.getValue();
            if (sel != null) {
                currentProfile = new RunnerProfileConfig(
                        sel.backendId(),
                        currentProfile.remoteScriptDir(),
                        currentProfile.dataDriveDevice(),
                        currentProfile.dataDriveMapper(),
                        currentProfile.dataDriveMount(),
                        currentProfile.backupDriveDevice(),
                        currentProfile.backupDriveMapper(),
                        currentProfile.backupDriveMount(),
                        currentProfile.sambaUser()
                );
                saveProfileQuietly();
                refreshScriptsAndDrivesAsync(false);
            }
        });

        Region topSpacer = new Region();
        HBox.setHgrow(topSpacer, Priority.ALWAYS);

        confirmPromptsCheckBox = new CheckBox("Confirm Sync/Unmount");
        confirmPromptsCheckBox.setSelected(true);

        refreshButton = new Button("↻ Refresh");
        refreshButton.getStyleClass().add("secondary-action-button");
        refreshButton.setOnAction(e -> refreshScriptsAndDrivesAsync(false));

        deployButton = new Button("Deploy Scripts to Host");
        deployButton.getStyleClass().add("secondary-action-button");
        deployButton.setOnAction(e -> deployBundledScriptsAsync());

        Button conventionsBtn = new Button("? Conventions");
        conventionsBtn.getStyleClass().add("secondary-action-button");
        conventionsBtn.setOnAction(e -> showConventionsHelp(ownerStage, 0, null));

        cancelButton = new Button("Cancel");
        cancelButton.getStyleClass().add("danger-action-button");
        cancelButton.setDisable(true);
        cancelButton.setOnAction(e -> cancelRequested.set(true));

        titleBar.getChildren().addAll(
                titleLabel, targetHostLabel, backendCombo, topSpacer,
                confirmPromptsCheckBox, refreshButton, deployButton, conventionsBtn, cancelButton
        );

        // Dual Drive Live Status Cards
        HBox driveCardsRow = new HBox(10.0);
        dataDriveBadge = new Label("CHECKING");
        dataDriveBadge.getStyleClass().add("pill-neutral");
        dataDriveDetailLabel = new Label("nasdrive → /mnt/nasdrive");
        dataDriveDetailLabel.getStyleClass().add("hint-label");
        VBox dataCard = createDriveStatusCard("PRIMARY NAS DRIVE (NAS_DATA_DRIVE)", dataDriveBadge, dataDriveDetailLabel);
        HBox.setHgrow(dataCard, Priority.ALWAYS);

        backupDriveBadge = new Label("CHECKING");
        backupDriveBadge.getStyleClass().add("pill-neutral");
        backupDriveDetailLabel = new Label("backupdrive → /mnt/backupdrive");
        backupDriveDetailLabel.getStyleClass().add("hint-label");
        VBox backupCard = createDriveStatusCard("BACKUP NAS DRIVE (NAS_BACKUP_DRIVE)", backupDriveBadge, backupDriveDetailLabel);
        HBox.setHgrow(backupCard, Priority.ALWAYS);

        driveCardsRow.getChildren().addAll(dataCard, backupCard);
        topSection.getChildren().addAll(titleBar, driveCardsRow);
        root.setTop(topSection);

        // 2. Center SplitPane: Double-Click Script Menu (Left) + Live Output Console (Right)
        SplitPane centerSplit = new SplitPane();
        centerSplit.setOrientation(Orientation.HORIZONTAL);
        centerSplit.setDividerPositions(0.46);

        VBox leftPane = new VBox(8.0);
        leftPane.setPadding(new Insets(4, 6, 4, 0));
        HBox listHeader = new HBox(8.0);
        listHeader.setAlignment(Pos.CENTER_LEFT);
        Label listTitle = new Label("HOST SCRIPTS — DOUBLE-CLICK TO RUN");
        listTitle.getStyleClass().add("section-header");
        Region listSpacer = new Region();
        HBox.setHgrow(listSpacer, Priority.ALWAYS);
        Button describeSelectedBtn = new Button("Describe");
        describeSelectedBtn.getStyleClass().add("secondary-action-button");
        describeSelectedBtn.setOnAction(e -> {
            RemoteScriptDescriptor sel = scriptListView.getSelectionModel().getSelectedItem();
            showConventionsHelp(ownerStage, 1, sel);
        });
        runSelectedButton = new Button("▶ Run Selected");
        runSelectedButton.getStyleClass().add("primary-action-button");
        runSelectedButton.setOnAction(e -> {
            RemoteScriptDescriptor sel = scriptListView.getSelectionModel().getSelectedItem();
            if (sel != null) {
                executeScriptWithConfirmation(sel);
            }
        });
        listHeader.getChildren().addAll(listTitle, listSpacer, describeSelectedBtn, runSelectedButton);

        scriptListView = new ListView<>(discoveredScripts);
        scriptListView.getStyleClass().add("script-list-view");
        scriptListView.setPlaceholder(new Label("No @NAS-SCRIPT-META scripts found in "
                + currentProfile.remoteScriptDir() + ".\nClick 'Deploy Scripts to Host' above to install universal scripts."));
        scriptListView.setCellFactory(lv -> new ScriptDescriptorCell());
        scriptListView.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                RemoteScriptDescriptor sel = scriptListView.getSelectionModel().getSelectedItem();
                if (sel != null) {
                    executeScriptWithConfirmation(sel);
                }
            }
        });
        scriptListView.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                RemoteScriptDescriptor sel = scriptListView.getSelectionModel().getSelectedItem();
                if (sel != null) {
                    executeScriptWithConfirmation(sel);
                }
            }
        });
        VBox.setVgrow(scriptListView, Priority.ALWAYS);
        leftPane.getChildren().addAll(listHeader, scriptListView);

        VBox rightPane = new VBox(8.0);
        rightPane.setPadding(new Insets(4, 0, 4, 6));
        HBox consoleHeader = new HBox(8.0);
        consoleHeader.setAlignment(Pos.CENTER_LEFT);
        consoleHeader.getStyleClass().add("terminal-header-bar");

        runningSpinner = new ProgressIndicator();
        runningSpinner.setPrefSize(16, 16);
        runningSpinner.setVisible(false);
        runningSpinner.setManaged(false);

        executionBadgeLabel = new Label("IDLE");
        executionBadgeLabel.getStyleClass().add("pill-neutral");

        executionSummaryLabel = new Label("Double-click any script on the left to execute as administrator.");
        executionSummaryLabel.getStyleClass().add("hint-label");
        HBox.setHgrow(executionSummaryLabel, Priority.ALWAYS);

        Region outSpacer = new Region();
        HBox.setHgrow(outSpacer, Priority.ALWAYS);

        Button clearBtn = new Button("Clear");
        clearBtn.getStyleClass().add("secondary-action-button");
        clearBtn.setOnAction(e -> outputArea.clear());

        consoleHeader.getChildren().addAll(runningSpinner, executionBadgeLabel, executionSummaryLabel, outSpacer, clearBtn);

        outputArea = new TextArea();
        outputArea.setEditable(false);
        outputArea.setWrapText(true);
        outputArea.getStyleClass().add("console-area");
        VBox.setVgrow(outputArea, Priority.ALWAYS);

        rightPane.getChildren().addAll(consoleHeader, outputArea);
        centerSplit.getItems().addAll(leftPane, rightPane);
        root.setCenter(centerSplit);

        // 3. Bottom Collapsible Universal Drive Environment Variables Editor
        TitledPane envPane = buildDriveEnvTitledPane();
        BorderPane.setMargin(envPane, new Insets(10, 0, 0, 0));
        root.setBottom(envPane);

        Scene scene = ToastManager.createSceneWithToasts(root, 1080, 720);
        URL cssUrl = ScriptRunnerWindow.class.getResource("/css/nas-manager.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        stage = new Stage();
        stage.setTitle("NAS Custom Script Runner — UniversalLUKS & Rsync");
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.NONE);
        stage.setMinWidth(880);
        stage.setMinHeight(580);
        stage.setScene(scene);
    }

    private VBox createDriveStatusCard(String heading, Label badge, Label detail) {
        VBox card = new VBox(5.0);
        card.getStyleClass().add("summary-card");
        Label title = new Label(heading);
        title.getStyleClass().add("card-title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8.0, title, spacer, badge);
        top.setAlignment(Pos.CENTER_LEFT);
        card.getChildren().addAll(top, detail);
        return card;
    }

    private TitledPane buildDriveEnvTitledPane() {
        GridPane grid = new GridPane();
        grid.setHgap(10.0);
        grid.setVgap(7.0);
        ColumnConstraints c0 = new ColumnConstraints();
        c0.setPercentWidth(18);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setPercentWidth(48);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setPercentWidth(16);
        ColumnConstraints c3 = new ColumnConstraints();
        c3.setPercentWidth(18);
        grid.getColumnConstraints().addAll(c0, c1, c2, c3);

        scriptDirField = new TextField(currentProfile.remoteScriptDir());
        sambaUserField = new TextField(currentProfile.sambaUser());
        dataDriveField = new TextField(currentProfile.dataDriveDevice());
        dataMapperField = new TextField(currentProfile.dataDriveMapper());
        dataMountField = new TextField(currentProfile.dataDriveMount());
        backupDriveField = new TextField(currentProfile.backupDriveDevice());
        backupMapperField = new TextField(currentProfile.backupDriveMapper());
        backupMountField = new TextField(currentProfile.backupDriveMount());

        grid.add(new Label("HDD_SN1 (Data):"), 0, 0);
        grid.add(dataDriveField, 1, 0);
        grid.add(new Label("Mapper / Mount:"), 2, 0);
        HBox dataMapMnt = new HBox(6.0, dataMapperField, dataMountField);
        HBox.setHgrow(dataMapperField, Priority.ALWAYS);
        HBox.setHgrow(dataMountField, Priority.ALWAYS);
        grid.add(dataMapMnt, 3, 0);

        grid.add(new Label("HDD_SN2 (Backup):"), 0, 1);
        grid.add(backupDriveField, 1, 1);
        grid.add(new Label("Mapper / Mount:"), 2, 1);
        HBox backupMapMnt = new HBox(6.0, backupMapperField, backupMountField);
        HBox.setHgrow(backupMapperField, Priority.ALWAYS);
        HBox.setHgrow(backupMountField, Priority.ALWAYS);
        grid.add(backupMapMnt, 3, 1);

        grid.add(new Label("Remote Script Dir:"), 0, 2);
        grid.add(scriptDirField, 1, 2);
        grid.add(new Label("NAS_SAMBA_USER:"), 2, 2);
        grid.add(sambaUserField, 3, 2);

        Button pullBtn = new Button("Pull drives.env from Host");
        pullBtn.getStyleClass().add("secondary-action-button");
        pullBtn.setOnAction(e -> pullDrivesEnvAsync());

        Button savePushBtn = new Button("Save & Push drives.env");
        savePushBtn.getStyleClass().add("primary-action-button");
        savePushBtn.setOnAction(e -> saveAndPushDrivesEnvAsync());

        Button resetBtn = new Button("Reset Defaults");
        resetBtn.getStyleClass().add("secondary-action-button");
        resetBtn.setOnAction(e -> {
            applyProfileToFields(RunnerProfileConfig.defaults());
            currentProfile = readProfileFromFields();
            saveProfileQuietly();
        });

        Label hint = new Label("Injected as environment variables into every script (and stored in ~/.config/nas-scripts/drives.env).");
        hint.getStyleClass().add("hint-label");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox btnRow = new HBox(8.0, hint, sp, resetBtn, pullBtn, savePushBtn);
        btnRow.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(8.0, grid, btnRow);
        TitledPane pane = new TitledPane("Universal Drive Environment Variables (drives.env)", content);
        pane.setExpanded(false);
        pane.setAnimated(false);
        return pane;
    }

    private void applyProfileToFields(RunnerProfileConfig p) {
        if (scriptDirField == null) return;
        scriptDirField.setText(p.remoteScriptDir());
        dataDriveField.setText(p.dataDriveDevice());
        dataMapperField.setText(p.dataDriveMapper());
        dataMountField.setText(p.dataDriveMount());
        backupDriveField.setText(p.backupDriveDevice());
        backupMapperField.setText(p.backupDriveMapper());
        backupMountField.setText(p.backupDriveMount());
        sambaUserField.setText(p.sambaUser());
    }

    private RunnerProfileConfig readProfileFromFields() {
        if (scriptDirField == null) {
            return currentProfile;
        }
        return new RunnerProfileConfig(
                currentProfile.backendId(),
                scriptDirField.getText(),
                dataDriveField.getText(),
                dataMapperField.getText(),
                dataMountField.getText(),
                backupDriveField.getText(),
                backupMapperField.getText(),
                backupMountField.getText(),
                sambaUserField.getText()
        );
    }

    private void refreshHeaderTargetLabel() {
        if (targetHostLabel == null) return;
        String host = currentCredentials.effectiveNasHost(currentConfig, fallbackHostName);
        String user = currentCredentials.effectiveNasUsername(currentConfig);
        targetHostLabel.setText(user + "@" + (host.isBlank() ? "nas.localdomain" : host) + ":" + currentConfig.nasOsSshPort());
    }

    private NasScriptBackend activeBackend() {
        return backendRegistry.resolve(currentProfile.backendId());
    }

    private SshConnectionConfig buildSshConfig() {
        return nasManagerService.buildNasSshConnectionConfig(currentConfig, currentCredentials, fallbackHostName);
    }

    private RunnerSecrets buildRunnerSecrets() {
        // Convention: sudo uses same administrator SSH password; drives use stored LUKS passphrase
        String sudoPw = currentCredentials.effectiveNasPassword(currentConfig.useIloPasswordForNasSsh());
        String luksPw = currentCredentials.dmCryptPassphrase();
        return new RunnerSecrets(sudoPw, luksPw);
    }

    private void refreshScriptsAndDrivesAsync(boolean quietIfOffline) {
        currentProfile = readProfileFromFields();
        saveProfileQuietly();

        SshConnectionConfig sshCfg = buildSshConfig();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = currentProfile;

        executor.submit(() -> {
            try {
                List<RemoteScriptDescriptor> scripts = backend.discoverScripts(sshCfg, profileSnap);
                List<DriveLockStatus> drives = backend.probeDriveStatuses(sshCfg, profileSnap);
                Platform.runLater(() -> {
                    discoveredScripts.setAll(scripts);
                    if (!scripts.isEmpty() && scriptListView != null
                            && scriptListView.getSelectionModel().isEmpty()) {
                        scriptListView.getSelectionModel().selectFirst();
                    }
                    updateDriveCards(drives);
                    if (onScriptsUpdatedCallback != null) {
                        onScriptsUpdatedCallback.accept(scripts);
                    }
                });
            } catch (Exception e) {
                log.debug("Script Runner refresh skipped/failed: {}", e.getMessage());
                if (!quietIfOffline) {
                    Platform.runLater(() -> {
                        appendOutput("[" + nowTs() + "] Refresh failed: " + e.getMessage() + "\n");
                        showToastEverywhere(ToastManager.Variant.ERROR, "NAS SSH Unreachable", e.getMessage(), null);
                    });
                }
            }
        });
    }

    private void updateDriveCards(List<DriveLockStatus> statuses) {
        if (dataDriveBadge == null) return;
        for (DriveLockStatus st : statuses) {
            if ("NAS_DATA_DRIVE".equals(st.envVarName())) {
                applyDriveCardState(dataDriveBadge, dataDriveDetailLabel, st);
            } else if ("NAS_BACKUP_DRIVE".equals(st.envVarName())) {
                applyDriveCardState(backupDriveBadge, backupDriveDetailLabel, st);
            }
        }
    }

    private void applyDriveCardState(Label badge, Label detail, DriveLockStatus st) {
        badge.getStyleClass().removeAll("pill-saved", "pill-warn", "pill-error", "pill-neutral");
        badge.setText(st.badgeText());
        if (st.isUnlockedAndMounted()) {
            badge.getStyleClass().add("pill-saved");
        } else if (!st.devicePresent()) {
            badge.getStyleClass().add("pill-error");
        } else if (st.luksUnlocked()) {
            badge.getStyleClass().add("pill-warn");
        } else {
            badge.getStyleClass().add("pill-neutral");
        }
        String usage = st.usageSummary().isBlank() ? "" : "  ·  Used: " + st.usageSummary();
        detail.setText("/dev/mapper/" + st.mapperName() + " → " + st.mountPoint() + usage);
    }

    private void deployBundledScriptsAsync() {
        if (running.get()) {
            return;
        }
        currentProfile = readProfileFromFields();
        saveProfileQuietly();
        SshConnectionConfig sshCfg = buildSshConfig();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = currentProfile;

        setRunningUi(true, "Deploying universal @NAS-SCRIPT-META scripts...");
        appendOutput("\n[" + nowTs() + "] === Deploying Universal Convention Scripts to "
                + profileSnap.remoteScriptDir() + " ===\n");

        executor.submit(() -> {
            try {
                int count = backend.deployBundledScripts(sshCfg, profileSnap,
                        msg -> Platform.runLater(() -> appendOutput("  " + msg + "\n")));
                List<RemoteScriptDescriptor> scripts = backend.discoverScripts(sshCfg, profileSnap);
                List<DriveLockStatus> drives = backend.probeDriveStatuses(sshCfg, profileSnap);
                Platform.runLater(() -> {
                    setRunningUi(false, "Deployed " + count + " files to " + profileSnap.remoteScriptDir());
                    discoveredScripts.setAll(scripts);
                    updateDriveCards(drives);
                    if (onScriptsUpdatedCallback != null) {
                        onScriptsUpdatedCallback.accept(scripts);
                    }
                    showToastEverywhere(ToastManager.Variant.INFO,
                            "Scripts Deployed (" + count + " files)",
                            "Installed universal @NAS-SCRIPT-META scripts and drives.env on host.",
                            null);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    setRunningUi(false, "Deploy failed: " + e.getMessage());
                    appendOutput("[" + nowTs() + "] ERROR: " + e.getMessage() + "\n");
                    showToastEverywhere(ToastManager.Variant.ERROR, "Script Deploy Failed", e.getMessage(), null);
                });
            }
        });
    }

    private void pullDrivesEnvAsync() {
        SshConnectionConfig sshCfg = buildSshConfig();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig snap = readProfileFromFields();
        executor.submit(() -> {
            try {
                RunnerProfileConfig pulled = backend.pullRemoteDrivesEnv(sshCfg, snap);
                Platform.runLater(() -> {
                    currentProfile = pulled;
                    applyProfileToFields(pulled);
                    saveProfileQuietly();
                    showToastEverywhere(ToastManager.Variant.INFO,
                            "Loaded drives.env",
                            "Pulled ~/.config/nas-scripts/drives.env from NAS host.",
                            null);
                });
            } catch (Exception e) {
                Platform.runLater(() -> showToastEverywhere(
                        ToastManager.Variant.ERROR, "Pull drives.env Failed", e.getMessage(), null));
            }
        });
    }

    private void saveAndPushDrivesEnvAsync() {
        currentProfile = readProfileFromFields();
        saveProfileQuietly();
        SshConnectionConfig sshCfg = buildSshConfig();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig snap = currentProfile;
        executor.submit(() -> {
            try {
                backend.pushRemoteDrivesEnv(sshCfg, snap);
                List<DriveLockStatus> drives = backend.probeDriveStatuses(sshCfg, snap);
                Platform.runLater(() -> {
                    updateDriveCards(drives);
                    showToastEverywhere(ToastManager.Variant.INFO,
                            "Saved & Pushed drives.env",
                            "Updated ~/.config/nas-scripts/drives.env on NAS host.",
                            null);
                });
            } catch (Exception e) {
                Platform.runLater(() -> showToastEverywhere(
                        ToastManager.Variant.ERROR, "Push drives.env Failed", e.getMessage(), null));
            }
        });
    }

    private void executeScriptWithConfirmation(RemoteScriptDescriptor script) {
        if (script == null) {
            return;
        }
        if (running.get()) {
            showToastEverywhere(ToastManager.Variant.INFO,
                    "Script Already Running",
                    "Wait for the active script to complete or click Cancel.",
                    null);
            return;
        }

        boolean askConfirm = script.confirmBeforeRun()
                && (confirmPromptsCheckBox == null || confirmPromptsCheckBox.isSelected());
        if (askConfirm) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            if (stage != null && stage.isShowing()) {
                confirm.initOwner(stage);
            } else if (ownerStage != null) {
                confirm.initOwner(ownerStage);
            }
            confirm.setTitle("Confirm Script Execution");
            confirm.setHeaderText(script.name() + " (" + script.fileName() + ")");
            confirm.setContentText(script.description() + "\n\nProceed?");
            Optional<ButtonType> res = confirm.showAndWait();
            if (res.isEmpty() || res.get() != ButtonType.OK) {
                return;
            }
        }

        if (!running.compareAndSet(false, true)) {
            return;
        }
        cancelRequested.set(false);
        currentProfile = readProfileFromFields();
        saveProfileQuietly();

        SshConnectionConfig sshCfg = buildSshConfig();
        RunnerSecrets secrets = buildRunnerSecrets();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = currentProfile;

        setRunningUi(true, "Running " + script.name() + "...");
        appendOutput("\n[" + nowTs() + "] ▶ Running " + script.name() + " (" + script.remotePath() + ")\n");

        executor.submit(() -> {
            try {
                ScriptExecutionResult result = backend.executeScript(
                        script,
                        sshCfg,
                        profileSnap,
                        secrets,
                        chunk -> Platform.runLater(() -> appendOutput(chunk)),
                        cancelRequested::get
                );
                List<DriveLockStatus> updatedDrives = List.of();
                try {
                    updatedDrives = backend.probeDriveStatuses(sshCfg, profileSnap);
                } catch (Exception ignored) {
                }
                List<DriveLockStatus> finalDrives = updatedDrives;
                Platform.runLater(() -> {
                    running.set(false);
                    applyExecutionResultUi(result);
                    if (!finalDrives.isEmpty()) {
                        updateDriveCards(finalDrives);
                    }
                    emitOutcomeToast(result);
                });
            } catch (Exception e) {
                log.warn("Remote script execution failed: {}", script.fileName(), e);
                Platform.runLater(() -> {
                    running.set(false);
                    setRunningUi(false, "Error: " + e.getMessage());
                    setBadgeStyle(executionBadgeLabel, "ERROR", "pill-error");
                    appendOutput("\n[" + nowTs() + "] ERROR: " + e.getMessage() + "\n");
                    showToastEverywhere(ToastManager.Variant.ERROR,
                            script.name() + " Failed",
                            e.getMessage(),
                            null);
                });
            }
        });
    }

    private void applyExecutionResultUi(ScriptExecutionResult result) {
        String secs = String.format("%.1fs", result.durationMs() / 1000.0);
        setRunningUi(false, result.summaryMessage() + " (" + secs + ")");
        String badgeText = "CODE " + result.rawExitCode() + " · " + result.outcomeTag();
        String style = result.succeeded() ? "pill-saved" : "pill-error";
        setBadgeStyle(executionBadgeLabel, badgeText, style);
        appendOutput("[" + nowTs() + "] Finished in " + secs + " -> status=" + result.rawExitCode()
                + " (" + result.outcomeTag() + ")\n");
    }

    private void emitOutcomeToast(ScriptExecutionResult result) {
        ScriptExitCode st = result.status();
        ToastManager.Variant variant = switch (st) {
            case OK_UNLOCKED -> ToastManager.Variant.UNLOCK_SUCCESS;
            case OK_LOCKED -> ToastManager.Variant.LOCK_SUCCESS;
            case OK_SYNCED -> ToastManager.Variant.SYNC_SUCCESS;
            case OK_ALREADY_UNLOCKED, OK_ALREADY_LOCKED, OK_GENERIC -> ToastManager.Variant.INFO;
            default -> ToastManager.Variant.ERROR;
        };
        String title = result.script().name() + " — " + st.headline();
        showToastEverywhere(variant, title, result.summaryMessage(), result.rawExitCode());
    }

    private void showToastEverywhere(ToastManager.Variant variant, String title, String detail, Integer code) {
        if (stage != null && stage.isShowing()) {
            ToastManager.show(stage, variant, title, detail, code);
        }
        if (ownerStage != null && ownerStage.isShowing() && (stage == null || !stage.isShowing() || ownerStage != stage)) {
            ToastManager.show(ownerStage, variant, title, detail, code);
        }
    }

    private void setRunningUi(boolean isRunning, String summaryText) {
        if (runningSpinner == null) return;
        runningSpinner.setVisible(isRunning);
        runningSpinner.setManaged(isRunning);
        runSelectedButton.setDisable(isRunning);
        refreshButton.setDisable(isRunning);
        deployButton.setDisable(isRunning);
        cancelButton.setDisable(!isRunning);
        if (isRunning) {
            setBadgeStyle(executionBadgeLabel, "RUNNING", "pill-active");
        }
        executionSummaryLabel.setText(summaryText);
    }

    private static void setBadgeStyle(Label lbl, String text, String styleClass) {
        if (lbl == null) return;
        lbl.setText(text);
        lbl.getStyleClass().removeAll("pill-saved", "pill-warn", "pill-error", "pill-active", "pill-neutral");
        lbl.getStyleClass().add(styleClass);
    }

    private void appendOutput(String text) {
        if (outputArea == null || text == null || text.isEmpty()) return;
        outputArea.appendText(text);
    }

    private void saveProfileQuietly() {
        try {
            profileStore.save(currentProfile);
        } catch (Exception e) {
            log.warn("Could not save script runner profile: {}", e.getMessage());
        }
    }

    public void closeIfOpen() {
        cancelRequested.set(true);
        executor.shutdownNow();
        conventionsHelpWindow.closeIfOpen();
        if (stage != null) {
            stage.close();
        }
    }

    private static String nowTs() {
        return LocalTime.now().format(TIME_FMT);
    }

    private static final class ScriptDescriptorCell extends ListCell<RemoteScriptDescriptor> {
        @Override
        protected void updateItem(RemoteScriptDescriptor item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setGraphic(null);
                return;
            }

            Label catPill = new Label(item.category().getCode());
            catPill.getStyleClass().add(categoryStyle(item.category()));

            Label nameLbl = new Label(item.name());
            nameLbl.getStyleClass().add("script-card-title");

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);

            Label fileLbl = new Label(item.fileName());
            fileLbl.getStyleClass().add("front-tip-code");

            HBox row1 = new HBox(8.0, catPill, nameLbl, sp, fileLbl);
            row1.setAlignment(Pos.CENTER_LEFT);

            Label descLbl = new Label(item.description());
            descLbl.getStyleClass().add("hint-label");
            descLbl.setWrapText(true);

            String meta = "tokens: " + item.tokenSummaryBadge();
            if (!item.requiredEnvVars().isEmpty()) {
                meta += "  ·  env: " + String.join(", ", item.requiredEnvVars());
            }
            Label metaLbl = new Label(meta);
            metaLbl.getStyleClass().add("script-card-meta");

            VBox box = new VBox(3.0, row1, descLbl, metaLbl);
            box.getStyleClass().add("script-card");
            setGraphic(box);
            setText(null);
        }

        private static String categoryStyle(ScriptCategory category) {
            return switch (category) {
                case UNLOCK -> "pill-saved";
                case LOCK -> "pill-warn";
                case SYNC -> "pill-active";
                case STATUS -> "pill-neutral";
            };
        }
    }
}
