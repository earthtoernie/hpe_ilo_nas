# HPE iLO NAS Manager (JavaFX)

A multi-module **Java 25 + JavaFX 25** desktop manager for an HPE ProLiant NAS (built and verified for **HPE iLO 5 / Redfish v1.20.0** on Ubuntu).

It replaces the original `expect` bash scripts (moved to [`archive/`](archive/)) with a hybrid architecture:
- **HPE iLO Redfish (HTTPS + JSON)** for server status, POST/boot state, health, temperatures, fans, power draw, and clean power control (`On`, `GracefulShutdown`, `ForceRestart`, `ForceOff`).
- **Pure-Java SSH VSP** (via JSch) for attaching to the Virtual Serial Port (`vsp`), streaming live boot console output, automatically answering `unlock disk dm_crypt-0:`, waiting for `login:`, and detaching cleanly (`ESC )`).
- **Sequential 4-Step Top Pipeline Status Bar**: full-width header bar with **`↻ Refresh`** and step-by-step action/contra-action controls:
  1. **iLO / Redfish BMC** (connect & inspect server health / power draw)
  2. **Hardware Power & BIOS POST** (**`Power On`** action / **`Force Power Off`** contra-action)
  3. **Pre-Boot Disk Unlock (`dm_crypt`)** (turns **yellow** when prompted at `unlock disk dm_crypt-0:` waiting for you to press **`Unlock Drive`**; flips to **`Shutdown System`** contra-action once unlocked)
  4. **NAS OS SSH (`administrator`)** (turns **yellow** once the drive is unlocked and `login:` / `sshd` is ready, waiting for you to press **`SSH Login`** to open the in-app interactive **`NAS SSH Terminal`** tab; contra-action **`Disconnect SSH`**)
- **Ubuntu GNOME Keyring (`libsecret-1.so.0`)** bound natively via Java 25's Foreign Function & Memory API — your iLO Connection URL, Username, iLO Redfish password, SSH private key / passphrase / password, `dm_crypt` passphrase, and NAS OS `administrator` SSH credentials are stored encrypted in Ubuntu's system keyring.
- **Dedicated Connection & Secrets Window (`Secrets` menu / `Ctrl+K`)**: organizes credentials into 4 clear pipeline stages plus a **Keyring Storage Inspector** tab showing live vault status for every item.
- **Selectable SSH Authentication**: choose between **SSH Private Key (Stored in Keyring)**, **SSH Private Key File (on Disk)**, **System SSH Agent (`ssh-agent`)**, or **SSH Password**.

## Project Layout

```text
hpe_ilo_nas/
├── gradle/
│   └── libs.versions.toml   # Centralized Gradle Version Catalog
├── build-logic/             # Included build with convention plugins (nas.java-common, nas.java-library, nas.javafx)
├── iloCore/                 # Core backend module (RedfishClient, VspSession/VspAutomation, LibSecretStore, ConfigStore)
├── nasGui/                  # JavaFX 25 UI module (FXML, CSS, ViewFactory, MainWindowController)
├── application/             # Runnable application launcher (MainNasGui)
├── archive/                 # Original bash/expect scripts
├── GRADLE_UPGRADE.md        # Guide explaining the buildSrc -> Gradle 9 build-logic migration & why
└── KEYRING_GUIDE.md         # Tutorial for libsecret, secret-tool CLI, Seahorse GUI, and Java FFM keyring integration
```

> **Documentation Guides:**
> - **[GRADLE_UPGRADE.md](GRADLE_UPGRADE.md)** — How and why this repo migrated from `buildSrc/` (`ff5a4a2`) to modern Gradle 9 (`build-logic/`, `libs.versions.toml`, Configuration Cache).
> - **[KEYRING_GUIDE.md](KEYRING_GUIDE.md)** — Hands-on tutorial for `libsecret`, `secret-tool` (CLI), *Passwords and Keys* (GUI), and how Java 25 binds `libsecret` directly.

## Running the App

```bash
./gradlew :application:run
```

## Running Tests

```bash
./gradlew test
```

## Configuration & Secrets

- Manage all credentials from the menu bar via **`Secrets → Manage Connection & Secrets...`** (`Ctrl+K`) or **`Secrets → Keyring Storage Inspector...`**.
- Saved credentials (Connection URL, iLO username, iLO password, stored SSH private key, SSH key passphrase, separate SSH password, and optional `dm_crypt` passphrase) are stored in **Ubuntu GNOME Keyring** under schema `com.earthtoernie.hpeilonas` (`host=profile:default`, `username=default`), viewable in the built-in **Keyring Storage Inspector** or Ubuntu's *Passwords and Keys* (Seahorse) app.
- Non-secret app preferences (SSH port, TLS toggle, selected SSH auth mode, key file path, VSP prompt patterns, auto-refresh) are stored in `~/.config/hpe-ilo-nas/config.properties`.
