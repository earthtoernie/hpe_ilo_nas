package com.earthtoernie.nas.gui.controller;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.PowerAction;
import com.earthtoernie.ilo.model.SensorReading;
import com.earthtoernie.ilo.model.UnlockState;
import com.earthtoernie.ilo.redfish.RedfishParser;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.SecretStore;
import com.earthtoernie.ilo.secrets.StoredSecretStatus;
import com.earthtoernie.ilo.ssh.VspListener;
import com.earthtoernie.nas.gui.view.ToastManager;
import com.earthtoernie.nas.gui.view.ViewFactory;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainWindowController extends BaseController implements Initializable {
    private static final Logger log = LoggerFactory.getLogger(MainWindowController.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final String[] CARD_STATE_CLASSES = {
            "pipeline-card-idle", "pipeline-card-active", "pipeline-card-prompt", "pipeline-card-ok", "pipeline-card-error"
    };
    private static final String[] BUTTON_STYLE_CLASSES = {
            "primary-action-button", "warning-action-button", "secondary-action-button", "danger-action-button"
    };

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObservableList<SensorReading> sensorReadings = FXCollections.observableArrayList();
    private final AtomicBoolean vspTaskRunning = new AtomicBoolean(false);
    private final AtomicBoolean nasSshConnecting = new AtomicBoolean(false);
    private final Map<SecretKey, Boolean> storedInVaultMap = new EnumMap<>(SecretKey.class);
    private final List<String> sshCommandHistory = new ArrayList<>();
    private int sshHistoryIndex = 0;

    private volatile AtomicBoolean currentCancelFlag = new AtomicBoolean(false);
    private Timeline autoRefreshTimeline;

    private NasConfig currentConfig = NasConfig.defaults();
    private NasCredentials currentCredentials = NasCredentials.empty();

    // Live pipeline state
    private NasStatus latestStatus;
    private RedfishParser.ServiceRootInfo latestProbe;
    private String lastRedfishError;
    private UnlockState currentVspState = UnlockState.IDLE;
    private boolean diskUnlockedConfirmed = false;
    private boolean shuttingDown = false;

    // Top Sequential Pipeline Status Bar (Steps 1 -> 4 + Refresh)
    @FXML private VBox step1Card;
    @FXML private Label step1Badge;
    @FXML private Label step1StateLabel;
    @FXML private Label step1DetailLabel;
    @FXML private Button step1ActionButton;

    @FXML private VBox step2Card;
    @FXML private Label step2Badge;
    @FXML private Label step2StateLabel;
    @FXML private Label step2DetailLabel;
    @FXML private Button step2ActionButton;

    @FXML private VBox step3Card;
    @FXML private Label step3Badge;
    @FXML private Label step3StateLabel;
    @FXML private Label step3DetailLabel;
    @FXML private Button step3ActionButton;

    @FXML private VBox step4Card;
    @FXML private Label step4Badge;
    @FXML private Label step4StateLabel;
    @FXML private Label step4DetailLabel;
    @FXML private Button step4ActionButton;

    @FXML private Button refreshButton;
    @FXML private ToggleButton autoRefreshToggle;
    @FXML private Button cancelButton;
    @FXML private Label workflowPhaseLabel;
    @FXML private Label hardwareSummaryLabel;
    @FXML private ProgressBar workflowProgressBar;

    // Sidebar summary cards & quick tools
    @FXML private Label keyringStatusLabel;
    @FXML private Button quickTipsButton;
    @FXML private Label frontNasSshTipLabel;
    @FXML private Label frontIloSshTipLabel;
    @FXML private Label summaryUrlLabel;
    @FXML private Label summaryUserLabel;
    @FXML private Label summarySshTargetLabel;
    @FXML private Label summaryNasTargetLabel;
    @FXML private Label summaryTlsLabel;
    @FXML private Label summaryIloAuthBadge;
    @FXML private Label summarySshAuthBadge;
    @FXML private Label summaryDmCryptBadge;
    @FXML private Label summaryNasSshBadge;
    @FXML private Label summaryVaultCountLabel;
    @FXML private Button manageSecretsButton;
    @FXML private Button inspectVaultButton;
    @FXML private Button openScriptRunnerButton;
    @FXML private Button autoStartAllButton;
    @FXML private Button probeButton;
    @FXML private Button testSshButton;
    @FXML private Menu discoveredScriptsSubMenu;
    @FXML private Menu localDesktopScriptsSubMenu;

    // Center Tabs
    @FXML private TabPane mainTabPane;
    @FXML private Tab vspConsoleTab;
    @FXML private Tab nasSshTab;

    // Tab 0: VSP Console
    @FXML private TextArea consoleTextArea;
    @FXML private TextField manualInputField;
    @FXML private Button sendManualInputButton;
    @FXML private Button forceSendPassphraseButton;

    // Tab 1: Interactive NAS OS SSH Terminal
    @FXML private Label nasTerminalStatusLabel;
    @FXML private Button nasTerminalConnectButton;
    @FXML private Button nasTerminalCtrlCButton;
    @FXML private Button nasTerminalDisconnectButton;
    @FXML private TextArea nasTerminalTextArea;
    @FXML private TextField nasCommandField;
    @FXML private PasswordField nasHiddenCommandField;
    @FXML private ToggleButton nasHiddenInputToggle;
    @FXML private Button sendNasCommandButton;

    // Tab 2: Sensors
    @FXML private TableView<SensorReading> sensorsTableView;
    @FXML private TableColumn<SensorReading, String> sensorCategoryCol;
    @FXML private TableColumn<SensorReading, String> sensorNameCol;
    @FXML private TableColumn<SensorReading, String> sensorReadingCol;
    @FXML private TableColumn<SensorReading, String> sensorStatusCol;

    // Tab 3: System details
    @FXML private Label detailModelLabel;
    @FXML private Label detailIloVersionLabel;
    @FXML private Label detailBiosLabel;
    @FXML private Label detailSerialLabel;
    @FXML private Label detailHostNameLabel;
    @FXML private Label detailKeyringLabel;
    @FXML private Label detailConfigPathLabel;

    public MainWindowController(NasManagerService nasManagerService, ViewFactory viewFactory, String fxmlName) {
        super(nasManagerService, viewFactory, fxmlName);
    }

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        setupKeyringBadge();
        setupSensorsTable();
        setupNasTerminalControls();

        detailConfigPathLabel.setText(getNasManagerService().getConfigStore().getConfigFile().toString());
        appendLog("HPE iLO NAS Manager ready. Vault backend: " + getNasManagerService().getSecretStore().backendName());
        if (getViewFactory() != null) {
            getViewFactory().getScriptRunnerWindow().setOnScriptsUpdatedCallback(this::rebuildDiscoveredScriptsMenus);
        }

        refreshPipelineBar();
        loadConfigAndSecrets(true);
    }

    private void setupKeyringBadge() {
        SecretStore store = getNasManagerService().getSecretStore();
        keyringStatusLabel.setText("Vault: " + store.backendName());
        detailKeyringLabel.setText(store.backendName());
        keyringStatusLabel.getStyleClass().removeAll("keyring-badge", "keyring-badge-warn");
        keyringStatusLabel.getStyleClass().add(store.isPersistent() ? "keyring-badge" : "keyring-badge-warn");
    }

    private void setupSensorsTable() {
        sensorCategoryCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().category()));
        sensorNameCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().name()));
        sensorReadingCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().reading()));
        sensorStatusCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().status()));
        sensorsTableView.setItems(sensorReadings);
    }

    private void setupNasTerminalControls() {
        nasCommandField.visibleProperty().bind(nasHiddenInputToggle.selectedProperty().not());
        nasCommandField.managedProperty().bind(nasHiddenInputToggle.selectedProperty().not());
        nasHiddenCommandField.visibleProperty().bind(nasHiddenInputToggle.selectedProperty());
        nasHiddenCommandField.managedProperty().bind(nasHiddenInputToggle.selectedProperty());

        nasHiddenInputToggle.selectedProperty().addListener((obs, wasMasked, isMasked) -> {
            if (isMasked) {
                nasHiddenCommandField.setText(nasCommandField.getText());
                nasCommandField.clear();
                Platform.runLater(nasHiddenCommandField::requestFocus);
            } else {
                nasHiddenCommandField.clear();
                Platform.runLater(nasCommandField::requestFocus);
            }
        });

        nasCommandField.setOnKeyPressed(ev -> {
            if (sshCommandHistory.isEmpty()) {
                return;
            }
            if (ev.getCode() == KeyCode.UP) {
                sshHistoryIndex = Math.max(0, sshHistoryIndex - 1);
                nasCommandField.setText(sshCommandHistory.get(sshHistoryIndex));
                nasCommandField.positionCaret(nasCommandField.getText().length());
                ev.consume();
            } else if (ev.getCode() == KeyCode.DOWN) {
                sshHistoryIndex = Math.min(sshCommandHistory.size(), sshHistoryIndex + 1);
                String next = sshHistoryIndex < sshCommandHistory.size() ? sshCommandHistory.get(sshHistoryIndex) : "";
                nasCommandField.setText(next);
                nasCommandField.positionCaret(next.length());
                ev.consume();
            }
        });
    }

    private void loadConfigAndSecrets(boolean initialStartup) {
        NasManagerService svc = getNasManagerService();
        executor.submit(() -> {
            try {
                NasManagerService.LoadedProfileState state = svc.loadProfileState();
                NasConfig cfg = state.config();
                NasCredentials creds = state.credentials();
                List<StoredSecretStatus> statuses = state.statuses();

                Platform.runLater(() -> {
                    this.currentConfig = cfg.withTargets(
                            creds.connectionUrl(), creds.iloUsername(), creds.nasOsHost(), creds.nasOsUsername());
                    this.currentCredentials = creds;
                    autoRefreshToggle.setSelected(this.currentConfig.autoRefreshEnabled());

                    updateStoredStatuses(statuses);
                    refreshSidebarSummary();
                    refreshPipelineBar();

                    long storedCount = statuses.stream().filter(StoredSecretStatus::stored).count();
                    if (storedCount > 0) {
                        appendLog("Loaded " + storedCount + " stored item(s) from " + svc.getSecretStore().backendName() + ".");
                    } else if (initialStartup) {
                        appendLog("Tip: Open 'Secrets -> Manage Connection & Secrets...' (Ctrl+K) to configure iLO, disk unlock, and NAS OS SSH.");
                    }

                    if (this.currentConfig.autoRefreshEnabled()) {
                        startAutoRefresh(this.currentConfig.autoRefreshIntervalSeconds());
                    }

                    refreshAllPipelineStatesAsync(false);
                    refreshHostScriptsMenuAction(null);
                });
            } catch (Exception e) {
                log.warn("Could not load config/secrets: {}", e.getMessage());
                Platform.runLater(() -> {
                    refreshSidebarSummary();
                    refreshPipelineBar();
                    appendLog("Warning: could not read from vault: " + e.getMessage());
                });
            }
        });
    }

    private void onSecretsWindowApplied(NasConfig updatedConfig, NasCredentials updatedCredentials) {
        this.currentConfig = updatedConfig;
        this.currentCredentials = updatedCredentials;
        refreshVaultBadgesAsync();
        refreshPipelineBar();
        appendLog("Updated connection & secrets (" + updatedCredentials.target().redfishBaseUrl() + ").");
        refreshAllPipelineStatesAsync(false);
    }

    private void refreshVaultBadgesAsync() {
        NasConfig cfg = this.currentConfig;
        executor.submit(() -> {
            List<StoredSecretStatus> statuses = getNasManagerService().inspectStoredSecrets(cfg);
            Platform.runLater(() -> {
                updateStoredStatuses(statuses);
                refreshSidebarSummary();
            });
        });
    }

    private void updateStoredStatuses(List<StoredSecretStatus> statuses) {
        storedInVaultMap.clear();
        int count = 0;
        for (StoredSecretStatus s : statuses) {
            storedInVaultMap.put(s.key(), s.stored());
            if (s.stored()) {
                count++;
            }
        }
        summaryVaultCountLabel.setText(count + " of " + statuses.size() + " items stored in Keyring");
    }

    private String fallbackRedfishHostName() {
        return latestStatus != null ? latestStatus.hostName() : "";
    }

    private void refreshSidebarSummary() {
        IloTarget target = currentCredentials.target().isEmpty()
                ? currentConfig.target()
                : currentCredentials.target();
        String user = !currentCredentials.iloUsername().isBlank()
                ? currentCredentials.iloUsername()
                : currentConfig.iloUsername();
        String nasHost = currentCredentials.effectiveNasHost(currentConfig, fallbackRedfishHostName());
        String nasUser = currentCredentials.effectiveNasUsername(currentConfig);

        String displayUrl = target.isEmpty() ? "Not configured" : target.redfishBaseUrl();
        String iloSshHost = target.isEmpty() ? "ilo.localdomain" : target.sshHost();
        String tipNasHost = nasHost.isBlank() ? "nas.localdomain" : nasHost;
        frontNasSshTipLabel.setText("Host: ssh " + nasUser + "@" + tipNasHost);
        frontIloSshTipLabel.setText("iLO:  ssh " + (user.isBlank() ? "Administrator" : user) + "@" + iloSshHost);
        summaryUrlLabel.setText(displayUrl);
        summaryUserLabel.setText(user.isBlank() ? "—" : user);
        summarySshTargetLabel.setText(target.isEmpty() ? "—" : target.sshHost() + ":" + currentConfig.sshPort());
        summaryNasTargetLabel.setText(nasHost.isBlank()
                ? nasUser + "@(host not set)"
                : nasUser + "@" + nasHost + ":" + currentConfig.nasOsSshPort());
        summaryTlsLabel.setText(currentConfig.trustSelfSignedTls()
                ? "TLS: Self-signed certificate trusted"
                : "TLS: Strict CA certificate check");

        // 1. iLO / Redfish badge
        if (target.isEmpty() || user.isBlank()) {
            summaryIloAuthBadge.setText("Not Set");
            applyPillStyle(summaryIloAuthBadge, "pill-missing");
        } else if (!currentCredentials.hasIloPassword()) {
            summaryIloAuthBadge.setText("No Password");
            applyPillStyle(summaryIloAuthBadge, "pill-warn");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.ILO_PASSWORD))) {
            summaryIloAuthBadge.setText("In Keyring");
            applyPillStyle(summaryIloAuthBadge, "pill-saved");
        } else {
            summaryIloAuthBadge.setText("Session");
            applyPillStyle(summaryIloAuthBadge, "pill-warn");
        }

        // 2. iLO SSH / VSP badge
        if (!currentCredentials.isSshConfigured(currentConfig)) {
            summarySshAuthBadge.setText("Incomplete");
            applyPillStyle(summarySshAuthBadge, "pill-missing");
        } else {
            switch (currentConfig.sshAuthMethod()) {
                case SSH_KEY_STORED -> {
                    boolean stored = Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.SSH_PRIVATE_KEY));
                    summarySshAuthBadge.setText(stored ? "Key in Vault" : "Key (Session)");
                    applyPillStyle(summarySshAuthBadge, stored ? "pill-saved" : "pill-warn");
                }
                case SSH_KEY_FILE -> {
                    summarySshAuthBadge.setText("Key File");
                    applyPillStyle(summarySshAuthBadge, "pill-saved");
                }
                case SSH_KEY_AGENT -> {
                    boolean hasSock = System.getenv("SSH_AUTH_SOCK") != null && !System.getenv("SSH_AUTH_SOCK").isBlank();
                    summarySshAuthBadge.setText(hasSock ? "ssh-agent" : "No Agent");
                    applyPillStyle(summarySshAuthBadge, hasSock ? "pill-saved" : "pill-warn");
                }
                case PASSWORD -> {
                    summarySshAuthBadge.setText("Password");
                    applyPillStyle(summarySshAuthBadge, "pill-saved");
                }
            }
        }

        // 3. Disk Unlock badge
        if (!currentCredentials.hasDmCryptPassphrase()) {
            summaryDmCryptBadge.setText("Prompt on Run");
            applyPillStyle(summaryDmCryptBadge, "pill-neutral");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.DMCRYPT_PASSPHRASE))) {
            summaryDmCryptBadge.setText("In Keyring");
            applyPillStyle(summaryDmCryptBadge, "pill-saved");
        } else {
            summaryDmCryptBadge.setText("Session");
            applyPillStyle(summaryDmCryptBadge, "pill-warn");
        }

        // 4. NAS OS SSH badge
        if (nasHost.isBlank()) {
            summaryNasSshBadge.setText("Host Not Set");
            applyPillStyle(summaryNasSshBadge, "pill-neutral");
        } else if (!currentCredentials.isNasSshConfigured(currentConfig, fallbackRedfishHostName())) {
            summaryNasSshBadge.setText("Auth Needed");
            applyPillStyle(summaryNasSshBadge, "pill-warn");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.NAS_SSH_HOST))) {
            summaryNasSshBadge.setText("In Keyring");
            applyPillStyle(summaryNasSshBadge, "pill-saved");
        } else {
            summaryNasSshBadge.setText("Ready");
            applyPillStyle(summaryNasSshBadge, "pill-saved");
        }
    }

    /**
     * Renders the 4-stage sequential top pipeline bar based on live Redfish, VSP, and NAS OS SSH state.
     */
    private void refreshPipelineBar() {
        NasManagerService svc = getNasManagerService();
        IloTarget iloTarget = currentCredentials.target().isEmpty() ? currentConfig.target() : currentCredentials.target();
        String nasHost = currentCredentials.effectiveNasHost(currentConfig, fallbackRedfishHostName());
        String nasUser = currentCredentials.effectiveNasUsername(currentConfig);
        boolean sshConnected = svc.isNasOsSshConnected();
        boolean vspWaitingPrompt = svc.isVspWaitingAtUnlockPrompt() || currentVspState == UnlockState.PROMPTED_FOR_UNLOCK;
        boolean anyBusy = vspTaskRunning.get() || nasSshConnecting.get();

        cancelButton.setDisable(!vspTaskRunning.get());

        // --- STEP 1: iLO / Redfish BMC ---
        if (iloTarget.isEmpty()) {
            setCardStyle(step1Card, "pipeline-card-error");
            setPill(step1Badge, "SETUP", "pill-missing");
            step1StateLabel.setText("NOT CONFIGURED");
            step1DetailLabel.setText("Set iLO URL & credentials");
            setStepButton(step1ActionButton, "Configure iLO...", "primary-action-button", false);
        } else if (lastRedfishError != null) {
            setCardStyle(step1Card, "pipeline-card-error");
            setPill(step1Badge, "OFFLINE", "pill-missing");
            step1StateLabel.setText("UNREACHABLE / AUTH ERR");
            step1DetailLabel.setText(truncate(lastRedfishError, 34));
            setStepButton(step1ActionButton, currentCredentials.hasIloPassword() ? "Retry iLO" : "Configure iLO...",
                    "secondary-action-button", false);
        } else if (latestStatus != null) {
            boolean warnHealth = !"OK".equalsIgnoreCase(latestStatus.health()) && !"Unknown".equalsIgnoreCase(latestStatus.health());
            setCardStyle(step1Card, warnHealth ? "pipeline-card-prompt" : "pipeline-card-ok");
            setPill(step1Badge, "HEALTH " + latestStatus.health().toUpperCase(), warnHealth ? "pill-warn" : "pill-saved");
            step1StateLabel.setText("ILO ONLINE");
            String watts = (latestStatus.powerConsumedWatts() != null && latestStatus.powerConsumedWatts() > 0.0)
                    ? String.format(" · %.0f W", latestStatus.powerConsumedWatts())
                    : "";
            step1DetailLabel.setText(latestStatus.iloVersion() + watts);
            setStepButton(step1ActionButton, "Check iLO", "secondary-action-button", false);
        } else if (latestProbe != null) {
            setCardStyle(step1Card, "pipeline-card-prompt");
            setPill(step1Badge, "NO AUTH", "pill-warn");
            step1StateLabel.setText("PROBED (ADD PASS)");
            step1DetailLabel.setText(latestProbe.iloVersion() + " · set Redfish password");
            setStepButton(step1ActionButton, "Set iLO Password...", "warning-action-button", false);
        } else {
            setCardStyle(step1Card, "pipeline-card-idle");
            setPill(step1Badge, "IDLE", "pill-neutral");
            step1StateLabel.setText("AWAITING CHECK");
            step1DetailLabel.setText(iloTarget.redfishBaseUrl());
            setStepButton(step1ActionButton, "Connect iLO", "secondary-action-button", false);
        }

        // --- STEP 2: Server Power & BIOS POST ---
        boolean poweredOn = latestStatus != null && latestStatus.isPoweredOn();
        boolean poweredOff = latestStatus != null && latestStatus.isPoweredOff();
        boolean finishedPost = poweredOn && latestStatus.isFinishedPost();

        if (shuttingDown) {
            setCardStyle(step2Card, "pipeline-card-active");
            setPill(step2Badge, "STOPPING", "pill-active");
            step2StateLabel.setText("SHUTTING DOWN...");
            step2DetailLabel.setText("Waiting for system power off");
            setStepButton(step2ActionButton, "Force Power Off", "danger-action-button", false);
        } else if (currentVspState == UnlockState.POWERING_ON) {
            setCardStyle(step2Card, "pipeline-card-active");
            setPill(step2Badge, "STARTING", "pill-active");
            step2StateLabel.setText("POWERING ON...");
            step2DetailLabel.setText("Sending power-on command");
            setStepButton(step2ActionButton, "Powering On...", "secondary-action-button", true);
        } else if (poweredOn && !finishedPost) {
            setCardStyle(step2Card, "pipeline-card-prompt");
            setPill(step2Badge, "IN POST", "pill-warn");
            step2StateLabel.setText("BIOS POSTING...");
            step2DetailLabel.setText("POST: " + latestStatus.postState());
            setStepButton(step2ActionButton, "Force Power Off", "danger-action-button", false);
        } else if (poweredOn) {
            setCardStyle(step2Card, "pipeline-card-ok");
            setPill(step2Badge, "ON", "pill-saved");
            step2StateLabel.setText("POWERED ON");
            step2DetailLabel.setText("POST: " + latestStatus.postState());
            setStepButton(step2ActionButton, "Force Power Off", "danger-action-button", false);
        } else if (poweredOff) {
            setCardStyle(step2Card, "pipeline-card-idle");
            setPill(step2Badge, "OFF", "pill-neutral");
            step2StateLabel.setText("POWERED OFF");
            step2DetailLabel.setText("Press Power On to boot server");
            setStepButton(step2ActionButton, "Power On", "primary-action-button", anyBusy);
        } else {
            setCardStyle(step2Card, "pipeline-card-idle");
            setPill(step2Badge, "UNKNOWN", "pill-neutral");
            step2StateLabel.setText("POWER UNKNOWN");
            step2DetailLabel.setText("Refresh or click Power On");
            setStepButton(step2ActionButton, "Power On", "primary-action-button", anyBusy);
        }

        // --- STEP 3: Pre-Boot Initial OS Boot LUKS Unlock via iLO VSP (Contra-action: Shutdown Whole System) ---
        if (diskUnlockedConfirmed || sshConnected) {
            setCardStyle(step3Card, "pipeline-card-ok");
            setPill(step3Badge, "UNLOCKED", "pill-saved");
            step3StateLabel.setText("OS BOOT UNLOCKED");
            step3DetailLabel.setText("OS running · contra: shutdown");
            setStepButton(step3ActionButton, "Shutdown System", "danger-action-button", shuttingDown);
        } else if (currentVspState == UnlockState.SENDING_PASSPHRASE
                || currentVspState == UnlockState.WAITING_LOGIN
                || currentVspState == UnlockState.DETACHING_VSP) {
            setCardStyle(step3Card, "pipeline-card-active");
            setPill(step3Badge, "UNLOCKING", "pill-active");
            step3StateLabel.setText("UNLOCKING OS LUKS...");
            step3DetailLabel.setText("Waiting for OS 'login:' / sshd");
            setStepButton(step3ActionButton, "Unlocking...", "secondary-action-button", true);
        } else if (vspWaitingPrompt) {
            // YELLOW STATE: VSP hit initial OS LUKS prompt and is waiting for user button press!
            setCardStyle(step3Card, "pipeline-card-prompt");
            setPill(step3Badge, "PROMPTED", "pill-warn");
            step3StateLabel.setText("PROMPTED: OS LUKS");
            step3DetailLabel.setText("iLO VSP ready — press Unlock");
            setStepButton(step3ActionButton, "Unlock Boot LUKS", "warning-action-button", false);
        } else if (vspTaskRunning.get()) {
            setCardStyle(step3Card, "pipeline-card-active");
            setPill(step3Badge, "WATCHING VSP", "pill-active");
            step3StateLabel.setText("WATCHING ILO VSP...");
            step3DetailLabel.setText("Streaming COM1 for OS LUKS prompt");
            setStepButton(step3ActionButton, "Watching VSP...", "secondary-action-button", true);
        } else if (poweredOn && finishedPost && !shuttingDown) {
            // YELLOW STATE: Hardware finished POST and OS SSH is not up yet -> sitting at pre-boot OS LUKS!
            setCardStyle(step3Card, "pipeline-card-prompt");
            setPill(step3Badge, "PRE-BOOT", "pill-warn");
            step3StateLabel.setText("INITIAL LUKS READY");
            step3DetailLabel.setText("POST complete — unlock via iLO VSP");
            setStepButton(step3ActionButton, "Unlock Boot LUKS", "warning-action-button", false);
        } else if (poweredOn && !shuttingDown) {
            setCardStyle(step3Card, "pipeline-card-active");
            setPill(step3Badge, "PRE-BOOT", "pill-active");
            step3StateLabel.setText("AWAITING POST -> VSP");
            step3DetailLabel.setText("Attach VSP to catch OS LUKS prompt");
            setStepButton(step3ActionButton, "Watch VSP", "secondary-action-button", false);
        } else {
            setCardStyle(step3Card, "pipeline-card-idle");
            setPill(step3Badge, "LOCKED", "pill-neutral");
            step3StateLabel.setText("OS BOOT LOCKED");
            step3DetailLabel.setText("Power on server in Step 2 first");
            boolean allowWithoutRedfish = latestStatus == null && currentCredentials.isSshConfigured(currentConfig);
            setStepButton(step3ActionButton, "Unlock Boot LUKS", "secondary-action-button", !allowWithoutRedfish);
        }

        // --- STEP 4: Booted NAS OS SSH Login as Administrator (for OS admin & secondary NAS disks) ---
        String targetLabel = nasHost.isBlank() ? nasUser + "@(set NAS host)" : nasUser + "@" + nasHost;
        if (sshConnected) {
            setCardStyle(step4Card, "pipeline-card-ok");
            setPill(step4Badge, "LOGGED IN", "pill-saved");
            step4StateLabel.setText("NAS SSH CONNECTED");
            step4DetailLabel.setText(svc.getNasSshSession().getConnectedEndpoint());
            setStepButton(step4ActionButton, "Disconnect SSH", "danger-action-button", false);
        } else if (nasSshConnecting.get()) {
            setCardStyle(step4Card, "pipeline-card-active");
            setPill(step4Badge, "CONNECTING", "pill-active");
            step4StateLabel.setText("LOGGING IN...");
            step4DetailLabel.setText(targetLabel);
            setStepButton(step4ActionButton, "Connecting...", "secondary-action-button", true);
        } else if (diskUnlockedConfirmed && !shuttingDown) {
            // YELLOW STATE: Initial OS boot LUKS is unlocked; ready for post-boot NAS SSH login!
            setCardStyle(step4Card, "pipeline-card-prompt");
            setPill(step4Badge, "LOGIN READY", "pill-warn");
            step4StateLabel.setText("OS BOOTED · SSH READY");
            step4DetailLabel.setText("Login as " + nasUser + " (admin / data disks)");
            setStepButton(step4ActionButton, "SSH Login", "warning-action-button", false);
        } else {
            setCardStyle(step4Card, "pipeline-card-idle");
            setPill(step4Badge, "OFFLINE", "pill-neutral");
            step4StateLabel.setText("AWAITING OS BOOT");
            step4DetailLabel.setText(targetLabel);
            setStepButton(step4ActionButton, "SSH Login", "secondary-action-button", true);
        }

        // Sync VSP & NAS SSH Terminal buttons
        forceSendPassphraseButton.setDisable(!svc.isVspConnected());
        nasTerminalConnectButton.setDisable(sshConnected || nasSshConnecting.get());
        nasTerminalCtrlCButton.setDisable(!sshConnected);
        nasTerminalDisconnectButton.setDisable(!sshConnected);
    }

    private static void setCardStyle(VBox card, String stateClass) {
        card.getStyleClass().removeAll(CARD_STATE_CLASSES);
        card.getStyleClass().add(stateClass);
    }

    private static void setStepButton(Button btn, String text, String styleClass, boolean disabled) {
        btn.setText(text);
        btn.setDisable(disabled);
        btn.getStyleClass().removeAll(BUTTON_STYLE_CLASSES);
        btn.getStyleClass().add(styleClass);
    }

    private static void setPill(Label label, String text, String styleClass) {
        label.setText(text);
        applyPillStyle(label, styleClass);
    }

    private static void applyPillStyle(Label label, String styleClass) {
        label.getStyleClass().removeAll("pill-saved", "pill-warn", "pill-active", "pill-missing", "pill-neutral");
        label.getStyleClass().add(styleClass);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    // --- Sequential Pipeline Card Button Actions ---

    @FXML
    void step1Action(ActionEvent event) {
        IloTarget target = currentCredentials.target().isEmpty() ? currentConfig.target() : currentCredentials.target();
        if (target.isEmpty() || !currentCredentials.hasIloPassword()) {
            openSecretsWindowAction(null);
            return;
        }
        refreshStatusAction(event);
    }

    @FXML
    void step2Action(ActionEvent event) {
        boolean poweredOn = latestStatus != null && latestStatus.isPoweredOn();
        if (poweredOn || shuttingDown) {
            forceOffAction(event);
        } else {
            powerOnAndWatchAction(event);
        }
    }

    @FXML
    void step3Action(ActionEvent event) {
        if (diskUnlockedConfirmed || getNasManagerService().isNasOsSshConnected()) {
            // Contra-action: shutdown the whole system!
            gracefulShutdownAction(event);
        } else if (latestStatus != null && latestStatus.isPoweredOn() && !latestStatus.isFinishedPost() && !vspTaskRunning.get()) {
            startVspPromptWatcher(false, false, false);
        } else {
            unlockDriveStepAction(event);
        }
    }

    @FXML
    void step4Action(ActionEvent event) {
        if (getNasManagerService().isNasOsSshConnected()) {
            disconnectNasSshAction(event);
        } else {
            connectNasSshAction(event);
        }
    }

    // --- Full Pipeline Refresh ---

    @FXML
    void refreshStatusAction(ActionEvent event) {
        refreshAllPipelineStatesAsync(event != null);
    }

    private void refreshAllPipelineStatesAsync(boolean interactive) {
        NasConfig cfg = this.currentConfig;
        NasCredentials creds = this.currentCredentials;
        IloTarget target = creds.target().isEmpty() ? cfg.target() : creds.target();

        if (target.isEmpty()) {
            if (interactive) {
                promptToOpenSecrets("iLO Connection URL Needed",
                        "Set your HPE iLO Connection URL and credentials in Connection & Secrets.");
            }
            refreshPipelineBar();
            return;
        }

        refreshButton.setDisable(true);
        workflowPhaseLabel.setText("Refreshing pipeline status...");

        executor.submit(() -> {
            NasManagerService svc = getNasManagerService();
            NasStatus fetchedStatus = null;
            RedfishParser.ServiceRootInfo probeInfo = null;
            String err = null;

            if (creds.hasIloPassword()) {
                try {
                    fetchedStatus = svc.fetchStatus(cfg, creds);
                } catch (Exception e) {
                    err = e.getMessage();
                }
            } else {
                try {
                    probeInfo = svc.probeIlo(target.redfishBaseUrl(), cfg.trustSelfSignedTls());
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }

            String redfishHost = fetchedStatus != null ? fetchedStatus.hostName() : "";
            boolean shouldProbeNasSsh = (fetchedStatus == null || (fetchedStatus.isPoweredOn() && fetchedStatus.isFinishedPost()))
                    && !creds.effectiveNasHost(cfg, redfishHost).isBlank();
            boolean nasSshReachable = shouldProbeNasSsh && svc.probeNasOsSsh(cfg, creds, redfishHost);

            NasStatus finalStatus = fetchedStatus;
            RedfishParser.ServiceRootInfo finalProbe = probeInfo;
            String finalErr = err;

            Platform.runLater(() -> {
                refreshButton.setDisable(false);
                this.lastRedfishError = finalErr;

                if (finalStatus != null) {
                    this.latestStatus = finalStatus;
                    applyTelemetryDetails(finalStatus);

                    if (!finalStatus.isPoweredOn()) {
                        this.shuttingDown = false;
                        this.diskUnlockedConfirmed = false;
                        if (svc.isNasOsSshConnected()) {
                            svc.disconnectNasOsSsh();
                        }
                    } else if (!finalStatus.isFinishedPost()) {
                        this.diskUnlockedConfirmed = false;
                    } else if (nasSshReachable) {
                        this.diskUnlockedConfirmed = true;
                    }

                    workflowPhaseLabel.setText("Updated at " + LocalTime.now().format(TIME_FMT)
                            + " — Power: " + finalStatus.powerState()
                            + ", POST: " + finalStatus.postState()
                            + (diskUnlockedConfirmed ? ", Drive: Unlocked" : ""));
                } else if (finalProbe != null) {
                    this.latestProbe = finalProbe;
                    if (nasSshReachable) {
                        this.diskUnlockedConfirmed = true;
                    }
                    hardwareSummaryLabel.setText(finalProbe.product() + " · " + finalProbe.iloVersion());
                    detailModelLabel.setText(finalProbe.product());
                    detailIloVersionLabel.setText(finalProbe.iloVersion() + " (Redfish " + finalProbe.redfishVersion() + ")");
                    workflowPhaseLabel.setText("Probed iLO (" + finalProbe.iloVersion() + ") — add iLO password for full telemetry");
                } else if (finalErr != null) {
                    workflowPhaseLabel.setText("iLO check failed: " + finalErr);
                    appendLog("Redfish check error: " + finalErr);
                    if (interactive) {
                        showError("iLO Status Check Failed", finalErr);
                    }
                }

                refreshSidebarSummary();
                refreshPipelineBar();
            });
        });
    }

    private void applyTelemetryDetails(NasStatus status) {
        String timeStr = status.fetchedAt().atZone(ZoneId.systemDefault()).toLocalTime().format(TIME_FMT);
        String watts = (status.powerConsumedWatts() != null && status.powerConsumedWatts() > 0.0)
                ? String.format(" · %.0f W", status.powerConsumedWatts())
                : "";
        hardwareSummaryLabel.setText(status.model() + " · " + status.iloVersion() + watts + " · Updated " + timeStr);

        sensorReadings.setAll(status.sensors());

        detailModelLabel.setText(status.manufacturer() + " " + status.model());
        detailIloVersionLabel.setText(status.iloVersion());
        detailBiosLabel.setText(status.biosVersion());
        detailSerialLabel.setText(status.serialNumber());
        String configuredNasHost = currentCredentials.effectiveNasHost(currentConfig, "");
        String hostDisplay = !status.hostName().isBlank()
                ? status.hostName()
                : (!configuredNasHost.isBlank() ? configuredNasHost + " (configured)" : "—");
        detailHostNameLabel.setText(hostDisplay);
    }

    // --- Step 2 Action: Power On & Watch VSP Until Unlock Prompt ---

    @FXML
    void powerOnAndWatchAction(ActionEvent event) {
        NasConfig cfg = this.currentConfig;
        NasCredentials creds = this.currentCredentials;

        if (!creds.hasConnectionTarget()) {
            promptToOpenSecrets("iLO Connection Required",
                    "Configure your iLO Connection URL and Username in Connection & Secrets first.");
            return;
        }
        if (!creds.hasIloPassword() && !creds.isSshConfigured(cfg)) {
            promptToOpenSecrets("iLO Credentials Required",
                    "Configure your iLO Redfish Password (and iLO SSH credentials for VSP) in Connection & Secrets.");
            return;
        }

        mainTabPane.getSelectionModel().select(vspConsoleTab);
        this.shuttingDown = false;
        this.diskUnlockedConfirmed = false;

        if (creds.hasIloPassword()) {
            this.currentVspState = UnlockState.POWERING_ON;
            workflowPhaseLabel.setText("Sending Redfish Power On...");
            workflowProgressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            refreshPipelineBar();

            executor.submit(() -> {
                try {
                    getNasManagerService().sendPowerAction(cfg, creds, PowerAction.ON);
                    Platform.runLater(() -> {
                        appendLog("Redfish Power On accepted — monitoring BIOS POST & VSP...");
                        refreshAllPipelineStatesAsync(false);
                        monitorBootPostProgress();
                        if (creds.isSshConfigured(cfg)) {
                            startVspPromptWatcher(false, false, true);
                        } else {
                            this.currentVspState = UnlockState.IDLE;
                            workflowProgressBar.setProgress(0.0);
                            refreshPipelineBar();
                        }
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> {
                        this.currentVspState = UnlockState.IDLE;
                        workflowProgressBar.setProgress(0.0);
                        workflowPhaseLabel.setText("Power On failed: " + e.getMessage());
                        appendLog("Power On failed: " + e.getMessage());
                        refreshPipelineBar();
                        showError("Power On Failed", e.getMessage());
                    });
                }
            });
        } else {
            // Fallback: power on over iLO SSH CLI and watch VSP
            startVspPromptWatcher(true, false, false);
        }
    }

    private void monitorBootPostProgress() {
        executor.submit(() -> {
            for (int i = 0; i < 45; i++) {
                try {
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                NasStatus st = this.latestStatus;
                if (shuttingDown || (st != null && st.isPoweredOn() && st.isFinishedPost())) {
                    return;
                }
                Platform.runLater(() -> refreshAllPipelineStatesAsync(false));
            }
        });
    }

    private void startVspPromptWatcher(boolean powerOnViaSsh, boolean probeSilentPrompt, boolean suppressErrorDialog) {
        if (!vspTaskRunning.compareAndSet(false, true)) {
            return;
        }
        NasConfig cfg = this.currentConfig;
        NasCredentials creds = this.currentCredentials;
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        this.currentCancelFlag = cancelFlag;

        mainTabPane.getSelectionModel().select(vspConsoleTab);
        appendLog("=== Attaching iLO VSP Console (" + cfg.sshAuthMethod().getDisplayName() + ") ===");
        refreshPipelineBar();

        VspListener listener = createPipelineVspListener();

        executor.submit(() -> {
            try {
                boolean unlocked = getNasManagerService().watchVspForPrompt(
                        cfg, creds, powerOnViaSsh, probeSilentPrompt, listener, cancelFlag
                );
                Platform.runLater(() -> onVspWorkflowFinished(unlocked));
            } catch (Exception e) {
                log.error("VSP session error", e);
                Platform.runLater(() -> {
                    this.currentVspState = UnlockState.FAILED;
                    vspTaskRunning.set(false);
                    workflowProgressBar.setProgress(0.0);
                    workflowPhaseLabel.setText("VSP note: " + e.getMessage());
                    appendLog("VSP ERROR: " + e.getMessage()
                            + " (check Section 2 'iLO SSH' in Connection & Secrets)");
                    refreshPipelineBar();
                    if (!suppressErrorDialog) {
                        showError("iLO VSP Error", e.getMessage());
                    }
                });
            } finally {
                vspTaskRunning.set(false);
                Platform.runLater(this::refreshPipelineBar);
            }
        });
    }

    // --- Step 3 Action: Unlock Main Drive (dm_crypt) ---

    @FXML
    void unlockDriveStepAction(ActionEvent event) {
        if (!currentCredentials.hasConnectionTarget() || !currentCredentials.isSshConfigured(currentConfig)) {
            promptToOpenSecrets("iLO SSH / VSP Credentials Needed",
                    "Configure your iLO Connection URL, Username, and Section 2 iLO SSH credentials to unlock via VSP.");
            return;
        }

        String passphrase = obtainDmCryptPassphraseOrPrompt();
        if (passphrase == null || passphrase.isEmpty()) {
            return;
        }

        mainTabPane.getSelectionModel().select(vspConsoleTab);

        // Case 1: VSP is already attached and waiting at 'unlock disk dm_crypt-0:' -> deliver immediately!
        if (getNasManagerService().submitUnlockPassphraseToActiveVsp(passphrase)) {
            appendLog("Submitted dm_crypt passphrase to active VSP session.");
            refreshPipelineBar();
            return;
        }

        // Case 2: VSP is not attached yet -> attach VSP, refresh silent prompt if needed, send passphrase & wait for 'login:'
        if (!vspTaskRunning.compareAndSet(false, true)) {
            return;
        }
        NasConfig cfgSnapshot = this.currentConfig;
        NasCredentials credsSnapshot = this.currentCredentials.withDmCryptPassphrase(passphrase);
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        this.currentCancelFlag = cancelFlag;

        appendLog("=== Attaching VSP to Unlock Main Drive (" + cfgSnapshot.sshAuthMethod().getDisplayName() + ") ===");
        refreshPipelineBar();

        VspListener listener = createPipelineVspListener();

        executor.submit(() -> {
            try {
                boolean unlocked = getNasManagerService().startAndUnlock(
                        cfgSnapshot, credsSnapshot, false, listener, cancelFlag
                );
                Platform.runLater(() -> onVspWorkflowFinished(unlocked));
            } catch (Exception e) {
                log.error("Disk unlock failed", e);
                Platform.runLater(() -> {
                    this.currentVspState = UnlockState.FAILED;
                    vspTaskRunning.set(false);
                    workflowProgressBar.setProgress(0.0);
                    workflowPhaseLabel.setText("Unlock failed: " + e.getMessage());
                    appendLog("UNLOCK ERROR: " + e.getMessage());
                    refreshPipelineBar();
                    showError("Disk Unlock Failed", e.getMessage());
                });
            } finally {
                vspTaskRunning.set(false);
                Platform.runLater(this::refreshPipelineBar);
            }
        });
    }

    // --- Unattended 1-Click Start & Unlock ---

    @FXML
    void startAndUnlockAction(ActionEvent event) {
        if (vspTaskRunning.get()) {
            return;
        }
        if (!currentCredentials.hasConnectionTarget() || !currentCredentials.isSshConfigured(currentConfig)) {
            promptToOpenSecrets("Credentials Needed",
                    "Configure your iLO URL, Username, and SSH authentication method in Connection & Secrets first.");
            return;
        }
        String passphrase = obtainDmCryptPassphraseOrPrompt();
        if (passphrase == null || passphrase.isEmpty()) {
            return;
        }
        if (!vspTaskRunning.compareAndSet(false, true)) {
            return;
        }

        mainTabPane.getSelectionModel().select(vspConsoleTab);
        this.shuttingDown = false;
        this.diskUnlockedConfirmed = false;

        NasConfig cfgSnapshot = this.currentConfig;
        NasCredentials credsSnapshot = this.currentCredentials.withDmCryptPassphrase(passphrase);
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        this.currentCancelFlag = cancelFlag;

        appendLog("=== Running Auto Start & Unlock (" + cfgSnapshot.sshAuthMethod().getDisplayName() + ") ===");
        refreshPipelineBar();

        VspListener listener = createPipelineVspListener();

        executor.submit(() -> {
            try {
                boolean unlocked = getNasManagerService().startAndUnlock(
                        cfgSnapshot, credsSnapshot, true, listener, cancelFlag
                );
                Platform.runLater(() -> onVspWorkflowFinished(unlocked));
            } catch (Exception e) {
                log.error("Auto Start & Unlock failed", e);
                Platform.runLater(() -> {
                    this.currentVspState = UnlockState.FAILED;
                    vspTaskRunning.set(false);
                    workflowProgressBar.setProgress(0.0);
                    workflowPhaseLabel.setText("Failed: " + e.getMessage());
                    appendLog("ERROR: " + e.getMessage());
                    refreshPipelineBar();
                    showError("NAS Start & Unlock Failed", e.getMessage());
                });
            } finally {
                vspTaskRunning.set(false);
                Platform.runLater(this::refreshPipelineBar);
            }
        });
    }

    private VspListener createPipelineVspListener() {
        return new VspListener() {
            @Override
            public void onStateChanged(UnlockState state, String detail) {
                Platform.runLater(() -> {
                    currentVspState = state;
                    if (state == UnlockState.UNLOCKED) {
                        diskUnlockedConfirmed = true;
                    }
                    workflowPhaseLabel.setText(detail != null && !detail.isBlank() ? detail : state.getLabel());
                    workflowProgressBar.setProgress(progressFor(state));
                    refreshPipelineBar();

                    // Periodically sync Redfish POST state when entering VSP or prompting
                    if ((state == UnlockState.WAITING_UNLOCK_PROMPT || state == UnlockState.PROMPTED_FOR_UNLOCK)
                            && currentCredentials.hasIloPassword()) {
                        refreshAllPipelineStatesAsync(false);
                    }
                });
            }

            @Override
            public void onConsoleText(String text) {
                Platform.runLater(() -> appendConsoleRaw(text));
            }

            @Override
            public void onLog(String message) {
                Platform.runLater(() -> appendLog(message));
            }
        };
    }

    private void onVspWorkflowFinished(boolean unlocked) {
        this.vspTaskRunning.set(false);
        if (unlocked) {
            this.diskUnlockedConfirmed = true;
            this.currentVspState = UnlockState.UNLOCKED;
            workflowProgressBar.setProgress(1.0);
            workflowPhaseLabel.setText("Drive unlocked & OS login prompt ready — press 'SSH Login' in Step 4!");
            if (currentCredentials.hasIloPassword()) {
                refreshAllPipelineStatesAsync(false);
            }
        } else {
            this.currentVspState = UnlockState.IDLE;
            workflowProgressBar.setProgress(0.0);
        }
        refreshPipelineBar();
    }

    private String obtainDmCryptPassphraseOrPrompt() {
        if (currentCredentials.hasDmCryptPassphrase()) {
            return currentCredentials.dmCryptPassphrase();
        }
        Optional<DmCryptPromptResult> prompted = promptForDmCryptPassphrase();
        if (prompted.isEmpty() || prompted.get().passphrase().isEmpty()) {
            return null;
        }
        DmCryptPromptResult res = prompted.get();
        this.currentCredentials = this.currentCredentials.withDmCryptPassphrase(res.passphrase());
        if (res.saveInKeyring()) {
            String pw = res.passphrase();
            executor.submit(() -> {
                getNasManagerService().getSecretStore().storeProfile(SecretKey.DMCRYPT_PASSPHRASE, pw);
                refreshVaultBadgesAsync();
            });
        } else {
            refreshSidebarSummary();
        }
        return res.passphrase();
    }

    // --- Step 4 Action: Interactive NAS OS SSH Login as Administrator ---

    @FXML
    void connectNasSshAction(ActionEvent event) {
        if (getNasManagerService().isNasOsSshConnected() || nasSshConnecting.get()) {
            mainTabPane.getSelectionModel().select(nasSshTab);
            return;
        }
        String fallbackHost = fallbackRedfishHostName();
        String nasHost = currentCredentials.effectiveNasHost(currentConfig, fallbackHost);
        if (nasHost.isBlank() || !currentCredentials.isNasSshConfigured(currentConfig, fallbackHost)) {
            promptToOpenSecrets("NAS OS SSH Credentials Needed",
                    "Configure Section 4 (NAS OS Host/IP, 'administrator' username, and SSH password/key) in Connection & Secrets.");
            return;
        }

        if (!nasSshConnecting.compareAndSet(false, true)) {
            return;
        }

        mainTabPane.getSelectionModel().select(nasSshTab);
        String user = currentCredentials.effectiveNasUsername(currentConfig);
        nasTerminalStatusLabel.setText("Connecting to " + user + "@" + nasHost + ":" + currentConfig.nasOsSshPort() + "...");
        workflowPhaseLabel.setText("Logging into NAS OS via SSH as " + user + "@" + nasHost + "...");
        refreshPipelineBar();

        NasConfig cfgSnapshot = this.currentConfig;
        NasCredentials credsSnapshot = this.currentCredentials;

        executor.submit(() -> {
            try {
                getNasManagerService().connectNasOsSsh(
                        cfgSnapshot,
                        credsSnapshot,
                        fallbackHost,
                        135,
                        output -> Platform.runLater(() -> appendNasTerminalRaw(output)),
                        statusMsg -> Platform.runLater(() -> {
                            nasTerminalStatusLabel.setText(statusMsg);
                            workflowPhaseLabel.setText(statusMsg);
                        }),
                        () -> Platform.runLater(() -> {
                            nasTerminalStatusLabel.setText("SSH session closed.");
                            appendNasTerminalRaw("\n[Disconnected from NAS SSH]\n");
                            refreshPipelineBar();
                        })
                );
                Platform.runLater(() -> {
                    nasSshConnecting.set(false);
                    this.diskUnlockedConfirmed = true;
                    String endpoint = getNasManagerService().getNasSshSession().getConnectedEndpoint();
                    nasTerminalStatusLabel.setText("Connected: " + endpoint
                            + " (" + cfgSnapshot.nasOsSshAuthMethod().getDisplayName() + ")");
                    workflowPhaseLabel.setText("Logged into NAS OS SSH (" + endpoint + ")");
                    appendLog("Connected NAS OS SSH terminal: " + endpoint);
                    refreshPipelineBar();
                    nasCommandField.requestFocus();
                });
            } catch (Exception e) {
                log.warn("NAS OS SSH login failed", e);
                Platform.runLater(() -> {
                    nasSshConnecting.set(false);
                    nasTerminalStatusLabel.setText("Connection failed: " + e.getMessage());
                    workflowPhaseLabel.setText("NAS SSH login failed");
                    appendLog("NAS SSH login failed: " + e.getMessage());
                    refreshPipelineBar();
                    showError("NAS OS SSH Login Failed", e.getMessage());
                });
            }
        });
    }

    @FXML
    void disconnectNasSshAction(ActionEvent event) {
        executor.submit(() -> {
            getNasManagerService().disconnectNasOsSsh();
            Platform.runLater(() -> {
                nasTerminalStatusLabel.setText("Disconnected from NAS SSH.");
                workflowPhaseLabel.setText("Disconnected NAS SSH session");
                refreshPipelineBar();
            });
        });
    }

    @FXML
    void sendNasCommandAction(ActionEvent event) {
        boolean masked = nasHiddenInputToggle.isSelected();
        String cmd = masked ? nasHiddenCommandField.getText() : nasCommandField.getText();
        if (cmd == null) {
            return;
        }
        if (masked) {
            nasHiddenCommandField.clear();
            nasHiddenInputToggle.setSelected(false);
        } else {
            nasCommandField.clear();
            if (!cmd.isBlank()) {
                sshCommandHistory.add(cmd);
                sshHistoryIndex = sshCommandHistory.size();
            }
        }

        executor.submit(() -> {
            try {
                getNasManagerService().getNasSshSession().sendCommand(cmd);
            } catch (IOException e) {
                Platform.runLater(() -> showError("NAS SSH Send Failed", e.getMessage()));
            }
        });
    }

    @FXML
    void sendNasCtrlCAction(ActionEvent event) {
        executor.submit(() -> {
            try {
                getNasManagerService().getNasSshSession().sendRaw("\u0003");
            } catch (IOException e) {
                Platform.runLater(() -> appendLog("Ctrl+C send failed: " + e.getMessage()));
            }
        });
    }

    @FXML
    void clearNasTerminalAction(ActionEvent event) {
        nasTerminalTextArea.clear();
    }

    private static final int MAX_CONSOLE_CHARS = 240_000;

    private void appendNasTerminalRaw(String text) {
        appendBounded(nasTerminalTextArea, text);
    }

    // --- Power & Contra-Actions (Shutdown System / Force Restart / Force Off) ---

    @FXML
    void gracefulShutdownAction(ActionEvent event) {
        sendRedfishPowerAction(PowerAction.GRACEFUL_SHUTDOWN);
    }

    @FXML
    void forceRestartAction(ActionEvent event) {
        sendRedfishPowerAction(PowerAction.FORCE_RESTART);
    }

    @FXML
    void forceOffAction(ActionEvent event) {
        sendRedfishPowerAction(PowerAction.FORCE_OFF);
    }

    private void sendRedfishPowerAction(PowerAction action) {
        NasConfig cfg = this.currentConfig;
        NasCredentials creds = this.currentCredentials;
        if (!creds.hasConnectionTarget() || !creds.hasIloPassword()) {
            promptToOpenSecrets("iLO Password Required",
                    "Configure your iLO Connection URL, Username, and iLO Password in Connection & Secrets to send power commands.");
            return;
        }
        String nasHostForSmb = currentCredentials.effectiveNasHost(cfg, fallbackRedfishHostName());
        var localMounts = (getViewFactory() != null && (action == PowerAction.GRACEFUL_SHUTDOWN || action == PowerAction.FORCE_OFF))
                ? getViewFactory().getScriptRunnerWindow().probeLocalSmbMounts(nasHostForSmb)
                : null;
        boolean hasMountedLocalSmb = localMounts != null && localMounts.anyMounted();

        if (action.isDestructive()) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            confirm.initOwner(getViewFactory().getPrimaryStage());
            confirm.setTitle("Confirm " + action.getDisplayName());
            confirm.setHeaderText(action.getDisplayName() + " on " + creds.target().redfishBaseUrl() + "?");
            String smbNote = hasMountedLocalSmb
                    ? "\n\nNote: Mounted desktop SMB share(s) (" + localMounts.detailText()
                    + ") will be unmounted on this PC first so your file manager does not hang."
                    : "";
            String detail = (action == PowerAction.GRACEFUL_SHUTDOWN
                    ? "This cleanly shuts down the NAS OS and re-locks the encrypted drives."
                    : "Are you sure you want to send '" + action.getRedfishResetType() + "' via HPE iLO Redfish?")
                    + smbNote;
            confirm.setContentText(detail);
            Optional<ButtonType> choice = confirm.showAndWait();
            if (choice.isEmpty() || choice.get() != ButtonType.OK) {
                return;
            }
        }

        if (action != PowerAction.ON) {
            getNasManagerService().disconnectNasOsSsh();
            getNasManagerService().abortActiveVsp();
            this.diskUnlockedConfirmed = false;
            this.currentVspState = UnlockState.IDLE;
            if (action == PowerAction.GRACEFUL_SHUTDOWN || action == PowerAction.FORCE_OFF) {
                this.shuttingDown = true;
            }
            refreshPipelineBar();
        }

        appendLog("Sending Redfish power action: " + action.getDisplayName() + "...");
        workflowPhaseLabel.setText(hasMountedLocalSmb
                ? "Unmounting desktop SMB shares before " + action.getDisplayName() + "..."
                : "Sending " + action.getDisplayName() + "...");
        executor.submit(() -> {
            try {
                if (hasMountedLocalSmb && getViewFactory() != null) {
                    getViewFactory().getScriptRunnerWindow().unmountAllLocalSmbSynchronously(
                            nasHostForSmb,
                            msg -> Platform.runLater(() -> appendLog(msg))
                    );
                }
                getNasManagerService().sendPowerAction(cfg, creds, action);
                Platform.runLater(() -> {
                    appendLog("Redfish accepted: " + action.getDisplayName());
                    workflowPhaseLabel.setText(action.getDisplayName() + " sent — monitoring power state...");
                    refreshAllPipelineStatesAsync(false);
                    if (action != PowerAction.ON) {
                        monitorShutdownProgress();
                    }
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    this.shuttingDown = false;
                    appendLog("Power action failed: " + e.getMessage());
                    workflowPhaseLabel.setText("Power action failed");
                    refreshPipelineBar();
                    showError("Power Action Failed", e.getMessage());
                });
            }
        });
    }

    private void monitorShutdownProgress() {
        executor.submit(() -> {
            for (int i = 0; i < 15; i++) {
                try {
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (!shuttingDown) {
                    return;
                }
                Platform.runLater(() -> refreshAllPipelineStatesAsync(false));
            }
            Platform.runLater(() -> {
                if (shuttingDown) {
                    this.shuttingDown = false;
                    refreshPipelineBar();
                }
            });
        });
    }

    // --- Diagnostics & Utility Menu Actions ---

    @FXML
    void openSecretsWindowAction(ActionEvent event) {
        getViewFactory().showSecretsWindow(0, currentConfig, currentCredentials, this::onSecretsWindowApplied);
    }

    @FXML
    void openVaultInspectorAction(ActionEvent event) {
        getViewFactory().showSecretsWindow(1, currentConfig, currentCredentials, this::onSecretsWindowApplied);
    }

    @FXML
    void openQuickTipsAction(ActionEvent event) {
        getViewFactory().showQuickTipsWindow(currentConfig, currentCredentials);
    }

    // --- Unified Remote NAS & Local Desktop Script Runner Actions ---

    @FXML
    void openScriptRunnerAction(ActionEvent event) {
        getViewFactory().showScriptRunnerWindow(0, currentConfig, currentCredentials, fallbackRedfishHostName());
    }

    @FXML
    void openDesktopScriptRunnerTabAction(ActionEvent event) {
        getViewFactory().showScriptRunnerWindow(1, currentConfig, currentCredentials, fallbackRedfishHostName());
    }

    @FXML
    void unlockDataAndMountSmbAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().unlockDataDriveAndMountStuff(
                getViewFactory().getPrimaryStage(),
                currentConfig,
                currentCredentials,
                fallbackRedfishHostName()
        );
    }

    @FXML
    void unmountSmbAndLockDrivesAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().unmountAllSmbAndLockDrives(
                getViewFactory().getPrimaryStage(),
                currentConfig,
                currentCredentials,
                fallbackRedfishHostName()
        );
    }

    @FXML
    void runLocalMountStuffNowAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().runLocalScriptByPrefix(
                getViewFactory().getPrimaryStage(),
                currentConfig,
                currentCredentials,
                fallbackRedfishHostName(),
                "60_"
        );
    }

    @FXML
    void runLocalUnmountStuffNowAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().runLocalScriptByPrefix(
                getViewFactory().getPrimaryStage(),
                currentConfig,
                currentCredentials,
                fallbackRedfishHostName(),
                "65_"
        );
    }

    @FXML
    void openLocalNasFolderAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().openLocalNasFolderOnDesktop(
                getViewFactory().getPrimaryStage());
    }

    @FXML
    void openScriptConventionsHelpAction(ActionEvent event) {
        getViewFactory().getScriptRunnerWindow().updateConnectionState(
                currentConfig, currentCredentials, fallbackRedfishHostName());
        getViewFactory().getScriptRunnerWindow().showConventionsHelp(
                getViewFactory().getPrimaryStage(), 0, null);
    }

    @FXML
    void refreshHostScriptsMenuAction(ActionEvent event) {
        if (getViewFactory() == null) {
            return;
        }
        getViewFactory().getScriptRunnerWindow().refreshScriptsInBackground(
                getViewFactory().getPrimaryStage(),
                currentConfig,
                currentCredentials,
                fallbackRedfishHostName()
        );
    }

    private void rebuildDiscoveredScriptsMenus(
            List<RemoteScriptDescriptor> remoteScripts,
            List<RemoteScriptDescriptor> localScripts
    ) {
        if (discoveredScriptsSubMenu != null) {
            discoveredScriptsSubMenu.getItems().clear();
            if (remoteScripts == null || remoteScripts.isEmpty()) {
                MenuItem none = new MenuItem("(NAS offline or ~/scripts empty)");
                none.setDisable(true);
                discoveredScriptsSubMenu.getItems().add(none);
            } else {
                for (RemoteScriptDescriptor script : remoteScripts) {
                    MenuItem item = new MenuItem("[" + script.category().getCode() + "] " + script.name());
                    item.setOnAction(e -> getViewFactory().getScriptRunnerWindow().triggerScriptExecution(
                            getViewFactory().getPrimaryStage(),
                            currentConfig,
                            currentCredentials,
                            fallbackRedfishHostName(),
                            script
                    ));
                    discoveredScriptsSubMenu.getItems().add(item);
                }
            }
        }

        if (localDesktopScriptsSubMenu != null) {
            localDesktopScriptsSubMenu.getItems().clear();
            if (localScripts != null) {
                for (RemoteScriptDescriptor script : localScripts) {
                    MenuItem item = new MenuItem(script.name());
                    item.setOnAction(e -> getViewFactory().getScriptRunnerWindow().triggerScriptExecution(
                            getViewFactory().getPrimaryStage(),
                            currentConfig,
                            currentCredentials,
                            fallbackRedfishHostName(),
                            script
                    ));
                    localDesktopScriptsSubMenu.getItems().add(item);
                }
                if (!localScripts.isEmpty()) {
                    localDesktopScriptsSubMenu.getItems().add(new SeparatorMenuItem());
                }
            }
            MenuItem openFolder = new MenuItem("Open ~/nas Folder in Files");
            openFolder.setOnAction(this::openLocalNasFolderAction);
            localDesktopScriptsSubMenu.getItems().add(openFolder);
        }
    }

    @FXML
    void probeIloAction(ActionEvent event) {
        IloTarget target = currentCredentials.target().isEmpty() ? currentConfig.target() : currentCredentials.target();
        if (target.isEmpty()) {
            promptToOpenSecrets("iLO Connection URL Required",
                    "Configure your HPE iLO Connection URL in Connection & Secrets before probing.");
            return;
        }
        boolean trustTls = currentConfig.trustSelfSignedTls();
        executor.submit(() -> {
            try {
                RedfishParser.ServiceRootInfo info = getNasManagerService().probeIlo(target.redfishBaseUrl(), trustTls);
                Platform.runLater(() -> {
                    this.latestProbe = info;
                    this.lastRedfishError = null;
                    hardwareSummaryLabel.setText(info.product() + " · " + info.iloVersion());
                    detailModelLabel.setText(info.product());
                    detailIloVersionLabel.setText(info.iloVersion() + " (Redfish " + info.redfishVersion() + ")");
                    appendLog("Probed iLO Redfish root (" + target.redfishBaseUrl() + "): " + info.product()
                            + " (" + info.iloVersion() + ", Redfish " + info.redfishVersion() + ")");
                    refreshPipelineBar();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    appendLog("Probe failed for " + target.redfishBaseUrl() + ": " + e.getMessage());
                    showError("iLO Probe Failed", e.getMessage());
                });
            }
        });
    }

    @FXML
    void testSshAction(ActionEvent event) {
        NasConfig cfg = this.currentConfig;
        NasCredentials creds = this.currentCredentials;
        if (!creds.hasConnectionTarget() || !creds.isSshConfigured(cfg)) {
            promptToOpenSecrets("iLO SSH Credentials Needed",
                    "Configure your iLO Connection URL, Username, and Section 2 SSH authentication method in Connection & Secrets.");
            return;
        }

        testSshButton.setDisable(true);
        String sshHost = creds.target().sshHost();
        appendLog("Testing iLO SSH connection to " + creds.iloUsername() + "@" + sshHost + ":" + cfg.sshPort()
                + " via " + cfg.sshAuthMethod().getDisplayName() + "...");
        executor.submit(() -> {
            try {
                getNasManagerService().testSshConnection(cfg, creds);
                Platform.runLater(() -> {
                    appendLog("iLO SSH test succeeded (" + cfg.sshAuthMethod().getDisplayName() + ")!");
                    Alert ok = new Alert(Alert.AlertType.INFORMATION);
                    ok.initOwner(getViewFactory().getPrimaryStage());
                    ok.setTitle("iLO SSH Test Successful");
                    ok.setHeaderText("Connected to " + sshHost + ":" + cfg.sshPort());
                    ok.setContentText("Authenticated cleanly using " + cfg.sshAuthMethod().getDisplayName() + ".");
                    ok.showAndWait();
                    testSshButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    appendLog("iLO SSH test failed: " + e.getMessage());
                    showError("iLO SSH Test Failed", e.getMessage());
                    testSshButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void cancelWorkflowAction(ActionEvent event) {
        currentCancelFlag.set(true);
        appendLog("Cancellation requested — closing active VSP session...");
        executor.submit(() -> {
            getNasManagerService().abortActiveVsp();
            Platform.runLater(() -> {
                this.currentVspState = UnlockState.IDLE;
                workflowProgressBar.setProgress(0.0);
                refreshPipelineBar();
            });
        });
    }

    @FXML
    void sendManualInputAction(ActionEvent event) {
        String text = manualInputField.getText();
        if (text == null) {
            return;
        }
        manualInputField.clear();
        executor.submit(() -> {
            try {
                getNasManagerService().sendManualVspInput(text);
            } catch (IOException e) {
                Platform.runLater(() -> appendLog("Manual VSP send failed: " + e.getMessage()));
            }
        });
    }

    @FXML
    void forceSendPassphraseAction(ActionEvent event) {
        String passphrase = obtainDmCryptPassphraseOrPrompt();
        if (passphrase == null || passphrase.isEmpty()) {
            return;
        }
        executor.submit(() -> {
            try {
                if (!getNasManagerService().submitUnlockPassphraseToActiveVsp(passphrase)) {
                    getNasManagerService().forceSendPassphraseToActiveVsp(passphrase);
                }
                Platform.runLater(() -> appendLog("Sent dm_crypt passphrase directly to active VSP console."));
            } catch (IOException e) {
                Platform.runLater(() -> showError("VSP Send Failed", e.getMessage()));
            }
        });
    }

    @FXML
    void clearConsoleAction(ActionEvent event) {
        consoleTextArea.clear();
    }

    @FXML
    void toggleAutoRefreshAction(ActionEvent event) {
        boolean enabled = autoRefreshToggle.isSelected();
        this.currentConfig = this.currentConfig.withAutoRefreshEnabled(enabled);
        executor.submit(() -> {
            try {
                getNasManagerService().saveConfig(this.currentConfig);
            } catch (IOException e) {
                log.warn("Could not persist auto-refresh preference: {}", e.getMessage());
            }
        });
        if (enabled) {
            startAutoRefresh(this.currentConfig.autoRefreshIntervalSeconds());
            appendLog("Enabled auto-refresh every " + this.currentConfig.autoRefreshIntervalSeconds() + " seconds.");
        } else {
            stopAutoRefresh();
            appendLog("Disabled auto-refresh.");
        }
    }

    private void startAutoRefresh(int intervalSeconds) {
        stopAutoRefresh();
        autoRefreshTimeline = new Timeline(new KeyFrame(Duration.seconds(intervalSeconds), e -> {
            if (!vspTaskRunning.get()) {
                refreshAllPipelineStatesAsync(false);
            }
        }));
        autoRefreshTimeline.setCycleCount(Timeline.INDEFINITE);
        autoRefreshTimeline.play();
    }

    private void stopAutoRefresh() {
        if (autoRefreshTimeline != null) {
            autoRefreshTimeline.stop();
            autoRefreshTimeline = null;
        }
    }

    @FXML
    void reloadSecretsAction(ActionEvent event) {
        loadConfigAndSecrets(false);
    }

    @FXML
    void clearSavedSecretsAction(ActionEvent event) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.initOwner(getViewFactory().getPrimaryStage());
        confirm.setTitle("Clear All Saved Secrets");
        confirm.setHeaderText("Delete all saved HPE iLO & NAS credentials from "
                + getNasManagerService().getSecretStore().backendName() + "?");
        confirm.setContentText("This removes your saved Connection URL, iLO credentials, SSH keys/passwords, dm_crypt passphrase, and NAS OS SSH credentials.");
        Optional<ButtonType> result = confirm.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        NasConfig cfgSnapshot = this.currentConfig;
        executor.submit(() -> {
            NasManagerService svc = getNasManagerService();
            svc.clearAllStoredSecrets(cfgSnapshot);
            List<StoredSecretStatus> statuses = svc.inspectStoredSecrets(cfgSnapshot);
            Platform.runLater(() -> {
                this.currentCredentials = new NasCredentials(
                        cfgSnapshot.iloHost(),
                        cfgSnapshot.iloUsername(),
                        "",
                        "",
                        "",
                        "",
                        "",
                        cfgSnapshot.nasOsHost(),
                        cfgSnapshot.nasOsUsername(),
                        ""
                );
                updateStoredStatuses(statuses);
                refreshSidebarSummary();
                refreshPipelineBar();
                appendLog("Cleared all saved secrets from " + svc.getSecretStore().backendName() + ".");
            });
        });
    }

    @FXML
    void exportLogAction(ActionEvent event) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export Console Log");
        chooser.setInitialFileName("hpe-ilo-nas.log");
        File file = chooser.showSaveDialog(getViewFactory().getPrimaryStage());
        if (file != null) {
            try {
                Files.writeString(file.toPath(), consoleTextArea.getText());
                appendLog("Exported console log to " + file.getAbsolutePath());
            } catch (IOException e) {
                showError("Export Failed", e.getMessage());
            }
        }
    }

    @FXML
    void aboutAction(ActionEvent event) {
        String message = String.format(
                "HPE iLO NAS Manager\n\n"
                        + "Java: %s (%s)\n"
                        + "JavaFX: %s\n"
                        + "Vault: %s\n"
                        + "Config: %s",
                System.getProperty("java.version"),
                System.getProperty("java.vendor"),
                System.getProperty("javafx.runtime.version", "25"),
                getNasManagerService().getSecretStore().backendName(),
                getNasManagerService().getConfigStore().getConfigFile()
        );
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.initOwner(getViewFactory().getPrimaryStage());
        alert.setTitle("About HPE iLO NAS Manager");
        alert.setHeaderText("HPE iLO 5 Redfish + VSP Unlock + NAS SSH Manager");
        alert.setContentText(message);
        alert.showAndWait();
    }

    @FXML
    void quitAction(ActionEvent event) {
        shutdown();
        Platform.exit();
    }

    public void shutdown() {
        stopAutoRefresh();
        currentCancelFlag.set(true);
        getNasManagerService().disconnectNasOsSsh();
        getNasManagerService().abortActiveVsp();
        executor.shutdownNow();
    }

    private void promptToOpenSecrets(String title, String message) {
        ButtonType openBtn = new ButtonType("Open Connection & Secrets...", ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelBtn = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);

        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, openBtn, cancelBtn);
        alert.initOwner(getViewFactory().getPrimaryStage());
        alert.setTitle(title);
        alert.setHeaderText(title);
        Optional<ButtonType> choice = alert.showAndWait();
        if (choice.isPresent() && choice.get() == openBtn) {
            openSecretsWindowAction(null);
        }
    }

    private record DmCryptPromptResult(String passphrase, boolean saveInKeyring) {}

    private Optional<DmCryptPromptResult> promptForDmCryptPassphrase() {
        Dialog<DmCryptPromptResult> dialog = new Dialog<>();
        dialog.initOwner(getViewFactory().getPrimaryStage());
        dialog.setTitle("Initial Pre-Boot OS LUKS Passphrase");
        dialog.setHeaderText("Enter Initial OS Boot Drive LUKS Passphrase (via iLO VSP)");

        ButtonType unlockType = new ButtonType("Unlock Boot LUKS", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(unlockType, ButtonType.CANCEL);

        PasswordField pwField = new PasswordField();
        pwField.setPromptText("dm_crypt passphrase");
        TextField visibleField = new TextField();
        visibleField.setPromptText("dm_crypt passphrase");
        visibleField.setManaged(false);
        visibleField.setVisible(false);
        visibleField.textProperty().bindBidirectional(pwField.textProperty());

        ToggleButton showBtn = new ToggleButton("Show");
        pwField.visibleProperty().bind(showBtn.selectedProperty().not());
        pwField.managedProperty().bind(showBtn.selectedProperty().not());
        visibleField.visibleProperty().bind(showBtn.selectedProperty());
        visibleField.managedProperty().bind(showBtn.selectedProperty());
        showBtn.selectedProperty().addListener((obs, o, sel) -> showBtn.setText(sel ? "Hide" : "Show"));

        HBox row = new HBox(8, pwField, visibleField, showBtn);
        HBox.setHgrow(pwField, Priority.ALWAYS);
        HBox.setHgrow(visibleField, Priority.ALWAYS);

        CheckBox saveCheck = new CheckBox("Save passphrase in " + getNasManagerService().getSecretStore().backendName());
        saveCheck.setSelected(false);

        VBox box = new VBox(10,
                new Label("Sent over VSP to unlock '" + currentConfig.effectiveUnlockPromptPattern() + "':"),
                row,
                saveCheck
        );
        box.setPadding(new Insets(10, 6, 4, 6));
        box.setPrefWidth(430);
        dialog.getDialogPane().setContent(box);

        URL cssUrl = ViewFactory.class.getResource("/css/nas-manager.css");
        if (cssUrl != null) {
            dialog.getDialogPane().getStylesheets().add(cssUrl.toExternalForm());
        }

        Platform.runLater(pwField::requestFocus);

        dialog.setResultConverter(btn -> {
            if (btn == unlockType) {
                return new DmCryptPromptResult(pwField.getText(), saveCheck.isSelected());
            }
            return null;
        });

        return dialog.showAndWait();
    }

    private static double progressFor(UnlockState state) {
        return switch (state) {
            case IDLE, FAILED, CANCELLED -> 0.0;
            case CHECKING_STATUS -> 0.12;
            case POWERING_ON -> 0.25;
            case CONNECTING_SSH -> 0.38;
            case ATTACHING_VSP -> 0.48;
            case WAITING_UNLOCK_PROMPT -> 0.60;
            case PROMPTED_FOR_UNLOCK -> 0.68;
            case SENDING_PASSPHRASE -> 0.80;
            case WAITING_LOGIN -> 0.90;
            case DETACHING_VSP -> 0.96;
            case UNLOCKED -> 1.0;
        };
    }

    private void appendLog(String message) {
        String current = consoleTextArea.getText();
        String prefix = (current != null && !current.isEmpty() && !current.endsWith("\n")) ? "\n" : "";
        String line = prefix + "[" + LocalTime.now().format(TIME_FMT) + "] " + message + "\n";
        appendConsoleRaw(line);
    }

    private void appendConsoleRaw(String text) {
        appendBounded(consoleTextArea, text);
    }

    private static void appendBounded(TextArea area, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        int overflow = (area.getLength() + text.length()) - MAX_CONSOLE_CHARS;
        if (overflow > 0) {
            int trimTo = Math.min(area.getLength(), overflow + 16_384);
            area.deleteText(0, trimTo);
        }
        area.appendText(text);
        area.positionCaret(area.getLength());
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(getViewFactory().getPrimaryStage());
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message);
        alert.showAndWait();
    }
}
