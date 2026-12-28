package com.earthtoernie.nas.gui.runner;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.ssh.SshConnectionConfig;
import com.earthtoernie.nas.gui.view.ToastManager;
import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.config.RunnerProfileStore;
import com.earthtoernie.nas.runner.desktop.LocalDesktopScriptRunner;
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
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Uncluttered, unified Script Runner window for both:
 * <ul>
 *   <li><b>Remote NAS Server Scripts</b> (LUKS drive unlock/lock &amp; {@code rsync} mirrors over SSH)</li>
 *   <li><b>Local Desktop PC Scripts</b> (rootless Ubuntu {@code gio mount} SMB 3.1.1 mounts at {@code ~/nas/*})</li>
 * </ul>
 */
public class ScriptRunnerWindow {
    private static final Logger log = LoggerFactory.getLogger(ScriptRunnerWindow.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final NasManagerService nasManagerService;
    private final RunnerProfileStore profileStore = new RunnerProfileStore();
    private final NasScriptBackendRegistry backendRegistry = new NasScriptBackendRegistry();
    private final LocalDesktopScriptRunner localDesktopRunner = new LocalDesktopScriptRunner();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    private final ObservableList<RemoteScriptDescriptor> remoteScripts = FXCollections.observableArrayList();
    private final ObservableList<RemoteScriptDescriptor> localDesktopScripts = FXCollections.observableArrayList();
    private final ScriptConventionsHelpWindow conventionsHelpWindow = new ScriptConventionsHelpWindow();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    private Stage stage;
    private Stage ownerStage;
    private NasConfig currentConfig = NasConfig.defaults();
    private NasCredentials currentCredentials = NasCredentials.empty();
    private String fallbackHostName = "nas.localdomain";
    private RunnerProfileConfig currentProfile;
    private BiConsumer<List<RemoteScriptDescriptor>, List<RemoteScriptDescriptor>> onScriptsUpdatedCallback;

    // UI controls
    private Label targetHostLabel;
    private Label dataDriveBadge;
    private Label dataDriveDetailLabel;
    private Label backupDriveBadge;
    private Label backupDriveDetailLabel;
    private Label desktopMountBadge;
    private Label desktopMountDetailLabel;

    private TabPane scriptListsTabPane;
    private Tab remoteTab;
    private Tab localTab;
    private ListView<RemoteScriptDescriptor> remoteListView;
    private ListView<RemoteScriptDescriptor> localListView;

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

    public void setOnScriptsUpdatedCallback(
            BiConsumer<List<RemoteScriptDescriptor>, List<RemoteScriptDescriptor>> callback
    ) {
        this.onScriptsUpdatedCallback = callback;
    }

    public List<RemoteScriptDescriptor> getAllKnownScripts() {
        List<RemoteScriptDescriptor> all = new ArrayList<>(remoteScripts);
        all.addAll(localDesktopScripts);
        return all;
    }

    public List<RemoteScriptDescriptor> getLocalDesktopScripts() {
        return List.copyOf(localDesktopScripts);
    }

    public void showConventionsHelp(Stage activeOwner, int tabIndex, RemoteScriptDescriptor scriptToDescribe) {
        this.ownerStage = activeOwner;
        currentProfile = readProfileFromFields();
        Stage parent = (stage != null && stage.isShowing()) ? stage : activeOwner;
        conventionsHelpWindow.show(parent, tabIndex, getAllKnownScripts(), scriptToDescribe, currentProfile);
    }

    public void updateConnectionState(NasConfig config, NasCredentials credentials, String fallbackHost) {
        this.currentConfig = config != null ? config : NasConfig.defaults();
        this.currentCredentials = credentials != null ? credentials : NasCredentials.empty();
        this.fallbackHostName = (fallbackHost == null || fallbackHost.isBlank()) ? "nas.localdomain" : fallbackHost;
        if (targetHostLabel != null) {
            Platform.runLater(this::refreshHeaderTargetLabel);
        }
    }

    public void show(Stage owner, int initialScriptTabIndex, NasConfig config, NasCredentials credentials, String fallbackHost) {
        this.ownerStage = owner;
        updateConnectionState(config, credentials, fallbackHost);

        if (stage == null) {
            buildStage(owner);
        }
        refreshHeaderTargetLabel();
        if (initialScriptTabIndex >= 0 && initialScriptTabIndex < scriptListsTabPane.getTabs().size()) {
            scriptListsTabPane.getSelectionModel().select(initialScriptTabIndex);
        }
        if (!stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        stage.requestFocus();

        refreshAllAsync(true);
    }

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

    public void runLocalScriptByPrefix(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost,
            String fileNamePrefix
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        executor.submit(() -> {
            try {
                List<RemoteScriptDescriptor> locals = localDesktopRunner.discoverLocalScripts();
                Optional<RemoteScriptDescriptor> match = locals.stream()
                        .filter(s -> s.fileName().startsWith(fileNamePrefix))
                        .findFirst();
                Platform.runLater(() -> {
                    localDesktopScripts.setAll(locals);
                    notifyMenuCallback();
                    match.ifPresent(this::executeScriptWithConfirmation);
                });
            } catch (Exception e) {
                Platform.runLater(() -> showToastEverywhere(
                        ToastManager.Variant.ERROR, "Local Script Error", e.getMessage(), null));
            }
        });
    }

    public void openLocalNasFolderOnDesktop(Stage activeOwner) {
        this.ownerStage = activeOwner;
        executor.submit(() -> {
            try {
                Path dir = LocalDesktopScriptRunner.defaultLocalNasMountRoot();
                Files.createDirectories(dir);
                new ProcessBuilder("xdg-open", dir.toAbsolutePath().toString()).start();
            } catch (Exception e) {
                Platform.runLater(() -> showToastEverywhere(
                        ToastManager.Variant.ERROR, "Could Not Open Folder", e.getMessage(), null));
            }
        });
    }

    public LocalDesktopScriptRunner.LocalSmbMountStatus probeLocalSmbMounts(String nasHost) {
        return localDesktopRunner.probeLocalSmbMounts(nasHost);
    }

    /**
     * Best-effort synchronous unmount of all local desktop SMB shares ({@code 69_local_smbuser__unmount-all-smb.sh})
     * used right before sending Redfish {@code GracefulShutdown} so Ubuntu GVFS/Nautilus never hangs on a dead NAS.
     */
    public void unmountAllLocalSmbSynchronously(String nasHost, Consumer<String> onLog) {
        try {
            List<RemoteScriptDescriptor> locals = localDesktopRunner.discoverLocalScripts();
            Optional<RemoteScriptDescriptor> unmountAll = locals.stream()
                    .filter(s -> s.fileName().startsWith("69_"))
                    .findFirst();
            if (unmountAll.isEmpty()) {
                return;
            }
            ScriptExecutionResult res = localDesktopRunner.executeLocalScript(
                    unmountAll.get(),
                    nasHost,
                    currentProfile,
                    buildRunnerSecrets().sudoPassword(),
                    null,
                    () -> false
            );
            LocalDesktopScriptRunner.LocalSmbMountStatus updated = localDesktopRunner.probeLocalSmbMounts(nasHost);
            Platform.runLater(() -> updateDesktopMountCard(updated));
            if (onLog != null) {
                onLog.accept("Unmounted local desktop SMB shares (" + res.summaryMessage() + ").");
            }
        } catch (Exception e) {
            log.warn("Local SMB unmount before shutdown encountered error: {}", e.getMessage());
            if (onLog != null) {
                onLog.accept("Note: local SMB unmount check reported: " + e.getMessage());
            }
        }
    }

    /**
     * One-click workflow: unlocks Primary NAS Drive ({@code 10_*}) over SSH, then immediately mounts
     * {@code //nas/stuff} ({@code 60_*}) rootlessly on this Ubuntu desktop.
     */
    public void unlockDataDriveAndMountStuff(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        if (!running.compareAndSet(false, true)) {
            showToastEverywhere(ToastManager.Variant.INFO, "Script Already Running",
                    "Wait for the active script to finish or click Cancel.", null);
            return;
        }
        cancelRequested.set(false);
        String nasHost = effectiveNasHost();
        SshConnectionConfig sshCfg = buildSshConfig();
        RunnerSecrets secrets = buildRunnerSecrets();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = readProfileFromFields();

        setRunningUi(true, "1/2 Unlocking NAS Data Drive + 2/2 Mounting ~/nas/stuff...");
        appendOutput("\n[" + nowTs() + "] ▶ [1-Click Combo] Unlock NAS Data Drive + Mount ~/nas/stuff\n");

        executor.submit(() -> {
            try {
                RunnerProfileConfig effectiveProfile = profileSnap;
                if (effectiveProfile.dataDriveDevice().isBlank()) {
                    effectiveProfile = backend.pullRemoteDrivesEnv(sshCfg, effectiveProfile);
                }
                List<RemoteScriptDescriptor> remotes = backend.discoverScripts(sshCfg, effectiveProfile);
                RemoteScriptDescriptor unlockData = remotes.stream()
                        .filter(s -> s.fileName().startsWith("10_"))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException(
                                "Remote script 10_*__unlock-nasdrive.sh not found in " + profileSnap.remoteScriptDir()
                                        + " (click 'Deploy NAS Scripts' first)."));

                ScriptExecutionResult r1 = backend.executeScript(
                        unlockData, sshCfg, effectiveProfile, secrets,
                        chunk -> Platform.runLater(() -> appendOutput(chunk)),
                        cancelRequested::get
                );
                if (!r1.succeeded()) {
                    finishComboOutcome(r1, backend, sshCfg, effectiveProfile, nasHost);
                    return;
                }

                List<RemoteScriptDescriptor> locals = localDesktopRunner.discoverLocalScripts();
                RemoteScriptDescriptor mountStuff = locals.stream()
                        .filter(s -> s.fileName().startsWith("60_"))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("Local desktop script 60_* not found."));

                ScriptExecutionResult r2 = localDesktopRunner.executeLocalScript(
                        mountStuff, nasHost, effectiveProfile, secrets.sudoPassword(),
                        chunk -> Platform.runLater(() -> appendOutput(chunk)),
                        cancelRequested::get
                );
                finishComboOutcome(r2, backend, sshCfg, effectiveProfile, nasHost);
            } catch (Exception e) {
                Platform.runLater(() -> {
                    running.set(false);
                    setRunningUi(false, "Combo failed: " + e.getMessage());
                    setBadgeStyle(executionBadgeLabel, "ERROR", "pill-error");
                    appendOutput("\n[" + nowTs() + "] ERROR: " + e.getMessage() + "\n");
                    showToastEverywhere(ToastManager.Variant.ERROR, "Unlock & Mount Failed", e.getMessage(), null);
                });
            }
        });
    }

    /**
     * One-click lock-down workflow: unmounts all desktop SMB shares ({@code 69_*}) first so no open
     * SMB handles block {@code umount}, then locks all NAS LUKS data/backup drives ({@code 50_*}).
     */
    public void unmountAllSmbAndLockDrives(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        if (running.get()) {
            showToastEverywhere(ToastManager.Variant.INFO, "Script Already Running",
                    "Wait for the active script to finish or click Cancel.", null);
            return;
        }
        boolean askConfirm = confirmPromptsCheckBox == null || confirmPromptsCheckBox.isSelected();
        if (askConfirm) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            if (stage != null && stage.isShowing()) {
                confirm.initOwner(stage);
            } else if (ownerStage != null) {
                confirm.initOwner(ownerStage);
            }
            confirm.setTitle("Confirm Unmount SMB & Lock NAS Drives");
            confirm.setHeaderText("Unmount all local ~/nas SMB shares and LUKS-lock all 4 TB NAS drives?");
            confirm.setContentText("1. Unmounts all NAS SMB shares on this desktop PC.\n"
                    + "2. Flushes writes, unmounts, and closes LUKS volumes on " + effectiveNasHost() + ".");
            Optional<ButtonType> res = confirm.showAndWait();
            if (res.isEmpty() || res.get() != ButtonType.OK) {
                return;
            }
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        cancelRequested.set(false);
        String nasHost = effectiveNasHost();
        SshConnectionConfig sshCfg = buildSshConfig();
        RunnerSecrets secrets = buildRunnerSecrets();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = readProfileFromFields();

        setRunningUi(true, "1/2 Unmounting Desktop SMB + 2/2 Locking NAS LUKS Drives...");
        appendOutput("\n[" + nowTs() + "] ▶ [1-Click Combo] Unmount All Desktop SMB + Lock All NAS Drives\n");

        executor.submit(() -> {
            try {
                List<RemoteScriptDescriptor> locals = localDesktopRunner.discoverLocalScripts();
                Optional<RemoteScriptDescriptor> unmountAll = locals.stream()
                        .filter(s -> s.fileName().startsWith("69_"))
                        .findFirst();
                if (unmountAll.isPresent()) {
                    localDesktopRunner.executeLocalScript(
                            unmountAll.get(), nasHost, profileSnap, secrets.sudoPassword(),
                            chunk -> Platform.runLater(() -> appendOutput(chunk)),
                            cancelRequested::get
                    );
                }

                RunnerProfileConfig effectiveProfile = profileSnap;
                if (effectiveProfile.dataDriveDevice().isBlank() && effectiveProfile.backupDriveDevice().isBlank()) {
                    effectiveProfile = backend.pullRemoteDrivesEnv(sshCfg, effectiveProfile);
                }
                List<RemoteScriptDescriptor> remotes = backend.discoverScripts(sshCfg, effectiveProfile);
                RemoteScriptDescriptor lockAll = remotes.stream()
                        .filter(s -> s.fileName().startsWith("50_"))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException(
                                "Remote script 50_*__lock-all-drives.sh not found in " + profileSnap.remoteScriptDir()));

                ScriptExecutionResult r2 = backend.executeScript(
                        lockAll, sshCfg, effectiveProfile, secrets,
                        chunk -> Platform.runLater(() -> appendOutput(chunk)),
                        cancelRequested::get
                );
                finishComboOutcome(r2, backend, sshCfg, effectiveProfile, nasHost);
            } catch (Exception e) {
                Platform.runLater(() -> {
                    running.set(false);
                    setRunningUi(false, "Lock combo failed: " + e.getMessage());
                    setBadgeStyle(executionBadgeLabel, "ERROR", "pill-error");
                    appendOutput("\n[" + nowTs() + "] ERROR: " + e.getMessage() + "\n");
                    showToastEverywhere(ToastManager.Variant.ERROR, "Unmount & Lock Failed", e.getMessage(), null);
                });
            }
        });
    }

    private void finishComboOutcome(
            ScriptExecutionResult finalResult,
            NasScriptBackend backend,
            SshConnectionConfig sshCfg,
            RunnerProfileConfig effectiveProfile,
            String nasHost
    ) {
        LocalDesktopScriptRunner.LocalSmbMountStatus localMounts = localDesktopRunner.probeLocalSmbMounts(nasHost);
        List<DriveLockStatus> drives = List.of();
        try {
            drives = backend.probeDriveStatuses(sshCfg, effectiveProfile);
        } catch (Exception ignored) {
        }
        List<DriveLockStatus> finalDrives = drives;
        Platform.runLater(() -> {
            running.set(false);
            applyExecutionResultUi(finalResult);
            updateDesktopMountCard(localMounts);
            if (!finalDrives.isEmpty()) {
                updateDriveCards(finalDrives);
            }
            emitOutcomeToast(finalResult);
        });
    }

    public void refreshScriptsInBackground(
            Stage activeOwner,
            NasConfig config,
            NasCredentials credentials,
            String fallbackHost
    ) {
        this.ownerStage = activeOwner;
        updateConnectionState(config, credentials, fallbackHost);
        refreshAllAsync(true);
    }

    private void buildStage(Stage owner) {
        BorderPane root = new BorderPane();
        root.setPadding(new Insets(12));

        // 1. Clean Top Header + 3 Live Status Cards (NAS Data, NAS Backup, This Desktop SMB)
        VBox topSection = new VBox(10.0);
        topSection.setPadding(new Insets(0, 0, 10, 0));

        HBox titleBar = new HBox(10.0);
        titleBar.setAlignment(Pos.CENTER_LEFT);

        Label titleLabel = new Label("Script Runner");
        titleLabel.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #f8fafc;");

        targetHostLabel = new Label();
        targetHostLabel.setMinWidth(Region.USE_PREF_SIZE);
        targetHostLabel.getStyleClass().add("pill-active");

        Region topSpacer = new Region();
        HBox.setHgrow(topSpacer, Priority.ALWAYS);

        confirmPromptsCheckBox = new CheckBox("Confirm Sync/Lock");
        confirmPromptsCheckBox.setSelected(true);

        refreshButton = new Button("↻ Refresh");
        refreshButton.getStyleClass().add("secondary-action-button");
        refreshButton.setOnAction(e -> refreshAllAsync(false));

        deployButton = new Button("Deploy NAS Scripts");
        deployButton.getStyleClass().add("secondary-action-button");
        deployButton.setOnAction(e -> deployBundledScriptsAsync());

        Button conventionsBtn = new Button("? Conventions & Describe");
        conventionsBtn.getStyleClass().add("secondary-action-button");
        conventionsBtn.setOnAction(e -> showConventionsHelp(ownerStage, 0, selectedScript()));

        cancelButton = new Button("Cancel");
        cancelButton.getStyleClass().add("danger-action-button");
        cancelButton.setVisible(false);
        cancelButton.setManaged(false);
        cancelButton.setOnAction(e -> cancelRequested.set(true));

        titleBar.getChildren().addAll(
                titleLabel, targetHostLabel, topSpacer,
                confirmPromptsCheckBox, refreshButton, deployButton, conventionsBtn, cancelButton
        );

        // 3 Live Status Cards
        HBox statusCardsRow = new HBox(10.0);

        dataDriveBadge = new Label("CHECKING");
        dataDriveBadge.setMinWidth(Region.USE_PREF_SIZE);
        dataDriveBadge.getStyleClass().add("pill-neutral");
        dataDriveDetailLabel = new Label("/dev/mapper/nasdrive → /mnt/nasdrive");
        dataDriveDetailLabel.getStyleClass().add("hint-label");
        VBox dataCard = createStatusCard("1 · NAS DATA DRIVE (hddsn1)", dataDriveBadge, dataDriveDetailLabel, null);
        HBox.setHgrow(dataCard, Priority.ALWAYS);

        backupDriveBadge = new Label("CHECKING");
        backupDriveBadge.setMinWidth(Region.USE_PREF_SIZE);
        backupDriveBadge.getStyleClass().add("pill-neutral");
        backupDriveDetailLabel = new Label("/dev/mapper/backupdrive → /mnt/backupdrive");
        backupDriveDetailLabel.getStyleClass().add("hint-label");
        VBox backupCard = createStatusCard("2 · NAS BACKUP DRIVE (hddsn2)", backupDriveBadge, backupDriveDetailLabel, null);
        HBox.setHgrow(backupCard, Priority.ALWAYS);

        desktopMountBadge = new Label("CHECKING");
        desktopMountBadge.setMinWidth(Region.USE_PREF_SIZE);
        desktopMountBadge.getStyleClass().add("pill-neutral");
        desktopMountDetailLabel = new Label("~/nas");
        desktopMountDetailLabel.getStyleClass().add("hint-label");
        Button openFolderBtn = new Button("Open ~/nas");
        openFolderBtn.getStyleClass().add("secondary-action-button");
        openFolderBtn.setStyle("-fx-font-size: 10.5px; -fx-padding: 2 8 2 8;");
        openFolderBtn.setOnAction(e -> openLocalNasFolderOnDesktop(stage));
        VBox desktopCard = createStatusCard("3 · THIS DESKTOP PC (SMB 3.1.1)", desktopMountBadge, desktopMountDetailLabel, openFolderBtn);
        HBox.setHgrow(desktopCard, Priority.ALWAYS);

        statusCardsRow.getChildren().addAll(dataCard, backupCard, desktopCard);
        topSection.getChildren().addAll(titleBar, statusCardsRow);
        root.setTop(topSection);

        // 2. Center SplitPane: Tabbed Script Lists (Left) + Live Execution Output (Right)
        SplitPane centerSplit = new SplitPane();
        centerSplit.setOrientation(Orientation.HORIZONTAL);
        centerSplit.setDividerPositions(0.47);

        VBox leftPane = new VBox(8.0);
        leftPane.setPadding(new Insets(2, 6, 2, 0));

        HBox listHeader = new HBox(8.0);
        listHeader.setAlignment(Pos.CENTER_LEFT);
        Label listTitle = new Label("DOUBLE-CLICK ANY SCRIPT TO RUN");
        listTitle.getStyleClass().add("section-header");
        Region listSpacer = new Region();
        HBox.setHgrow(listSpacer, Priority.ALWAYS);

        Button describeSelectedBtn = new Button("Describe");
        describeSelectedBtn.getStyleClass().add("secondary-action-button");
        describeSelectedBtn.setOnAction(e -> showConventionsHelp(ownerStage, 1, selectedScript()));

        runSelectedButton = new Button("▶ Run Selected");
        runSelectedButton.getStyleClass().add("primary-action-button");
        runSelectedButton.setOnAction(e -> {
            RemoteScriptDescriptor sel = selectedScript();
            if (sel != null) {
                executeScriptWithConfirmation(sel);
            }
        });
        listHeader.getChildren().addAll(listTitle, listSpacer, describeSelectedBtn, runSelectedButton);

        remoteListView = createScriptListView(remoteScripts,
                "NAS SSH is offline or ~/scripts is empty.\nBoot/unlock the NAS or click 'Deploy NAS Scripts'.");
        localListView = createScriptListView(localDesktopScripts,
                "Loading local Ubuntu desktop SMB scripts...");

        remoteTab = new Tab("Remote NAS Server (9)", remoteListView);
        localTab = new Tab("This Desktop PC — SMB (6)", localListView);
        scriptListsTabPane = new TabPane(remoteTab, localTab);
        scriptListsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(scriptListsTabPane, Priority.ALWAYS);

        HBox quickComboRow = new HBox(8.0);
        quickComboRow.setAlignment(Pos.CENTER_LEFT);
        Button quickUnlockMountBtn = new Button("⚡ 1-Click: Unlock Data + Mount 'stuff'");
        quickUnlockMountBtn.setMaxWidth(Double.MAX_VALUE);
        quickUnlockMountBtn.getStyleClass().add("primary-action-button");
        quickUnlockMountBtn.setOnAction(e -> unlockDataDriveAndMountStuff(
                stage, currentConfig, currentCredentials, fallbackHostName));
        HBox.setHgrow(quickUnlockMountBtn, Priority.ALWAYS);

        Button quickLockAllBtn = new Button("1-Click: Unmount SMB + Lock Drives");
        quickLockAllBtn.setMaxWidth(Double.MAX_VALUE);
        quickLockAllBtn.getStyleClass().add("secondary-action-button");
        quickLockAllBtn.setOnAction(e -> unmountAllSmbAndLockDrives(
                stage, currentConfig, currentCredentials, fallbackHostName));
        HBox.setHgrow(quickLockAllBtn, Priority.ALWAYS);
        quickComboRow.getChildren().addAll(quickUnlockMountBtn, quickLockAllBtn);

        leftPane.getChildren().addAll(quickComboRow, listHeader, scriptListsTabPane);

        VBox rightPane = new VBox(8.0);
        rightPane.setPadding(new Insets(2, 0, 2, 6));
        HBox consoleHeader = new HBox(8.0);
        consoleHeader.setAlignment(Pos.CENTER_LEFT);
        consoleHeader.getStyleClass().add("terminal-header-bar");

        runningSpinner = new ProgressIndicator();
        runningSpinner.setPrefSize(16, 16);
        runningSpinner.setVisible(false);
        runningSpinner.setManaged(false);

        executionBadgeLabel = new Label("IDLE");
        executionBadgeLabel.setMinWidth(Region.USE_PREF_SIZE);
        executionBadgeLabel.getStyleClass().add("pill-neutral");

        executionSummaryLabel = new Label("Double-click a Remote NAS or Local Desktop script on the left.");
        executionSummaryLabel.getStyleClass().add("hint-label");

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

        Scene scene = ToastManager.createSceneWithToasts(root, 1100, 720);
        URL cssUrl = ScriptRunnerWindow.class.getResource("/css/nas-manager.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        stage = new Stage();
        stage.setTitle("Script Runner — Remote NAS & Local Desktop SMB");
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.NONE);
        stage.setMinWidth(900);
        stage.setMinHeight(580);
        stage.setScene(scene);
    }

    private ListView<RemoteScriptDescriptor> createScriptListView(
            ObservableList<RemoteScriptDescriptor> items,
            String placeholderText
    ) {
        ListView<RemoteScriptDescriptor> lv = new ListView<>(items);
        lv.getStyleClass().add("script-list-view");
        lv.setPlaceholder(new Label(placeholderText));
        lv.setCellFactory(list -> new ScriptDescriptorCell());
        lv.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                RemoteScriptDescriptor sel = lv.getSelectionModel().getSelectedItem();
                if (sel != null) {
                    executeScriptWithConfirmation(sel);
                }
            }
        });
        lv.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                RemoteScriptDescriptor sel = lv.getSelectionModel().getSelectedItem();
                if (sel != null) {
                    executeScriptWithConfirmation(sel);
                }
            }
        });
        return lv;
    }

    private RemoteScriptDescriptor selectedScript() {
        if (scriptListsTabPane == null) return null;
        Tab selTab = scriptListsTabPane.getSelectionModel().getSelectedItem();
        if (selTab == localTab && localListView != null) {
            return localListView.getSelectionModel().getSelectedItem();
        }
        return remoteListView != null ? remoteListView.getSelectionModel().getSelectedItem() : null;
    }

    private VBox createStatusCard(String heading, Label badge, Label detail, Button optionalAction) {
        VBox card = new VBox(5.0);
        card.getStyleClass().add("summary-card");
        Label title = new Label(heading);
        title.setMinWidth(Region.USE_PREF_SIZE);
        title.getStyleClass().add("card-title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8.0, title, spacer, badge);
        top.setAlignment(Pos.CENTER_LEFT);

        if (optionalAction != null) {
            optionalAction.setMinWidth(Region.USE_PREF_SIZE);
            Region dSpacer = new Region();
            HBox.setHgrow(dSpacer, Priority.ALWAYS);
            HBox bottom = new HBox(6.0, detail, dSpacer, optionalAction);
            bottom.setAlignment(Pos.CENTER_LEFT);
            card.getChildren().addAll(top, bottom);
        } else {
            card.getChildren().addAll(top, detail);
        }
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
        dataDriveField.setPromptText("/dev/disk/by-id/ata-<PRIMARY_SSD_MODEL_SERIAL>");
        dataMapperField = new TextField(currentProfile.dataDriveMapper());
        dataMountField = new TextField(currentProfile.dataDriveMount());
        backupDriveField = new TextField(currentProfile.backupDriveDevice());
        backupDriveField.setPromptText("/dev/disk/by-id/ata-<BACKUP_SSD_MODEL_SERIAL>");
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
        grid.add(new Label("SMB_USER:"), 2, 2);
        grid.add(sambaUserField, 3, 2);

        Button pullBtn = new Button("Pull drives.env");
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

        Label hint = new Label("Universal environment variables injected into NAS & desktop scripts (drives.env).");
        hint.getStyleClass().add("hint-label");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox btnRow = new HBox(8.0, hint, sp, resetBtn, pullBtn, savePushBtn);
        btnRow.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(8.0, grid, btnRow);
        TitledPane pane = new TitledPane("Universal Drive & Samba Environment Variables (drives.env)", content);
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

    private String effectiveNasHost() {
        String host = currentCredentials.effectiveNasHost(currentConfig, fallbackHostName);
        return host.isBlank() ? "nas.localdomain" : host;
    }

    private void refreshHeaderTargetLabel() {
        if (targetHostLabel == null) return;
        String user = currentCredentials.effectiveNasUsername(currentConfig);
        targetHostLabel.setText("Remote: " + user + "@" + effectiveNasHost() + "  ·  Local: This PC");
    }

    private NasScriptBackend activeBackend() {
        return backendRegistry.resolve(currentProfile.backendId());
    }

    private SshConnectionConfig buildSshConfig() {
        return nasManagerService.buildNasSshConnectionConfig(currentConfig, currentCredentials, fallbackHostName);
    }

    private RunnerSecrets buildRunnerSecrets() {
        String sudoPw = currentCredentials.effectiveNasPassword(currentConfig.useIloPasswordForNasSsh());
        String luksPw = currentCredentials.dmCryptPassphrase();
        return new RunnerSecrets(sudoPw, luksPw);
    }

    private void refreshAllAsync(boolean quietIfRemoteOffline) {
        currentProfile = readProfileFromFields();
        saveProfileQuietly();

        String nasHost = effectiveNasHost();
        SshConnectionConfig sshCfg = buildSshConfig();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = currentProfile;

        executor.submit(() -> {
            // 1. Always refresh local desktop scripts & GVFS SMB mount state immediately
            try {
                List<RemoteScriptDescriptor> locals = localDesktopRunner.discoverLocalScripts();
                LocalDesktopScriptRunner.LocalSmbMountStatus localMounts =
                        localDesktopRunner.probeLocalSmbMounts(nasHost);
                Platform.runLater(() -> {
                    localDesktopScripts.setAll(locals);
                    if (localTab != null) {
                        localTab.setText("This Desktop PC — SMB (" + locals.size() + ")");
                    }
                    if (!locals.isEmpty() && localListView != null && localListView.getSelectionModel().isEmpty()) {
                        localListView.getSelectionModel().selectFirst();
                    }
                    updateDesktopMountCard(localMounts);
                    notifyMenuCallback();
                });
            } catch (Exception e) {
                log.warn("Local desktop script discovery failed: {}", e.getMessage());
            }

            // 2. Refresh remote NAS scripts & LUKS drive statuses over SSH
            try {
                RunnerProfileConfig effectiveProfile = profileSnap;
                if (effectiveProfile.dataDriveDevice().isBlank() || effectiveProfile.backupDriveDevice().isBlank()) {
                    effectiveProfile = backend.pullRemoteDrivesEnv(sshCfg, effectiveProfile);
                }
                List<RemoteScriptDescriptor> remotes = backend.discoverScripts(sshCfg, effectiveProfile);
                List<DriveLockStatus> drives = backend.probeDriveStatuses(sshCfg, effectiveProfile);
                RunnerProfileConfig syncedProfile = effectiveProfile;
                Platform.runLater(() -> {
                    if (!syncedProfile.equals(currentProfile)) {
                        currentProfile = syncedProfile;
                        applyProfileToFields(syncedProfile);
                        saveProfileQuietly();
                    }
                    remoteScripts.setAll(remotes);
                    if (remoteTab != null) {
                        remoteTab.setText("Remote NAS Server (" + remotes.size() + ")");
                    }
                    if (!remotes.isEmpty() && remoteListView != null && remoteListView.getSelectionModel().isEmpty()) {
                        remoteListView.getSelectionModel().selectFirst();
                    }
                    updateDriveCards(drives);
                    notifyMenuCallback();
                });
            } catch (Exception e) {
                log.debug("Remote NAS script refresh skipped/failed: {}", e.getMessage());
                Platform.runLater(() -> {
                    if (dataDriveBadge != null && "CHECKING".equals(dataDriveBadge.getText())) {
                        setBadgeStyle(dataDriveBadge, "NAS OFFLINE", "pill-neutral");
                        setBadgeStyle(backupDriveBadge, "NAS OFFLINE", "pill-neutral");
                    }
                    if (!quietIfRemoteOffline) {
                        appendOutput("[" + nowTs() + "] Remote NAS SSH unreachable: " + e.getMessage() + "\n");
                        showToastEverywhere(ToastManager.Variant.ERROR, "NAS SSH Unreachable", e.getMessage(), null);
                    }
                });
            }
        });
    }

    private void notifyMenuCallback() {
        if (onScriptsUpdatedCallback != null) {
            onScriptsUpdatedCallback.accept(List.copyOf(remoteScripts), List.copyOf(localDesktopScripts));
        }
    }

    private void updateDesktopMountCard(LocalDesktopScriptRunner.LocalSmbMountStatus st) {
        if (desktopMountBadge == null) return;
        setBadgeStyle(desktopMountBadge, st.badgeText(), st.anyMounted() ? "pill-saved" : "pill-neutral");
        desktopMountDetailLabel.setText(st.detailText());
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
        String style = st.isUnlockedAndMounted()
                ? "pill-saved"
                : (!st.devicePresent() ? "pill-error" : (st.luksUnlocked() ? "pill-warn" : "pill-neutral"));
        setBadgeStyle(badge, st.badgeText(), style);
        String usage = st.usageSummary().isBlank() ? "" : "  ·  " + st.usageSummary();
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

        setRunningUi(true, "Deploying convention scripts to " + profileSnap.remoteScriptDir() + "...");
        appendOutput("\n[" + nowTs() + "] === Deploying Convention Scripts to "
                + profileSnap.remoteScriptDir() + " ===\n");

        executor.submit(() -> {
            try {
                int count = backend.deployBundledScripts(sshCfg, profileSnap,
                        msg -> Platform.runLater(() -> appendOutput("  " + msg + "\n")));
                List<RemoteScriptDescriptor> remotes = backend.discoverScripts(sshCfg, profileSnap);
                List<DriveLockStatus> drives = backend.probeDriveStatuses(sshCfg, profileSnap);
                Platform.runLater(() -> {
                    setRunningUi(false, "Deployed " + count + " files to " + profileSnap.remoteScriptDir());
                    remoteScripts.setAll(remotes);
                    if (remoteTab != null) {
                        remoteTab.setText("Remote NAS Server (" + remotes.size() + ")");
                    }
                    updateDriveCards(drives);
                    notifyMenuCallback();
                    showToastEverywhere(ToastManager.Variant.INFO,
                            "NAS Scripts Deployed (" + count + " files)",
                            "Updated ~/scripts and drives.env on " + effectiveNasHost(),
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
                    "Wait for the active script to finish or click Cancel.",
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
            confirm.setHeaderText(script.name());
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

        String nasHost = effectiveNasHost();
        SshConnectionConfig sshCfg = buildSshConfig();
        RunnerSecrets secrets = buildRunnerSecrets();
        NasScriptBackend backend = activeBackend();
        RunnerProfileConfig profileSnap = currentProfile;

        String whereTag = script.localExecution() ? "[This Desktop PC]" : "[Remote NAS]";
        setRunningUi(true, whereTag + " Running " + script.name() + "...");
        appendOutput("\n[" + nowTs() + "] ▶ " + whereTag + " " + script.name() + " (" + script.fileName() + ")\n");

        executor.submit(() -> {
            try {
                ScriptExecutionResult result;
                if (script.localExecution()) {
                    result = localDesktopRunner.executeLocalScript(
                            script,
                            nasHost,
                            profileSnap,
                            secrets.sudoPassword(),
                            chunk -> Platform.runLater(() -> appendOutput(chunk)),
                            cancelRequested::get
                    );
                } else {
                    result = backend.executeScript(
                            script,
                            sshCfg,
                            profileSnap,
                            secrets,
                            chunk -> Platform.runLater(() -> appendOutput(chunk)),
                            cancelRequested::get
                    );
                }

                LocalDesktopScriptRunner.LocalSmbMountStatus localMounts =
                        localDesktopRunner.probeLocalSmbMounts(nasHost);
                List<DriveLockStatus> updatedDrives = List.of();
                if (!script.localExecution()) {
                    try {
                        updatedDrives = backend.probeDriveStatuses(sshCfg, profileSnap);
                    } catch (Exception ignored) {
                    }
                }
                List<DriveLockStatus> finalDrives = updatedDrives;

                Platform.runLater(() -> {
                    running.set(false);
                    applyExecutionResultUi(result);
                    updateDesktopMountCard(localMounts);
                    if (!finalDrives.isEmpty()) {
                        updateDriveCards(finalDrives);
                    }
                    emitOutcomeToast(result);
                });
            } catch (Exception e) {
                log.warn("Script execution failed: {}", script.fileName(), e);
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
        String prefix = result.script().localExecution() ? "[This PC] " : "[NAS] ";
        String title = prefix + result.script().name() + " — " + st.headline();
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
        cancelButton.setVisible(isRunning);
        cancelButton.setManaged(isRunning);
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

    public void shutdown() {
        cancelRequested.set(true);
        conventionsHelpWindow.closeIfOpen();
        if (stage != null) {
            stage.close();
        }
        executor.shutdownNow();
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

            String badgeLabel = item.localExecution() ? "THIS PC · " + item.category().getCode() : item.category().getCode();
            Label catPill = new Label(badgeLabel);
            catPill.setMinWidth(Region.USE_PREF_SIZE);
            catPill.getStyleClass().add(categoryStyle(item.category()));

            Label nameLbl = new Label(item.name());
            nameLbl.getStyleClass().add("script-card-title");
            nameLbl.setWrapText(true);

            HBox row1 = new HBox(8.0, catPill, nameLbl);
            row1.setAlignment(Pos.CENTER_LEFT);

            Label descLbl = new Label(item.description());
            descLbl.getStyleClass().add("hint-label");
            descLbl.setWrapText(true);

            Label fileLbl = new Label(item.fileName());
            fileLbl.getStyleClass().add("front-tip-code");
            fileLbl.setWrapText(true);

            Label metaLbl = new Label("tokens: " + item.tokenSummaryBadge());
            metaLbl.getStyleClass().add("script-card-meta");

            VBox box = new VBox(3.0, row1, descLbl, fileLbl, metaLbl);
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
