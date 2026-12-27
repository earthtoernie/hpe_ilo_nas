# HPE iLO NAS Manager (JavaFX)

A multi-module **Java 25 + JavaFX 25** desktop manager for an HPE ProLiant NAS (built and verified for **HPE iLO 5 / Redfish v1.20.0** on Ubuntu).

It replaces the original `expect` bash scripts (moved to [`archive/`](archive/)) with a hybrid architecture:
- **HPE iLO Redfish (HTTPS + JSON)** for server status, POST/boot state, health, temperatures, fans, power draw, and clean power control (`On`, `GracefulShutdown`, `ForceRestart`, `ForceOff`).
- **Pure-Java SSH VSP** (via JSch) for attaching to the Virtual Serial Port (`vsp`), streaming live boot console output, automatically answering `unlock disk dm_crypt-0:`, waiting for `login:`, and detaching cleanly (`ESC )`).
- **Ubuntu GNOME Keyring (`libsecret-1.so.0`)** bound natively via Java 25's Foreign Function & Memory API — credentials are stored encrypted in Ubuntu's system keyring instead of plaintext files or CLI arguments.
- **Selectable SSH Authentication**: choose between **SSH Key (`ssh-agent` / Ubuntu Keyring)**, **SSH Private Key File**, or **Password** directly in the UI.

## Project Layout

```text
hpe_ilo_nas/
├── buildSrc/        # Shared Gradle convention plugins (Java 25 toolchain, JUnit 6, Logback)
├── iloCore/         # Core backend module (RedfishClient, VspSession/VspAutomation, LibSecretStore, ConfigStore)
├── nasGui/          # JavaFX 25 UI module (FXML, CSS, ViewFactory, MainWindowController)
├── application/     # Runnable application launcher (MainNasGui)
└── archive/         # Original bash/expect scripts
```

## Running the App

```bash
./gradlew :application:run
```

## Running Tests

```bash
./gradlew test
```
