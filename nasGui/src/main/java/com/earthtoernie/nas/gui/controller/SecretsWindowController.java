package com.earthtoernie.nas.gui.controller;

import com.earthtoernie.ilo.NasManagerService;
import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.config.NasConfig;
import com.earthtoernie.ilo.config.SshAuthMethod;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.redfish.RedfishParser;
import com.earthtoernie.ilo.secrets.NasCredentials;
import com.earthtoernie.ilo.secrets.SecretKey;
import com.earthtoernie.ilo.secrets.SecretStore;
import com.earthtoernie.ilo.secrets.StoredSecretStatus;
import com.earthtoernie.nas.gui.view.ViewFactory;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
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
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

public class SecretsWindowController extends BaseController implements Initializable {
    private static final Logger log = LoggerFactory.getLogger(SecretsWindowController.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObservableList<StoredSecretStatus> vaultRows = FXCollections.observableArrayList();
    private final Map<SecretKey, Boolean> storedInVaultMap = new EnumMap<>(SecretKey.class);

    private Stage stage;
    private NasConfig workingConfig;
    private NasCredentials workingCredentials;
    private final BiConsumer<NasConfig, NasCredentials> onApplied;

    // Header
    @FXML private Label vaultBackendBadgeLabel;
    @FXML private Label vaultSummaryCountLabel;
    @FXML private Label configFilePathLabel;
    @FXML private TabPane secretsTabPane;

    // Section 1: iLO Connection & Redfish
    @FXML private Label iloSectionBadge;
    @FXML private TextField connectionUrlField;
    @FXML private TextField iloUsernameField;
    @FXML private Label normalizedEndpointHintLabel;
    @FXML private CheckBox trustSelfSignedCheck;
    @FXML private PasswordField iloPasswordField;
    @FXML private TextField iloPasswordVisibleField;
    @FXML private ToggleButton showIloPasswordToggle;
    @FXML private CheckBox rememberIloCredsCheck;
    @FXML private Button probeIloButton;
    @FXML private Button testRedfishButton;
    @FXML private Label redfishTestResultLabel;

    // Section 2: iLO SSH / VSP
    @FXML private Label sshSectionBadge;
    @FXML private ComboBox<SshAuthMethod> sshAuthMethodCombo;
    @FXML private TextField sshPortField;
    @FXML private VBox sshStoredKeyPane;
    @FXML private TextArea sshPrivateKeyArea;
    @FXML private Label storedKeySummaryLabel;
    @FXML private Button importKeyFileButton;
    @FXML private Button clearStoredKeyButton;
    @FXML private VBox sshKeyFilePane;
    @FXML private TextField sshKeyPathField;
    @FXML private Button browseKeyFileButton;
    @FXML private VBox sshKeyPassphrasePane;
    @FXML private PasswordField sshKeyPassphraseField;
    @FXML private TextField sshKeyPassphraseVisibleField;
    @FXML private ToggleButton showKeyPassphraseToggle;
    @FXML private VBox sshAgentPane;
    @FXML private Label sshAgentStatusLabel;
    @FXML private VBox sshPasswordPane;
    @FXML private CheckBox useSharedIloPasswordCheck;
    @FXML private VBox separateSshPasswordBox;
    @FXML private PasswordField separateSshPasswordField;
    @FXML private TextField separateSshPasswordVisibleField;
    @FXML private ToggleButton showSshPasswordToggle;
    @FXML private CheckBox rememberSshCredsCheck;
    @FXML private Button testSshButton;
    @FXML private Label sshTestResultLabel;

    // Section 3: Disk Unlock
    @FXML private Label dmCryptSectionBadge;
    @FXML private PasswordField dmCryptPasswordField;
    @FXML private TextField dmCryptPasswordVisibleField;
    @FXML private ToggleButton showDmCryptToggle;
    @FXML private CheckBox rememberDmCryptCheck;
    @FXML private TextField unlockPromptField;
    @FXML private TextField loginReadyField;
    @FXML private Button resetPromptPatternsButton;

    // Section 4: NAS OS SSH Login
    @FXML private Label nasSshSectionBadge;
    @FXML private TextField nasOsHostField;
    @FXML private TextField nasOsUsernameField;
    @FXML private TextField nasOsPortField;
    @FXML private ComboBox<SshAuthMethod> nasSshAuthMethodCombo;
    @FXML private VBox nasStoredKeyHintPane;
    @FXML private VBox nasKeyFilePane;
    @FXML private TextField nasKeyPathField;
    @FXML private Button browseNasKeyFileButton;
    @FXML private VBox nasAgentHintPane;
    @FXML private VBox nasPasswordPane;
    @FXML private CheckBox useIloPasswordForNasCheck;
    @FXML private VBox nasSeparatePasswordBox;
    @FXML private PasswordField nasOsPasswordField;
    @FXML private TextField nasOsPasswordVisibleField;
    @FXML private ToggleButton showNasOsPasswordToggle;
    @FXML private CheckBox rememberNasCredsCheck;
    @FXML private Button testNasSshButton;
    @FXML private Label nasSshTestResultLabel;

    // Tab 2: Keyring Storage Inspector
    @FXML private Label inspectorBackendLabel;
    @FXML private Label inspectorConfigLabel;
    @FXML private TableView<StoredSecretStatus> vaultTableView;
    @FXML private TableColumn<StoredSecretStatus, String> colCategory;
    @FXML private TableColumn<StoredSecretStatus, String> colName;
    @FXML private TableColumn<StoredSecretStatus, String> colStatus;
    @FXML private TableColumn<StoredSecretStatus, String> colPreview;
    @FXML private TableColumn<StoredSecretStatus, StoredSecretStatus> colAction;
    @FXML private Button refreshVaultButton;
    @FXML private Button clearAllVaultButton;

    // Footer
    @FXML private Label footerStatusLabel;
    @FXML private Button closeButton;
    @FXML private Button applyButton;
    @FXML private Button saveAndCloseButton;

    public SecretsWindowController(
            NasManagerService nasManagerService,
            ViewFactory viewFactory,
            String fxmlName,
            NasConfig initialConfig,
            NasCredentials initialCredentials,
            BiConsumer<NasConfig, NasCredentials> onApplied
    ) {
        super(nasManagerService, viewFactory, fxmlName);
        this.workingConfig = initialConfig;
        this.workingCredentials = initialCredentials;
        this.onApplied = onApplied;
    }

    public void setStage(Stage stage) {
        this.stage = stage;
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    public void selectTab(int tabIndex) {
        if (secretsTabPane != null && tabIndex >= 0 && tabIndex < secretsTabPane.getTabs().size()) {
            secretsTabPane.getSelectionModel().select(tabIndex);
        }
    }

    public void refreshWithState(NasConfig config, NasCredentials credentials) {
        this.workingConfig = config;
        this.workingCredentials = credentials;
        populateFieldsFromWorkingState();
        refreshVaultInspectionAsync();
    }

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        setupVaultHeader();
        bindRevealToggle(iloPasswordField, iloPasswordVisibleField, showIloPasswordToggle);
        bindRevealToggle(sshKeyPassphraseField, sshKeyPassphraseVisibleField, showKeyPassphraseToggle);
        bindRevealToggle(separateSshPasswordField, separateSshPasswordVisibleField, showSshPasswordToggle);
        bindRevealToggle(dmCryptPasswordField, dmCryptPasswordVisibleField, showDmCryptToggle);
        bindRevealToggle(nasOsPasswordField, nasOsPasswordVisibleField, showNasOsPasswordToggle);

        sshAuthMethodCombo.setItems(FXCollections.observableArrayList(SshAuthMethod.values()));
        sshAuthMethodCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            updateIloSshMethodPanes(newVal);
            updateSectionBadges();
        });

        nasSshAuthMethodCombo.setItems(FXCollections.observableArrayList(SshAuthMethod.values()));
        nasSshAuthMethodCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            updateNasSshMethodPanes(newVal);
            updateSectionBadges();
        });

        useSharedIloPasswordCheck.selectedProperty().addListener((obs, oldVal, shared) -> {
            separateSshPasswordBox.setDisable(shared);
            updateSectionBadges();
        });

        useIloPasswordForNasCheck.selectedProperty().addListener((obs, oldVal, shared) -> {
            nasSeparatePasswordBox.setDisable(shared);
            updateSectionBadges();
        });

        connectionUrlField.textProperty().addListener((obs, o, n) -> {
            updateEndpointPreview();
            updateSectionBadges();
        });
        sshPortField.textProperty().addListener((obs, o, n) -> updateEndpointPreview());
        iloUsernameField.textProperty().addListener((obs, o, n) -> {
            updateEndpointPreview();
            updateSectionBadges();
        });
        iloPasswordField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        sshPrivateKeyArea.textProperty().addListener((obs, o, n) -> {
            updateStoredKeySummary(n);
            updateSectionBadges();
        });
        sshKeyPathField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        separateSshPasswordField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        dmCryptPasswordField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        nasOsHostField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        nasOsUsernameField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        nasOsPasswordField.textProperty().addListener((obs, o, n) -> updateSectionBadges());
        nasKeyPathField.textProperty().addListener((obs, o, n) -> updateSectionBadges());

        rememberIloCredsCheck.selectedProperty().addListener((obs, o, n) -> updateSectionBadges());
        rememberSshCredsCheck.selectedProperty().addListener((obs, o, n) -> updateSectionBadges());
        rememberDmCryptCheck.selectedProperty().addListener((obs, o, n) -> updateSectionBadges());
        rememberNasCredsCheck.selectedProperty().addListener((obs, o, n) -> updateSectionBadges());

        setupVaultTable();
        updateSshAgentHint();
        populateFieldsFromWorkingState();
        refreshVaultInspectionAsync();
    }

    private void setupVaultHeader() {
        SecretStore store = getNasManagerService().getSecretStore();
        String configPath = getNasManagerService().getConfigStore().getConfigFile().toString();

        vaultBackendBadgeLabel.setText("Vault: " + store.backendName());
        vaultBackendBadgeLabel.getStyleClass().removeAll("keyring-badge", "keyring-badge-warn");
        vaultBackendBadgeLabel.getStyleClass().add(store.isPersistent() ? "keyring-badge" : "keyring-badge-warn");

        configFilePathLabel.setText("Non-secret preferences file: " + configPath);
        inspectorBackendLabel.setText(store.backendName()
                + (store.isPersistent()
                ? " (Encrypted OS Login Keyring — schema com.earthtoernie.hpeilonas)"
                : " (libsecret unavailable — values kept in memory for this session only)"));
        inspectorConfigLabel.setText(configPath + " (ports, auth method choices, TLS option, VSP prompt patterns)");
    }

    private static void bindRevealToggle(PasswordField pwField, TextField textField, ToggleButton toggle) {
        textField.textProperty().bindBidirectional(pwField.textProperty());
        pwField.visibleProperty().bind(toggle.selectedProperty().not());
        pwField.managedProperty().bind(toggle.selectedProperty().not());
        textField.visibleProperty().bind(toggle.selectedProperty());
        textField.managedProperty().bind(toggle.selectedProperty());
        toggle.selectedProperty().addListener((obs, wasSelected, isSelected) ->
                toggle.setText(isSelected ? "Hide" : "Show"));
    }

    private void populateFieldsFromWorkingState() {
        connectionUrlField.setText(workingCredentials.connectionUrl().isBlank()
                ? workingConfig.iloHost()
                : workingCredentials.connectionUrl());
        iloUsernameField.setText(workingCredentials.iloUsername().isBlank()
                ? workingConfig.iloUsername()
                : workingCredentials.iloUsername());
        trustSelfSignedCheck.setSelected(workingConfig.trustSelfSignedTls());
        iloPasswordField.setText(workingCredentials.iloPassword());
        rememberIloCredsCheck.setSelected(workingConfig.rememberIloCredentials());

        sshPortField.setText(Integer.toString(workingConfig.sshPort()));
        sshAuthMethodCombo.setValue(workingConfig.sshAuthMethod());
        sshPrivateKeyArea.setText(workingCredentials.sshPrivateKey());
        sshKeyPathField.setText(workingConfig.sshPrivateKeyPath());
        sshKeyPassphraseField.setText(workingCredentials.sshKeyPassphrase());
        useSharedIloPasswordCheck.setSelected(workingConfig.useSharedIloPasswordForSsh());
        separateSshPasswordField.setText(workingCredentials.separateSshPassword());
        rememberSshCredsCheck.setSelected(workingConfig.rememberSshCredentials());

        dmCryptPasswordField.setText(workingCredentials.dmCryptPassphrase());
        rememberDmCryptCheck.setSelected(workingConfig.rememberDmCryptPassphrase());
        unlockPromptField.setText(workingConfig.unlockPromptPattern());
        loginReadyField.setText(workingConfig.loginReadyPattern());

        nasOsHostField.setText(workingCredentials.nasOsHost().isBlank()
                ? workingConfig.nasOsHost()
                : workingCredentials.nasOsHost());
        nasOsUsernameField.setText(workingCredentials.effectiveNasUsername(workingConfig));
        nasOsPortField.setText(Integer.toString(workingConfig.nasOsSshPort()));
        nasSshAuthMethodCombo.setValue(workingConfig.nasOsSshAuthMethod());
        nasKeyPathField.setText(workingConfig.nasOsPrivateKeyPath());
        useIloPasswordForNasCheck.setSelected(workingConfig.useIloPasswordForNasSsh());
        nasOsPasswordField.setText(workingCredentials.nasOsPassword());
        rememberNasCredsCheck.setSelected(workingConfig.rememberNasSshCredentials());

        updateIloSshMethodPanes(workingConfig.sshAuthMethod());
        updateNasSshMethodPanes(workingConfig.nasOsSshAuthMethod());
        updateStoredKeySummary(workingCredentials.sshPrivateKey());
        updateEndpointPreview();
        updateSectionBadges();
    }

    private void updateIloSshMethodPanes(SshAuthMethod method) {
        if (method == null) {
            return;
        }
        boolean isStoredKey = method == SshAuthMethod.SSH_KEY_STORED;
        boolean isKeyFile = method == SshAuthMethod.SSH_KEY_FILE;
        setPaneVisible(sshStoredKeyPane, isStoredKey);
        setPaneVisible(sshKeyFilePane, isKeyFile);
        setPaneVisible(sshKeyPassphrasePane, isStoredKey || isKeyFile);
        setPaneVisible(sshAgentPane, method == SshAuthMethod.SSH_KEY_AGENT);
        setPaneVisible(sshPasswordPane, method == SshAuthMethod.PASSWORD);
        separateSshPasswordBox.setDisable(useSharedIloPasswordCheck.isSelected());
    }

    private void updateNasSshMethodPanes(SshAuthMethod method) {
        if (method == null) {
            return;
        }
        setPaneVisible(nasStoredKeyHintPane, method == SshAuthMethod.SSH_KEY_STORED);
        setPaneVisible(nasKeyFilePane, method == SshAuthMethod.SSH_KEY_FILE);
        setPaneVisible(nasAgentHintPane, method == SshAuthMethod.SSH_KEY_AGENT);
        setPaneVisible(nasPasswordPane, method == SshAuthMethod.PASSWORD);
        nasSeparatePasswordBox.setDisable(useIloPasswordForNasCheck.isSelected());
    }

    private static void setPaneVisible(VBox pane, boolean visible) {
        pane.setVisible(visible);
        pane.setManaged(visible);
    }

    private void updateEndpointPreview() {
        IloTarget target = IloTarget.parse(connectionUrlField.getText());
        String user = iloUsernameField.getText() == null || iloUsernameField.getText().isBlank()
                ? "Administrator"
                : iloUsernameField.getText().trim();
        int port = parsePort(sshPortField.getText(), 22);
        if (target.isEmpty()) {
            normalizedEndpointHintLabel.setText("Enter an iLO URL or IP (e.g. https://192.168.1.50 or ilo.localdomain)");
        } else {
            normalizedEndpointHintLabel.setText("Redfish API: " + target.redfishBaseUrl() + "/redfish/v1/"
                    + "   ·   iLO SSH VSP: " + user + "@" + target.sshHost() + ":" + port);
        }
    }

    private void updateStoredKeySummary(String keyPem) {
        if (keyPem == null || keyPem.isBlank()) {
            storedKeySummaryLabel.setText("No key loaded");
            return;
        }
        String firstLine = keyPem.lines()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .findFirst()
                .orElse("Key text");
        String kind = firstLine.replace("-----BEGIN", "").replace("-----", "").trim();
        storedKeySummaryLabel.setText((kind.isEmpty() ? "Key" : kind) + " (" + keyPem.length() + " chars)");
    }

    private void updateSshAgentHint() {
        String sock = System.getenv("SSH_AUTH_SOCK");
        if (sock != null && !sock.isBlank()) {
            sshAgentStatusLabel.setText("System ssh-agent detected (" + sock + "). Unlocked SSH keys loaded in your desktop session will be used.");
        } else {
            sshAgentStatusLabel.setText("SSH_AUTH_SOCK is not set in this environment. Choose 'SSH Private Key (Stored in Keyring)', 'SSH Private Key File', or 'SSH Password' instead.");
        }
    }

    private void setupVaultTable() {
        colCategory.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().key().category()));
        colName.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().key().displayName()));
        colStatus.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().stored() ? "Stored in Vault" : "Not Stored"
        ));
        colStatus.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("badge-on", "badge-off");
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(item);
                    getStyleClass().add("Stored in Vault".equals(item) ? "badge-on" : "badge-off");
                }
            }
        });
        colPreview.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().preview()));
        colAction.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        colAction.setCellFactory(col -> new TableCell<>() {
            private final Button clearBtn = new Button("Clear");
            {
                clearBtn.getStyleClass().add("table-clear-button");
                clearBtn.setOnAction(e -> {
                    StoredSecretStatus row = getItem();
                    if (row != null && row.stored()) {
                        deleteSingleSecret(row.key());
                    }
                });
            }

            @Override
            protected void updateItem(StoredSecretStatus item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null || !item.stored()) {
                    setGraphic(null);
                } else {
                    setGraphic(clearBtn);
                }
            }
        });
        vaultTableView.setItems(vaultRows);
    }

    private void refreshVaultInspectionAsync() {
        NasConfig cfgSnapshot = readConfigFromUi();
        executor.submit(() -> {
            try {
                List<StoredSecretStatus> statuses = getNasManagerService().inspectStoredSecrets(cfgSnapshot);
                Platform.runLater(() -> {
                    vaultRows.setAll(statuses);
                    storedInVaultMap.clear();
                    int count = 0;
                    for (StoredSecretStatus s : statuses) {
                        storedInVaultMap.put(s.key(), s.stored());
                        if (s.stored()) {
                            count++;
                        }
                    }
                    vaultSummaryCountLabel.setText(count + " / " + statuses.size() + " in Keyring");
                    applyPillStyle(vaultSummaryCountLabel, count > 0 ? "pill-saved" : "pill-neutral");
                    updateSectionBadges();
                });
            } catch (Exception e) {
                log.warn("Failed inspecting stored secrets", e);
            }
        });
    }

    private void updateSectionBadges() {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();

        // Section 1 badge
        if (!creds.hasConnectionTarget()) {
            iloSectionBadge.setText("URL / User Missing");
            applyPillStyle(iloSectionBadge, "pill-missing");
        } else if (!creds.hasIloPassword()) {
            iloSectionBadge.setText("No Redfish Password");
            applyPillStyle(iloSectionBadge, "pill-warn");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.ILO_PASSWORD)) && cfg.rememberIloCredentials()) {
            iloSectionBadge.setText("Saved in Keyring");
            applyPillStyle(iloSectionBadge, "pill-saved");
        } else {
            iloSectionBadge.setText(cfg.rememberIloCredentials() ? "Ready to Save" : "Session Only");
            applyPillStyle(iloSectionBadge, "pill-warn");
        }

        // Section 2 badge
        if (!creds.isSshConfigured(cfg)) {
            sshSectionBadge.setText("Incomplete");
            applyPillStyle(sshSectionBadge, "pill-missing");
        } else {
            String label = switch (cfg.sshAuthMethod()) {
                case SSH_KEY_STORED -> Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.SSH_PRIVATE_KEY))
                        ? "Key in Keyring"
                        : (cfg.rememberSshCredentials() ? "Key Ready to Save" : "Key (Session)");
                case SSH_KEY_FILE -> "Key File Ready";
                case SSH_KEY_AGENT -> System.getenv("SSH_AUTH_SOCK") != null ? "ssh-agent Ready" : "No ssh-agent";
                case PASSWORD -> "Password Ready";
            };
            sshSectionBadge.setText(label);
            boolean warn = "No ssh-agent".equals(label) || label.contains("Ready to Save") || label.contains("Session");
            applyPillStyle(sshSectionBadge, warn ? "pill-warn" : "pill-saved");
        }

        // Section 3 badge
        if (!creds.hasDmCryptPassphrase()) {
            dmCryptSectionBadge.setText("Prompt on Unlock");
            applyPillStyle(dmCryptSectionBadge, "pill-neutral");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.DMCRYPT_PASSPHRASE)) && cfg.rememberDmCryptPassphrase()) {
            dmCryptSectionBadge.setText("Saved in Keyring");
            applyPillStyle(dmCryptSectionBadge, "pill-saved");
        } else {
            dmCryptSectionBadge.setText(cfg.rememberDmCryptPassphrase() ? "Ready to Save" : "Session Only");
            applyPillStyle(dmCryptSectionBadge, "pill-warn");
        }

        // Section 4 badge
        if (creds.effectiveNasHost(cfg, "").isBlank()) {
            nasSshSectionBadge.setText("NAS Host Needed");
            applyPillStyle(nasSshSectionBadge, "pill-neutral");
        } else if (!creds.isNasSshConfigured(cfg, "")) {
            nasSshSectionBadge.setText("Auth Missing");
            applyPillStyle(nasSshSectionBadge, "pill-warn");
        } else if (Boolean.TRUE.equals(storedInVaultMap.get(SecretKey.NAS_SSH_HOST))) {
            nasSshSectionBadge.setText("Saved in Keyring");
            applyPillStyle(nasSshSectionBadge, "pill-saved");
        } else {
            nasSshSectionBadge.setText(cfg.rememberNasSshCredentials() ? "Ready to Save" : "Session Only");
            applyPillStyle(nasSshSectionBadge, "pill-warn");
        }
    }

    private static void applyPillStyle(Label label, String styleClass) {
        label.getStyleClass().removeAll("pill-saved", "pill-warn", "pill-missing", "pill-neutral");
        label.getStyleClass().add(styleClass);
    }

    private static int parsePort(String text, int fallback) {
        try {
            int p = Integer.parseInt(text.trim());
            return (p > 0 && p <= 65535) ? p : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private NasConfig readConfigFromUi() {
        SshAuthMethod iloMethod = sshAuthMethodCombo.getValue() != null
                ? sshAuthMethodCombo.getValue()
                : SshAuthMethod.SSH_KEY_AGENT;
        SshAuthMethod nasMethod = nasSshAuthMethodCombo.getValue() != null
                ? nasSshAuthMethodCombo.getValue()
                : SshAuthMethod.PASSWORD;
        String nasUser = (nasOsUsernameField.getText() == null || nasOsUsernameField.getText().isBlank())
                ? "administrator"
                : nasOsUsernameField.getText().trim();

        return new NasConfig(
                connectionUrlField.getText() == null ? "" : connectionUrlField.getText().trim(),
                iloUsernameField.getText() == null ? "" : iloUsernameField.getText().trim(),
                parsePort(sshPortField.getText(), 22),
                trustSelfSignedCheck.isSelected(),
                iloMethod,
                sshKeyPathField.getText() == null ? "" : sshKeyPathField.getText().trim(),
                useSharedIloPasswordCheck.isSelected(),
                unlockPromptField.getText() == null ? "" : unlockPromptField.getText(),
                loginReadyField.getText() == null ? "" : loginReadyField.getText(),
                nasOsHostField.getText() == null ? "" : nasOsHostField.getText().trim(),
                nasUser,
                parsePort(nasOsPortField.getText(), 22),
                nasMethod,
                nasKeyPathField.getText() == null ? "" : nasKeyPathField.getText().trim(),
                useIloPasswordForNasCheck.isSelected(),
                workingConfig.autoRefreshEnabled(),
                workingConfig.autoRefreshIntervalSeconds(),
                rememberIloCredsCheck.isSelected(),
                rememberSshCredsCheck.isSelected(),
                rememberDmCryptCheck.isSelected(),
                rememberNasCredsCheck.isSelected()
        );
    }

    private NasCredentials readCredentialsFromUi() {
        String nasUser = (nasOsUsernameField.getText() == null || nasOsUsernameField.getText().isBlank())
                ? "administrator"
                : nasOsUsernameField.getText().trim();
        return new NasCredentials(
                connectionUrlField.getText(),
                iloUsernameField.getText(),
                iloPasswordField.getText(),
                sshPrivateKeyArea.getText(),
                sshKeyPassphraseField.getText(),
                separateSshPasswordField.getText(),
                dmCryptPasswordField.getText(),
                nasOsHostField.getText(),
                nasUser,
                nasOsPasswordField.getText()
        );
    }

    private void saveAll(boolean closeAfterSave) {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();

        if (creds.target().isEmpty()) {
            showError("Connection URL Required", "Enter a valid HPE iLO Connection URL or hostname/IP before saving.");
            return;
        }

        applyButton.setDisable(true);
        saveAndCloseButton.setDisable(true);
        footerStatusLabel.setText("Saving credentials to " + getNasManagerService().getSecretStore().backendName() + "...");

        executor.submit(() -> {
            try {
                NasConfig savedConfig = getNasManagerService().saveConfigAndCredentials(cfg, creds);
                List<StoredSecretStatus> statuses = getNasManagerService().inspectStoredSecrets(savedConfig);
                Platform.runLater(() -> {
                    this.workingConfig = savedConfig;
                    this.workingCredentials = creds;
                    vaultRows.setAll(statuses);
                    storedInVaultMap.clear();
                    int count = 0;
                    for (StoredSecretStatus s : statuses) {
                        storedInVaultMap.put(s.key(), s.stored());
                        if (s.stored()) {
                            count++;
                        }
                    }
                    vaultSummaryCountLabel.setText(count + " / " + statuses.size() + " in Keyring");
                    applyPillStyle(vaultSummaryCountLabel, count > 0 ? "pill-saved" : "pill-neutral");
                    updateSectionBadges();

                    if (onApplied != null) {
                        onApplied.accept(savedConfig, creds);
                    }
                    footerStatusLabel.setText("Saved at " + LocalTime.now().format(TIME_FMT)
                            + " (" + count + " item(s) in " + getNasManagerService().getSecretStore().backendName() + ")");
                    applyButton.setDisable(false);
                    saveAndCloseButton.setDisable(false);

                    if (closeAfterSave && stage != null) {
                        stage.close();
                    }
                });
            } catch (Exception e) {
                log.error("Failed saving secrets and config", e);
                Platform.runLater(() -> {
                    footerStatusLabel.setText("Save failed: " + e.getMessage());
                    applyButton.setDisable(false);
                    saveAndCloseButton.setDisable(false);
                    showError("Failed to Save Credentials", e.getMessage());
                });
            }
        });
    }

    private void deleteSingleSecret(SecretKey key) {
        NasConfig cfg = readConfigFromUi();
        executor.submit(() -> {
            getNasManagerService().deleteStoredSecret(cfg, key);
            Platform.runLater(() -> {
                switch (key) {
                    case CONNECTION_URL -> connectionUrlField.clear();
                    case ILO_USERNAME -> iloUsernameField.clear();
                    case ILO_PASSWORD -> iloPasswordField.clear();
                    case SSH_PRIVATE_KEY -> sshPrivateKeyArea.clear();
                    case SSH_KEY_PASSPHRASE -> sshKeyPassphraseField.clear();
                    case SSH_PASSWORD -> separateSshPasswordField.clear();
                    case DMCRYPT_PASSPHRASE -> dmCryptPasswordField.clear();
                    case NAS_SSH_HOST -> nasOsHostField.clear();
                    case NAS_SSH_USERNAME -> nasOsUsernameField.setText("administrator");
                    case NAS_SSH_PASSWORD -> nasOsPasswordField.clear();
                }
                this.workingCredentials = readCredentialsFromUi();
                if (onApplied != null) {
                    onApplied.accept(readConfigFromUi(), this.workingCredentials);
                }
                footerStatusLabel.setText("Cleared '" + key.displayName() + "' from " + getNasManagerService().getSecretStore().backendName() + ".");
                refreshVaultInspectionAsync();
            });
        });
    }

    // --- FXML Actions ---

    @FXML
    void applyAction(ActionEvent event) {
        saveAll(false);
    }

    @FXML
    void saveAndCloseAction(ActionEvent event) {
        saveAll(true);
    }

    @FXML
    void closeAction(ActionEvent event) {
        if (stage != null) {
            stage.close();
        }
    }

    @FXML
    void probeIloAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();
        if (creds.target().isEmpty()) {
            showInlineResult(redfishTestResultLabel, false, "Enter an iLO Connection URL or IP first.");
            return;
        }
        probeIloButton.setDisable(true);
        showInlineResult(redfishTestResultLabel, true, "Probing " + creds.target().redfishBaseUrl() + "/redfish/v1/...");

        executor.submit(() -> {
            try {
                RedfishParser.ServiceRootInfo info = getNasManagerService().probeIlo(
                        creds.connectionUrl(), cfg.trustSelfSignedTls());
                Platform.runLater(() -> {
                    showInlineResult(redfishTestResultLabel, true,
                            "Reachable: " + info.product() + " (" + info.iloVersion() + ", Redfish " + info.redfishVersion() + ")");
                    probeIloButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    showInlineResult(redfishTestResultLabel, false, "Probe failed: " + e.getMessage());
                    probeIloButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void testRedfishAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();
        if (!creds.hasConnectionTarget() || !creds.hasIloPassword()) {
            showInlineResult(redfishTestResultLabel, false, "Enter Connection URL, Username, and iLO Password to test Redfish login.");
            return;
        }
        testRedfishButton.setDisable(true);
        showInlineResult(redfishTestResultLabel, true, "Authenticating with HPE iLO Redfish...");

        executor.submit(() -> {
            try {
                NasStatus status = getNasManagerService().fetchStatus(cfg, creds);
                Platform.runLater(() -> {
                    showInlineResult(redfishTestResultLabel, true,
                            "Authenticated! " + status.model() + " (" + status.iloVersion()
                                    + ") — Power: " + status.powerState() + ", Health: " + status.health());
                    testRedfishButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    showInlineResult(redfishTestResultLabel, false, "Redfish login failed: " + e.getMessage());
                    testRedfishButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void testSshAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();
        if (!creds.hasConnectionTarget()) {
            showInlineResult(sshTestResultLabel, false, "Enter Connection URL and iLO Username in Section 1 first.");
            return;
        }
        testSshButton.setDisable(true);
        showInlineResult(sshTestResultLabel, true,
                "Testing iLO SSH to " + creds.iloUsername() + "@" + creds.target().sshHost() + ":" + cfg.sshPort()
                        + " via " + cfg.sshAuthMethod().getDisplayName() + "...");

        executor.submit(() -> {
            try {
                getNasManagerService().testSshConnection(cfg, creds);
                Platform.runLater(() -> {
                    showInlineResult(sshTestResultLabel, true,
                            "iLO SSH connected and authenticated cleanly via " + cfg.sshAuthMethod().getDisplayName() + "!");
                    testSshButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    showInlineResult(sshTestResultLabel, false, "iLO SSH failed: " + e.getMessage());
                    testSshButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void testNasSshAction(ActionEvent event) {
        NasConfig cfg = readConfigFromUi();
        NasCredentials creds = readCredentialsFromUi();
        String nasHost = creds.effectiveNasHost(cfg, "");
        if (nasHost.isBlank()) {
            showInlineResult(nasSshTestResultLabel, false, "Enter the NAS OS Host / IP first.");
            return;
        }
        testNasSshButton.setDisable(true);
        showInlineResult(nasSshTestResultLabel, true,
                "Testing NAS OS SSH to " + creds.effectiveNasUsername(cfg) + "@" + nasHost + ":" + cfg.nasOsSshPort()
                        + " via " + cfg.nasOsSshAuthMethod().getDisplayName() + "...");

        executor.submit(() -> {
            try {
                getNasManagerService().testNasOsSshConnection(cfg, creds, "");
                Platform.runLater(() -> {
                    showInlineResult(nasSshTestResultLabel, true,
                            "NAS OS SSH login succeeded as '" + creds.effectiveNasUsername(cfg) + "@" + nasHost + "'!");
                    testNasSshButton.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    showInlineResult(nasSshTestResultLabel, false, "NAS OS SSH failed: " + e.getMessage());
                    testNasSshButton.setDisable(false);
                });
            }
        });
    }

    @FXML
    void importKeyFileAction(ActionEvent event) {
        File selected = chooseSshKeyFile("Import SSH Private Key into Keyring");
        if (selected != null) {
            try {
                String content = Files.readString(selected.toPath());
                sshPrivateKeyArea.setText(content.strip());
                footerStatusLabel.setText("Loaded key from " + selected.getName() + " — click Save to store in Keyring.");
            } catch (IOException e) {
                showError("Could Not Read Key File", e.getMessage());
            }
        }
    }

    @FXML
    void clearStoredKeyAction(ActionEvent event) {
        sshPrivateKeyArea.clear();
    }

    @FXML
    void resetPromptPatternsAction(ActionEvent event) {
        unlockPromptField.clear();
        loginReadyField.clear();
        footerStatusLabel.setText("Reset VSP prompt patterns to defaults ('"
                + NasConfig.DEFAULT_UNLOCK_PROMPT + "' and '" + NasConfig.DEFAULT_LOGIN_PROMPT + "') — click Save to persist.");
    }

    @FXML
    void browseKeyFileAction(ActionEvent event) {
        File selected = chooseSshKeyFile("Select SSH Private Key File");
        if (selected != null) {
            sshKeyPathField.setText(selected.getAbsolutePath());
        }
    }

    @FXML
    void browseNasKeyFileAction(ActionEvent event) {
        File selected = chooseSshKeyFile("Select NAS OS SSH Private Key File");
        if (selected != null) {
            nasKeyPathField.setText(selected.getAbsolutePath());
        }
    }

    @FXML
    void refreshVaultAction(ActionEvent event) {
        refreshVaultInspectionAsync();
        footerStatusLabel.setText("Refreshed Keyring status at " + LocalTime.now().format(TIME_FMT));
    }

    @FXML
    void clearAllVaultAction(ActionEvent event) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.initOwner(stage);
        confirm.setTitle("Clear All Stored Secrets");
        confirm.setHeaderText("Delete all saved HPE iLO & NAS credentials from " + getNasManagerService().getSecretStore().backendName() + "?");
        confirm.setContentText("This removes all stored iLO, SSH VSP, dm_crypt, and NAS OS SSH credentials from the vault.");
        Optional<ButtonType> res = confirm.showAndWait();
        if (res.isEmpty() || res.get() != ButtonType.OK) {
            return;
        }
        NasConfig cfg = readConfigFromUi();
        executor.submit(() -> {
            getNasManagerService().clearAllStoredSecrets(cfg);
            Platform.runLater(() -> {
                iloPasswordField.clear();
                sshPrivateKeyArea.clear();
                sshKeyPassphraseField.clear();
                separateSshPasswordField.clear();
                dmCryptPasswordField.clear();
                nasOsPasswordField.clear();
                this.workingCredentials = readCredentialsFromUi();
                if (onApplied != null) {
                    onApplied.accept(readConfigFromUi(), this.workingCredentials);
                }
                footerStatusLabel.setText("Cleared all stored secrets from " + getNasManagerService().getSecretStore().backendName() + ".");
                refreshVaultInspectionAsync();
            });
        });
    }

    private File chooseSshKeyFile(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        File sshDir = new File(System.getProperty("user.home"), ".ssh");
        if (sshDir.isDirectory()) {
            chooser.setInitialDirectory(sshDir);
        }
        return chooser.showOpenDialog(stage != null ? stage : getViewFactory().getPrimaryStage());
    }

    private static void showInlineResult(Label label, boolean ok, String text) {
        label.setVisible(true);
        label.setManaged(true);
        label.setText(text);
        label.getStyleClass().removeAll("badge-on", "badge-error", "hint-label");
        label.getStyleClass().add(ok ? "badge-on" : "badge-error");
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        if (stage != null) {
            alert.initOwner(stage);
        }
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setContentText(message == null || message.isBlank() ? "An unexpected error occurred." : message);
        alert.showAndWait();
    }
}
