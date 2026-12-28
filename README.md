# HPE iLO NAS Manager (JavaFX)

A multi-module **Java 25 + JavaFX 25** desktop manager for an HPE ProLiant NAS (built and verified on **HPE ProLiant MicroServer Gen10 Plus / HPE iLO 5 v3.23 / Redfish v1.20.0** on Ubuntu) — unlock and run a full-disk-encrypted Linux + Samba (`SMB 3.1.1`) NAS without any commercial NAS appliance.

> **Blog / Visual Feature Showcase:** Read **[docs/BLOG_POST.md](docs/BLOG_POST.md)** for a full end-to-end walkthrough with 20 live screenshots (cold power-off → Redfish Power On → BIOS POST over iLO `vsp` → pre-boot OS LUKS unlock → 4 TB data drive unlock → rootless desktop SMB 3.1.1 mount).

![HPE iLO NAS Manager — Pre-Boot OS LUKS Prompt Over iLO 5 VSP](docs/screenshots/17-preboot-luks-prompt-yellow.png)

It replaces the original `expect` bash scripts (preserved in [`archive/`](archive/)) with a four-stage desktop workflow:

1. **HPE iLO Redfish (HTTPS + JSON)**: Out-of-band server status, BIOS POST state, health, temperatures, fan speeds, power draw, and clean power control (`On`, `GracefulShutdown`, `ForceRestart`, `ForceOff`).
2. **Pre-Boot Initial OS Boot LUKS Unlock via iLO SSH (`vsp`)**: Pure-Java SSH VSP automation (JSch) that reclaims stale VSP locks (`stop /system1/oemHPE_vsp1`), detects both `dracut`/`systemd-cryptsetup` (`Please enter passphrase for disk ...`) and `initramfs-tools` (`unlock disk dm_crypt-0:`) prompts, probes quiet late-reattach sessions via non-submitting `TAB` (`0x09`), unlocks **only the primary OS boot SSD**, waits for real login readiness (`login:` / verified SSH auth past Ubuntu's early-boot `/run/nologin` window), and detaches atomically (`ESC (`).
3. **Post-Boot NAS OS SSH Terminal (`administrator`)**: In-app interactive SSH terminal connecting to the booted NAS Linux OS (`administrator@nas.localdomain`) once Stage 3 finishes—with automatic `/run/nologin` boot-retry handling, automatic fallback to your stored Keyring password when no separate NAS password is set, command history, `Ctrl+C`, and a **`Mask Input`** toggle for `sudo` and unlocking **secondary NAS data drives**.
4. **Native Ubuntu GNOME Keyring Vault (`libsecret-1.so.0`)**: Bound directly via Java 25's Foreign Function & Memory (FFM) API—all 10 connection & secret slots live encrypted in Ubuntu's `Login` keyring, managed from **`Secrets → Manage Connection & Secrets...`** (`Ctrl+K`) and **`Secrets → Keyring Storage Inspector...`**.
5. **Modular NAS Custom Script Runner (`scriptRunner` + `Scripts` Menu / `Ctrl+R`)**: Pluggable `NasScriptBackend` engine kept separate from `iloCore` for system-specific post-boot operations—parses capability tokens directly from script filenames (e.g. `20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh`), includes an interactive **`Scripts → Describe Filename / Token Decoder...`**, injects universal drive environment variables (`HDD_SN1`, `HDD_SN2` / `drives.env`), confirms outcomes via status codes (`10`–`14`), and displays animated **Toast Notifications**.

---

## Quick SSH, VSP & Redfish REST Cheat Sheet

> These commands are also shown up-front in the app's left sidebar (**`QUICK CLI & REST`**) and as one-click copyable commands in **`Help → Quick SSH & Redfish REST Tips...`** (`Ctrl+T` or **`REST & Tips...`**).

```bash
# 1. SSH to the booted NAS Linux host (post-boot administration & secondary data disks)
ssh administrator@nas.localdomain

# 2. SSH to HPE iLO 5 & attach Virtual Serial Port (COM1 / pre-boot initial OS LUKS)
ssh Administrator@ilo.localdomain
# (If authenticating with a 2048-bit RSA key on modern OpenSSH:)
ssh -o PubkeyAcceptedAlgorithms=+ssh-rsa -o HostKeyAlgorithms=+ssh-rsa Administrator@ilo.localdomain
# At </>hpiLO-> prompt:
#   vsp                         -> Attach live COM1 serial console (press 'Esc (' to detach)
#   vsp log                     -> View BMC serial ring buffer ('D' dump, 'L' last page, 'Ctrl-Q' quit)
#   stop /system1/oemHPE_vsp1   -> Reclaim a locked/stale VSP session

# 3. HPE iLO 5 Redfish REST commands (HTTPS + JSON)
# Unauthenticated discovery probe (server model, iLO 5 & Redfish versions)
curl -sk https://ilo.localdomain/redfish/v1/ | jq .

# Check hardware PowerState, BIOS PostState, and Health
curl -sk -u Administrator https://ilo.localdomain/redfish/v1/Systems/1/ \
  | jq '{PowerState, PostState: .Oem.Hpe.PostState, Health: .Status.HealthRollup}'

# Check live power draw (Watts)
curl -sk -u Administrator https://ilo.localdomain/redfish/v1/Chassis/1/Power/ \
  | jq '.PowerControl[0].PowerConsumedWatts'

# Power On / Clean ACPI Graceful Shutdown
curl -sk -u Administrator -X POST https://ilo.localdomain/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ \
  -H 'Content-Type: application/json' -d '{"ResetType":"On"}'
curl -sk -u Administrator -X POST https://ilo.localdomain/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ \
  -H 'Content-Type: application/json' -d '{"ResetType":"GracefulShutdown"}'
```

---

## Documentation & Guides

- **[docs/BLOG_POST.md](docs/BLOG_POST.md)** — **Blog Showcase & Full Visual Feature Walkthrough** (20 live screenshots covering Redfish, pre-boot iLO VSP LUKS unlock, Keyring FFM vault, Script Runner, and rootless Ubuntu SMB 3.1.1 mounts).
- **[USER_MANUAL.md](USER_MANUAL.md)** — **Start here:** One-time NAS GRUB & iLO setup steps, verification commands, credential configuration, daily 4-step pipeline usage, verification checklist, and troubleshooting.
- **[docs/README.md](docs/README.md)** — **Documentation folder index**:
  - **[docs/SCRIPT_CONVENTIONS.md](docs/SCRIPT_CONVENTIONS.md)** — Filename capability token convention (`isadmin_hddkey1_hddsn1_hddsn2_hddkey2`), interactive `Describe` decoder, `drives.env` variables, and confirmation exit codes (`10`–`14`, `20`–`25`).
  - **[docs/DESKTOP_SMB_CLIENT.md](docs/DESKTOP_SMB_CLIENT.md)** — Ubuntu desktop CIFS/Samba (`SMB 3.1.1`) mount/unmount guide and `~/.smbcreds` setup.
  - **[docs/SERVER_AND_SAMBA_SETUP.md](docs/SERVER_AND_SAMBA_SETUP.md)** & **[internal/SERVER_SETUP.md](internal/SERVER_SETUP.md)** — Host `/etc/passwd` UIDs (`administrator=1000`, `nasuser=1001`), 3-SSD LUKS topology, and active Samba `smb.conf`.
  - **[docs/PREBOOT_LUKS_UNLOCK.md](docs/PREBOOT_LUKS_UNLOCK.md)** — Deep dive into HPE iLO 5 VSP buffering (`vsp log`), UEFI `ExitBootServices()` → Linux `ttyS0` handoff, non-submitting `TAB` (`0x09`) probing, and `mpSSH` quirks.
  - **[docs/KEYRING_GUIDE.md](docs/KEYRING_GUIDE.md)** — Tutorial for Ubuntu GNOME Keyring, `libsecret`, `secret-tool`, Seahorse GUI, and Java 25 FFM native bindings.
  - **[docs/GRADLE_UPGRADE.md](docs/GRADLE_UPGRADE.md)** — How and why this repo migrated from `buildSrc/` (`ff5a4a2`) to modern Gradle 9 (`build-logic/`, `libs.versions.toml`, Configuration Cache).

---

## Project Layout

```text
hpe_ilo_nas/
├── gradle/
│   └── libs.versions.toml   # Centralized Gradle Version Catalog
├── build-logic/             # Included build with convention plugins (nas.java-common, nas.java-library, nas.javafx)
├── iloCore/                 # Core iLO/Redfish/VSP/SSH/Keyring backend module (zero host-script coupling)
├── scriptRunner/            # Pluggable host Script Runner SPI + filename-token parser/Describe engine
├── nasGui/                  # JavaFX 25 UI module (MainWindow, SecretsWindow, ScriptRunnerWindow, Conventions/Describe UI, Toasts)
├── application/             # Runnable application launcher (MainNasGui)
├── docs/                    # Maintained technical & convention documentation, BLOG_POST.md & screenshots/
├── internal/                # Server setup docs (UIDs, Samba smb.conf), remote NAS & desktop client scripts
├── archive/                 # Original iLO expect/bash scripts
└── USER_MANUAL.md           # Operator manual, one-time server setup, verification checklist & troubleshooting
```

## Quick Start

```bash
# Run the desktop application
./gradlew :application:run

# Run full build and unit/FXML/Keyring test suite
./gradlew check test
```

## Storage Summary

- **Encrypted Vault (`Ubuntu GNOME Keyring`, schema `com.earthtoernie.hpeilonas`)**: Stores all 10 profile credential slots (`connection-url`, `ilo-username`, `ilo-password`, `ssh-private-key`, `ssh-key-passphrase`, `ssh-password`, `dmcrypt-passphrase`, `nas-ssh-host`, `nas-ssh-username`, `nas-ssh-password`) under `host=profile:default`, `username=default`.
- **Preferences File (`~/.config/hpe-ilo-nas/config.properties`)**: Stores non-secret app options (SSH ports, TLS self-signed toggle, selected SSH auth modes, key file paths, VSP prompt patterns, auto-refresh interval).
