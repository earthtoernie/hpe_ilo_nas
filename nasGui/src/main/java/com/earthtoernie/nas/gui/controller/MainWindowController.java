package com.earthtoernie.nas.gui.controller;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.PowerAction;
import com.earthtoernie.ilo.model.SensorReading;
import com.earthtoernie.ilo.model.UnlockState;
import com.earthtoernie.ilo.redfish.RedfishParser;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.SecretStore;
import com.earthtoernie.ilo.ssh.VspListener;
import com.earthtoernie.nas.gui.view.ViewFactory;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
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
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainWindowController extends BaseController implements Initializable {
    private static final Logger log = LoggerFactory.getLogger(MainWindowController.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObservableList<SensorReading> sensorReadings = FXCollections.observableArrayList();
    private final AtomicBoolean workflowRunning = new AtomicBoolean(false);
    private volatile AtomicBoolean currentCancelFlag = new AtomicBoolean(false);
    private Timeline autoRefreshTimeline;

    // Top status cards
    @FXML private Label powerStateLabel;
    @FXML private Label hostDisplayLabel;
    @FXML private Label postStateLabel;
    @FXML private Label osHostLabel;
    @FXML private Label healthLabel;
    @FXML private Label hardwareLabel;
    @FXML private Label powerDrawLabel;
    @FXML private Label lastUpdatedLabel;
    @FXML private Button refreshButton;
    @FXML private ToggleButton autoRefreshToggle;

    // Sidebar settings
    @FXML private Label keyringStatusLabel;
    @FXML private TextField hostField;
    @FXML private TextField sshPortField;
    @FXML private TextField usernameField;
    @FXML private Button probeButton;
    @FXML private CheckBox trustSelfSignedCheck;

    @FXML private PasswordField iloPasswordField;
    @FXML private CheckBox rememberIloPasswordCheck;

    @FXML private ComboBox<SshAuthMethod> sshAuthMethodCombo;
    @FXML private VBox sshAgentPane;
    @FXML private Label sshAgentStatusLabel;
    @FXML private VBox sshKeyFilePane;
    @FXML private TextField sshKeyPathField;
    @FXML private PasswordField sshKeyPassphraseField;
    @FXML private VBox sshPasswordPane;
    @FXML private CheckBox useSharedIloPasswordCheck;
    @FXML private PasswordField separateSshPasswordField;
    @FXML private Button testSshButton;
    @FXML private Button saveSettingsButton;

    @FXML private PasswordField dmCryptPasswordField;
    @FXML private CheckBox rememberDmCryptCheck;
    @FXML private TextField unlockPromptField;
    @FXML private TextField loginReadyField;

    // Workflow toolbar
    @FXML private Button startAndUnlockButton;
    @FXML private Button powerOnButton;
    @FXML private Button unlockOnlyButton;
    @FXML private Button shutdownButton;
    @FXML private Button cancelButton;
    @FXML private Label workflowPhaseLabel;
    @FXML private ProgressBar workflowProgressBar;

    // Tabs
    @FXML private TextArea consoleTextArea;
    @FXML private TextField manualInputField;
    @FXML private Button sendManualInputButton;

    @FXML private TableView<SensorReading> sensorsTableView;
    @FXML private TableColumn<SensorReading, String> sensorCategoryCol;
    @FXML private TableColumn<SensorReading, String> sensorNameCol;
    @FXML private TableColumn<SensorReading, String> sensorReadingCol;
    @FXML private TableColumn<SensorReading, String> sensorStatusCol;

    // System details tab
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
        setupAuthMethodSelector();
        setupSensorsTable();
        loadConfigAndSecrets();
        updateSshAgentHint();

        detailConfigPathLabel.setText(getNasManagerService().getConfigStore().getConfigFile().toString());
        appendLog("HPE iLO NAS Manager ready. Keyring backend: " + getNasManagerService().getSecretStore().backendName());

        // Non-authenticated quick probe on startup so hardware/iLO info populates immediately
        runProbeInBackground(true);
    }

    private void setupKeyringBadge() {
        SecretStore store = getNasManagerService().getSecretStore();
        keyringStatusLabel.setText("Keyring: " + store.backendName());
        detailKeyringLabel.setText(store.backendName());
        keyringStatusLabel.getStyleClass().removeAll("keyring-badge", "keyring-badge-warn");
        keyringStatusLabel.getStyleClass().add(store.isPersistent() ? "keyring-badge" : "keyring-badge-warn");
    }

    private void setupAuthMethodSelector() {
        sshAuthMethodCombo.setItems(FXCollections.observableArrayList(SshAuthMethod.values()));
        sshAuthMethodCombo.valueProperty().addListener((obs, oldVal, newVal) -> updateAuthPanes(newVal));

        useSharedIloPasswordCheck.selectedProperty().addListener((obs, oldVal, shared) ->
                separateSshPasswordField.setDisable(shared));
    }

    private void updateAuthPanes(SshAuthMethod method) {
        if (method == null) {
            return;
        }
        setPaneVisible(sshAgentPane, method == SshAuthMethod.SSH_KEY_AGENT);
        setPaneVisible(sshKeyFilePane, method == SshAuthMethod.SSH_KEY_FILE);
        setPaneVisible(sshPasswordPane, method == SshAuthMethod.PASSWORD);
        separateSshPasswordField.setDisable(useSharedIloPasswordCheck.isSelected());
    }

    private static void setPaneVisible(VBox pane, boolean visible) {
        pane.setVisible(visible);
        pane.setManaged(visible);
    }

    private void updateSshAgentHint() {
        String sock = System.getenv("SSH_AUTH_SOCK");
        if (sock != null && !sock.isBlank()) {
            sshAgentStatusLabel.setText("ssh-agent detected (" + sock + "). Keys unlocked in Ubuntu Keyring will be used automatically.");
        } else {
            sshAgentStatusLabel.setText("SSH_AUTH_SOCK is not set in this environment. Select 'SSH Private Key File' or 'Password' if ssh-agent isn't running.");
        }
    }

    private void setupSensorsTable() {
        sensorCategoryCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().category()));
        sensorNameCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().name()));
        sensorReadingCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().reading()));
        sensorStatusCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().status()));
        sensorsTableView.setItems(sensorReadings);
    }

    private void loadConfigAndSecrets() {
        NasConfig cfg = getNasManagerService().loadConfig();
        hostField.setText(cfg.iloHost());
        sshPortField.setText(Integer.toString(cfg.sshPort()));
        usernameField.setText(cfg.iloUsername());
        trustSelfSignedCheck.setSelected(cfg.trustSelfSignedTls());
        sshAuthMethodCombo.setValue(cfg.sshAuthMethod());
        sshKeyPathField.setText(cfg.sshPrivateKeyPath());
        useSharedIloPasswordCheck.setSelected(cfg.useSharedIloPasswordForSsh());
        unlockPromptField.setText(cfg.unlockPromptPattern());
        loginReadyField.setText(cfg.loginReadyPattern());
        rememberIloPasswordCheck.setSelected(cfg.rememberIloPassword());
        rememberDmCryptCheck.setSelected(cfg.rememberDmCryptPassphrase());
        autoRefreshToggle.setSelected(cfg.autoRefreshEnabled());

        hostDisplayLabel.setText(cfg.iloHost());
        updateAuthPanes(cfg.sshAuthMethod());
        loadSecretsFromKeyring(cfg.iloHost(), cfg.iloUsername());

        if (cfg.autoRefreshEnabled()) {
            startAutoRefresh(cfg.autoRefreshIntervalSeconds());
        }
    }

    private void loadSecretsFromKeyring(String host, String username) {
        NasManagerService svc = getNasManagerService();
        executor.submit(() -> {
            try {
                Optional<String> iloPw = svc.lookupSecret(host, username, SecretKey.ILO_PASSWORD);
                Optional<String> sshPw = svc.lookupSecret(host, username, SecretKey.SSH_PASSWORD);
                Optional<String> keyPass = svc.lookupSecret(host, username, SecretKey.SSH_KEY_PASSPHRASE);
                Optional<String> dmCrypt = svc.lookupSecret(host, username, SecretKey.DMCRYPT_PASSPHRASE);
                Platform.runLater(() -> {
                    iloPw.ifPresent(iloPasswordField::setText);
                    sshPw.ifPresent(separateSshPasswordField::setText);
                    keyPass.ifPresent(sshKeyPassphraseField::setText);
                    dmCrypt.ifPresent(dmCryptPasswordField::setText);
                    int loaded = (iloPw.isPresent() ? 1 : 0) + (sshPw.isPresent() ? 1 : 0)
                            + (keyPass.isPresent() ? 1 : 0) + (dmCrypt.isPresent() ? 1 : 0);
                    if (loaded > 0) {
                        appendLog("Loaded " + loaded + " saved credential(s) from " + svc.getSecretStore().backendName() + ".");
                    }
                    // If we already have a saved iLO password, fetch full Redfish status automatically
                    if (iloPw.isPresent() && !iloPw.get().isEmpty()) {
                        refreshStatusAction(null);
                    }
                });
            } catch (Exception e) {
                log.warn("Could not load secrets from keyring: {}", e.getMessage());
                Platform.runLater(() -> appendLog("Warning: could not read from keyring: " + e.getMessage()));
            }
        });
    }

    private NasConfig readConfigFromUi() {
        int port = 22;
        try {
            port = Integer.parseInt(sshPortField.getText().trim());
        } catch (NumberFormatException ignored) {
        }
        SshAuthMethod method = sshAuthMethodCombo.getValue();
        if (method == null) {
            method = SshAuthMethod.SSH_KEY_AGENT;
        }
        return new NasConfig(
                hostField.getText().trim(),
                usernameField.getText().trim(),
                port,
                trustSelfSignedCheck.isSelected(),
                method,
                sshKeyPathField.getText().trim(),
                useSharedIloPasswordCheck.isSelected(),
                unlockPromptField.getText(),
                loginReadyField.getText(),
                autoRefreshToggle.isSelected(),
                15,
                rememberIloPasswordCheck.isSelected(),
                rememberDmCryptCheck.isSelected()
        );
    }

    private void persistConfigAndSecrets(NasConfig cfg) {
        NasManagerService svc = getNasManagerService();
        String iloPw = iloPasswordField.getText();
        String sepSshPw = separateSshPasswordField.getText();
        String keyPass = sshKeyPassphraseField.getText();
        String dmCrypt = dmCryptPasswordField.getText();

        executor.submit(() -> {
            try {
                svc.saveConfig(cfg);
                if (cfg.rememberIloPassword()) {
                    if (!iloPw.isEmpty()) {
                        svc.storeSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.ILO_PASSWORD, iloPw);
                    }
                    if (!cfg.useSharedIloPasswordForSsh() && !sepSshPw.isEmpty()) {
                        svc.storeSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.SSH_PASSWORD, sepSshPw);
                    }
                    if (!keyPass.isEmpty()) {
                        svc.storeSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.SSH_KEY_PASSPHRASE, keyPass);
                    }
                } else {
                    svc.deleteSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.ILO_PASSWORD);
                    svc.deleteSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.SSH_PASSWORD);
                    svc.deleteSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.SSH_KEY_PASSPHRASE);
                }

                if (cfg.rememberDmCryptPassphrase()) {
                    if (!dmCrypt.isEmpty()) {
                        svc.storeSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.DMCRYPT_PASSPHRASE, dmCrypt);
                    }
                } else {
                    svc.deleteSecret(cfg.iloHost(), cfg.iloUsername(), SecretKey.DMCRYPT_PASSPHRASE);
                }

                Platform.runLater(() -> {
                    hostDisplayLabel.setText(cfg.iloHost());
                    appendLog("Saved settings to " + svc.getConfigStore().getConfigFile()
                            + " (secrets managed by " + svc.getSecretStore().backendName() + ").");
                });
            } catch (Exception e) {
                log.error("Failed saving settings/secrets", e);
                Platform.runLater(() -> showError("Save Failed", e.getMessage()));
            }
        });
    }

    // --- FXML Actions ---

    @FXML
    void saveSettingsAction(ActionEvent event) {
        persistConfigAndSecrets(readConfigFromUi());
    }

    @FXML
    void probeIloAction(ActionEvent event) {
        runProbeInBackground(false);
    }

    private void runProbeInBackground(boolean silentOnError) {
        NasConfig cfg = readConfigFromUi();
        if (cfg.iloHost().isBlank()) {
            return;
        }
        hostDisplayLabel.setText(cfg.iloHost());
        executor.submit(() -> {
            try {
                RedfishParser.ServiceRootInfo info = getNasManagerService().probeIlo(cfg.iloHost(), cfg.trustSelfSignedTls());
                Platform.runLater(() -> {
                    hardwareLabel.setText(info.product() + " · " + info.iloVersion());
                    detailModelLabel.setText(info.product());
                    detailIloVersionLabel.setText(info.iloVersion() + " (Redfish " + info.redfishVersion() + ")");
                    appendLog("Probed iLO Redfish root: " + info.product() + " (" + info.iloVersion()
                            + ", Redfish " + info.redfishVersion() + ")");
                });
            } catch (Exception e) {
                if (!silentOnError) {
                    Platform.runLater(() -> {
                        appendLog("Probe failed for " + cfg.iloHost() + ": " + e.getMessage());
                        showError("iLO Probe Failed", e.getMessage());
                    });
                } else {
                    Platform.runLater(() -> appendLog("Startup probe skipped/unreachable (" + cfg.iloHost() + "): " + e.getMessage()));
                }
            }
        });
    }

    @FXML
    void refreshStatusAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        String iloPw = iloPasswordField.getText();
        if (iloPw == null || iloPw.isEmpty()) {
            if (event != null) {
                showError("iLO Password Required",
                        "Enter your iLO password in the Redfish API Auth section (you can save it in Ubuntu Keyring) to query Redfish status.");
            }
            return;
        }
        refreshButton.setDisable(true);
        workflowPhaseLabel.setText("Fetching Redfish status...");

        executor.submit(() -> {
            try {
                NasStatus status = getNasManagerService().fetchStatus(cfg, iloPw);
                Platform.runLater(() -> {
                    applyStatusToUi(status);
                    workflowPhaseLabel.setText("Status updated at " + LocalTime.now().format(TIME_FMT));
                    appendLog("Status: Power=" + status.powerState() + ", POST=" + status.postState()
                            + ", Health=" + status.health()
                            + (status.powerConsumedWatts() != null ? String.format(", Draw=%.0f W", status.powerConsumedWatts()) : ""));
                    refreshButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    workflowPhaseLabel.setText("Status fetch failed");
                    appendLog("Redfish status error: " + e.getMessage());
                    if (event != null) {
                        showError("Redfish Status Error", e.getMessage());
                    }
                    refreshButton.setDisable(false);
                });
            }
        });
    }

    private void applyStatusToUi(NasStatus status) {
        powerStateLabel.setText(status.powerState().toUpperCase());
        powerStateLabel.getStyleClass().removeAll("badge-on", "badge-off", "badge-warn", "badge-error");
        if (status.isPoweredOn()) {
            powerStateLabel.getStyleClass().add("badge-on");
        } else if (status.isPoweredOff()) {
            powerStateLabel.getStyleClass().add("badge-off");
        } else {
            powerStateLabel.getStyleClass().add("badge-warn");
        }

        postStateLabel.setText(status.postState());
        osHostLabel.setText(status.hostName().isBlank() ? "OS hostname not reported" : status.hostName());

        healthLabel.setText(status.health());
        healthLabel.getStyleClass().removeAll("badge-on", "badge-off", "badge-warn", "badge-error");
        if ("OK".equalsIgnoreCase(status.health())) {
            healthLabel.getStyleClass().add("badge-on");
        } else if ("Warning".equalsIgnoreCase(status.health())) {
            healthLabel.getStyleClass().add("badge-warn");
        } else if ("Critical".equalsIgnoreCase(status.health())) {
            healthLabel.getStyleClass().add("badge-error");
        }

        hardwareLabel.setText(status.model() + " · " + status.iloVersion());

        if (status.powerConsumedWatts() != null) {
            String cap = status.powerCapacityWatts() != null
                    ? String.format(" / %.0f W", status.powerCapacityWatts())
                    : "";
            powerDrawLabel.setText(String.format("%.0f W%s", status.powerConsumedWatts(), cap));
        } else {
            powerDrawLabel.setText("—");
        }

        String timeStr = status.fetchedAt().atZone(ZoneId.systemDefault()).toLocalTime().format(TIME_FMT);
        lastUpdatedLabel.setText("Updated " + timeStr);

        sensorReadings.setAll(status.sensors());

        detailModelLabel.setText(status.manufacturer() + " " + status.model());
        detailIloVersionLabel.setText(status.iloVersion());
        detailBiosLabel.setText(status.biosVersion());
        detailSerialLabel.setText(status.serialNumber());
        detailHostNameLabel.setText(status.hostName().isBlank() ? "—" : status.hostName());
    }

    @FXML
    void startAndUnlockAction(ActionEvent event) {
        runUnlockWorkflow(true);
    }

    @FXML
    void unlockOnlyAction(ActionEvent event) {
        runUnlockWorkflow(false);
    }

    private void runUnlockWorkflow(boolean powerOnFirst) {
        if (!workflowRunning.compareAndSet(false, true)) {
            return;
        }
        NasConfig cfg = readConfigFromUi();
        String iloPw = iloPasswordField.getText();
        String sepSshPw = separateSshPasswordField.getText();
        String keyPass = sshKeyPassphraseField.getText();
        String dmCrypt = dmCryptPasswordField.getText();

        if (dmCrypt == null || dmCrypt.isEmpty()) {
            workflowRunning.set(false);
            showError("dm_crypt Passphrase Required",
                    "Enter the dm_crypt passphrase in the Disk Unlock section before starting the unlock workflow.");
            return;
        }

        persistConfigAndSecrets(cfg);
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        this.currentCancelFlag = cancelFlag;

        setWorkflowBusy(true, powerOnFirst ? "Starting NAS & attaching VSP..." : "Attaching VSP for unlock...");
        appendLog("=== Starting " + (powerOnFirst ? "Start & Unlock NAS" : "Unlock Only (VSP)")
                + " (" + cfg.sshAuthMethod().getDisplayName() + ") ===");

        VspListener listener = new VspListener() {
            @Override
            public void onStateChanged(UnlockState state, String detail) {
                Platform.runLater(() -> {
                    workflowPhaseLabel.setText(detail != null && !detail.isBlank() ? detail : state.getLabel());
                    workflowProgressBar.setProgress(progressFor(state));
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

        executor.submit(() -> {
            try {
                boolean unlocked = getNasManagerService().startAndUnlock(
                        cfg, iloPw, sepSshPw, keyPass, dmCrypt, powerOnFirst, listener, cancelFlag
                );
                Platform.runLater(() -> {
                    setWorkflowBusy(false, unlocked ? "NAS unlocked and ready!" : workflowPhaseLabel.getText());
                    workflowProgressBar.setProgress(unlocked ? 1.0 : 0.0);
                    if (unlocked && iloPw != null && !iloPw.isEmpty()) {
                        refreshStatusAction(null);
                    }
                });
            } catch (Exception e) {
                log.error("Unlock workflow failed", e);
                Platform.runLater(() -> {
                    appendLog("ERROR: " + e.getMessage());
                    setWorkflowBusy(false, "Failed: " + e.getMessage());
                    workflowProgressBar.setProgress(0.0);
                    showError("NAS Workflow Failed", e.getMessage());
                });
            } finally {
                workflowRunning.set(false);
            }
        });
    }

    @FXML
    void powerOnAction(ActionEvent event) {
        sendRedfishPowerAction(PowerAction.ON);
    }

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
        NasConfig cfg = readConfigFromUi();
        String iloPw = iloPasswordField.getText();
        if (iloPw == null || iloPw.isEmpty()) {
            showError("iLO Password Required", "Enter your iLO password to send Redfish power commands.");
            return;
        }
        if (action.isDestructive()) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            confirm.setTitle("Confirm " + action.getDisplayName());
            confirm.setHeaderText(action.getDisplayName() + " on " + cfg.iloHost() + "?");
            confirm.setContentText("Are you sure you want to send '" + action.getRedfishResetType() + "' via HPE iLO Redfish?");
            Optional<ButtonType> choice = confirm.showAndWait();
            if (choice.isEmpty() || choice.get() != ButtonType.OK) {
                return;
            }
        }

        appendLog("Sending Redfish power action: " + action.getDisplayName() + "...");
        workflowPhaseLabel.setText("Sending " + action.getDisplayName() + "...");
        executor.submit(() -> {
            try {
                getNasManagerService().sendPowerAction(cfg, iloPw, action);
                Platform.runLater(() -> {
                    appendLog("Redfish accepted: " + action.getDisplayName());
                    workflowPhaseLabel.setText(action.getDisplayName() + " sent");
                    refreshStatusAction(null);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    appendLog("Power action failed: " + e.getMessage());
                    workflowPhaseLabel.setText("Power action failed");
                    showError("Power Action Failed", e.getMessage());
                });
            }
        });
    }

    @FXML
    void testSshAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        String iloPw = iloPasswordField.getText();
        String sepSshPw = separateSshPasswordField.getText();
        String keyPass = sshKeyPassphraseField.getText();

        testSshButton.setDisable(true);
        appendLog("Testing SSH connection to " + cfg.iloUsername() + "@" + cfg.iloHost() + ":" + cfg.sshPort()
                + " via " + cfg.sshAuthMethod().getDisplayName() + "...");
        executor.submit(() -> {
            try {
                getNasManagerService().testSshConnection(cfg, iloPw, sepSshPw, keyPass);
                Platform.runLater(() -> {
                    appendLog("SSH test succeeded (" + cfg.sshAuthMethod().getDisplayName() + ")!");
                    Alert ok = new Alert(Alert.AlertType.INFORMATION);
                    ok.setTitle("SSH Test Successful");
                    ok.setHeaderText("Connected to " + cfg.iloHost());
                    ok.setContentText("Authenticated cleanly using " + cfg.sshAuthMethod().getDisplayName() + ".");
                    ok.showAndWait();
                    testSshButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    appendLog("SSH test failed: " + e.getMessage());
                    showError("SSH Test Failed", e.getMessage());
                    testSshButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void cancelWorkflowAction(ActionEvent event) {
        currentCancelFlag.set(true);
        appendLog("Cancellation requested — closing active VSP session...");
        executor.submit(() -> getNasManagerService().abortActiveVsp());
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
    void clearConsoleAction(ActionEvent event) {
        consoleTextArea.clear();
    }

    @FXML
    void browseKeyFileAction(ActionEvent event) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select SSH Private Key");
        File sshDir = new File(System.getProperty("user.home"), ".ssh");
        if (sshDir.isDirectory()) {
            chooser.setInitialDirectory(sshDir);
        }
        File selected = chooser.showOpenDialog(getViewFactory().getPrimaryStage());
        if (selected != null) {
            sshKeyPathField.setText(selected.getAbsolutePath());
        }
    }

    @FXML
    void toggleAutoRefreshAction(ActionEvent event) {
        if (autoRefreshToggle.isSelected()) {
            startAutoRefresh(15);
            appendLog("Enabled auto-refresh every 15 seconds.");
        } else {
            stopAutoRefresh();
            appendLog("Disabled auto-refresh.");
        }
    }

    private void startAutoRefresh(int intervalSeconds) {
        stopAutoRefresh();
        autoRefreshTimeline = new Timeline(new KeyFrame(Duration.seconds(intervalSeconds), e -> {
            if (!workflowRunning.get() && !iloPasswordField.getText().isEmpty()) {
                refreshStatusAction(null);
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
        NasConfig cfg = readConfigFromUi();
        loadSecretsFromKeyring(cfg.iloHost(), cfg.iloUsername());
    }

    @FXML
    void clearSavedSecretsAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Clear Saved Secrets");
        confirm.setHeaderText("Remove all keyring secrets for " + cfg.iloUsername() + "@" + cfg.iloHost() + "?");
        confirm.setContentText("This deletes saved iLO, SSH, and dm_crypt credentials from " + getNasManagerService().getSecretStore().backendName() + ".");
        Optional<ButtonType> result = confirm.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        executor.submit(() -> {
            NasManagerService svc = getNasManagerService();
            for (SecretKey key : SecretKey.values()) {
                svc.deleteSecret(cfg.iloHost(), cfg.iloUsername(), key);
            }
            Platform.runLater(() -> {
                iloPasswordField.clear();
                separateSshPasswordField.clear();
                sshKeyPassphraseField.clear();
                dmCryptPasswordField.clear();
                appendLog("Cleared all saved secrets for " + cfg.iloUsername() + "@" + cfg.iloHost() + ".");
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
                        + "Keyring: %s\n"
                        + "Config: %s",
                System.getProperty("java.version"),
                System.getProperty("java.vendor"),
                System.getProperty("javafx.runtime.version", "25"),
                getNasManagerService().getSecretStore().backendName(),
                getNasManagerService().getConfigStore().getConfigFile()
        );
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("About HPE iLO NAS Manager");
        alert.setHeaderText("HPE iLO 5 Redfish + SSH VSP Manager");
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
        getNasManagerService().abortActiveVsp();
        executor.shutdownNow();
    }

    private void setWorkflowBusy(boolean busy, String phaseText) {
        startAndUnlockButton.setDisable(busy);
        powerOnButton.setDisable(busy);
        unlockOnlyButton.setDisable(busy);
        shutdownButton.setDisable(busy);
        cancelButton.setDisable(!busy);
        workflowPhaseLabel.setText(phaseText);
        if (busy) {
            workflowProgressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        }
    }

    private static double progressFor(UnlockState state) {
        return switch (state) {
            case IDLE, FAILED, CANCELLED -> 0.0;
            case CHECKING_STATUS -> 0.12;
            case POWERING_ON -> 0.25;
            case CONNECTING_SSH -> 0.40;
            case ATTACHING_VSP -> 0.52;
            case WAITING_UNLOCK_PROMPT -> 0.65;
            case SENDING_PASSPHRASE -> 0.78;
            case WAITING_LOGIN -> 0.88;
            case DETACHING_VSP -> 0.95;
            case UNLOCKED -> 1.0;
        };
    }

    private void appendLog(String message) {
        String line = "[" + LocalTime.now().format(TIME_FMT) + "] " + message + "\n";
        appendConsoleRaw(line);
    }

    private void appendConsoleRaw(String text) {
        consoleTextArea.appendText(text);
        consoleTextArea.positionCaret(consoleTextArea.getLength());
    }

    private static void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message);
        alert.showAndWait();
    }
}
