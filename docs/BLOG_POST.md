# Skip the Commercial NAS Box: Unlocking an Encrypted Ubuntu + Samba NAS on an HPE ProLiant Server with iLO 5

*How I built a Java 25 + JavaFX desktop mission-control app to power on, unlock full-disk LUKS encryption over out-of-band HPE iLO 5 serial, decrypt secondary 4 TB storage arrays, and mount rootless SMB 3.1.1 shares—with zero proprietary NAS OS, zero cloud accounts, and zero plaintext passwords.*

![HPE iLO NAS Manager — Pre-Boot OS LUKS Prompt Ready Over iLO 5 VSP](screenshots/17-preboot-luks-prompt-yellow.png)

---

## Why No Commercial NAS?

If you want fast, private, encrypted network storage at home, the default advice is usually to drop \$600–\$1,200 on a commercial NAS appliance—or dedicate a box to a heavyweight NAS distro with its own web control plane, plugin ecosystem, and abstractions layered on top of Linux.

Sometimes you don't want any of that. You don't want vendor drive lock-in, opaque proprietary firmware, background telemetry, or a black-box OS standing between you and your files. All you really want is:

- **Real enterprise-grade compact hardware**: an **HPE ProLiant MicroServer Gen10 Plus** with **HPE iLO 5** out-of-band management.
- **Plain, boring, rock-solid Ubuntu Server LTS** with **LUKS full-disk encryption** on every single SSD (boot drive + 4 TB data drive + 4 TB mirror backup drive).
- **Plain Samba (`smbd` / SMB 3.1.1)** serving fast, standard file shares to Ubuntu and Windows workstations.

That setup is dead simple, completely transparent, and infinitely maintainable. **Except for one classic headless-server catch:**

> When your OS boot drive is encrypted with LUKS (`dm_crypt-0`), the server halts during pre-boot `dracut` / `initramfs` asking for a passphrase—*before* Linux mounts `/`, *before* networking finishes, and *long before* `sshd` or Samba ever start.

Nobody wants to keep a monitor and keyboard plugged into a server in the closet, or click through a slow browser KVM console every time they want to power on their NAS. And brittle `expect` shell scripts fall apart the moment BIOS POST takes ten seconds longer or an old serial lock is left open.

So I designed **HPE iLO NAS Manager**—a modular **Java 25 + JavaFX 25** desktop app (built and run with **Gradle 9**) that turns cold-booting, unlocking, administering, backing up, and locking down an encrypted DIY HPE ProLiant + Samba NAS into a clean, observable, click-through pipeline.

---

## The Core Idea: A 4-Stage Pipeline + Two-Layer Encryption

Instead of pretending your NAS is a single black box, the app mirrors how a real encrypted Linux server actually boots and operates—left to right across a live **4-step sequential status bar**:

```text
┌─────────────────────┐   ┌─────────────────────┐   ┌──────────────────────────┐   ┌──────────────────────────┐
│ 1 · ILO / REDFISH   │──▶│ 2 · HARDWARE POWER  │──▶│ 3 · INITIAL OS LUKS      │──▶│ 4 · NAS OS SSH (ADMIN)   │
│ Out-of-band HTTPS   │   │ Redfish Power/POST  │   │ Out-of-band iLO SSH VSP  │   │ In-band Linux OS sshd    │
│ Health · Fans · W   │   │ Cold Boot · BIOS    │   │ Unlocks OS SSD (dm_crypt)│   │ Admin · 4TB LUKS · SMB   │
└─────────────────────┘   └─────────────────────┘   └──────────────────────────┘   └──────────────────────────┘
```

1. **Stage 1 — HPE iLO 5 Redfish (`HTTPS + JSON`)**: Talks out-of-band to the BMC over ephemeral `X-Auth-Token` sessions for health rollup, temperatures, fan speeds, BIOS/POST state, and clean ACPI power actions—without ever touching or locking the single-session serial console.
2. **Stage 2 — Hardware Power & BIOS POST**: Powers on the ProLiant via Redfish `ComputerSystem.Reset`, tracks `Oem.Hpe.PostState` (`InPost` → `FinishedPost`), and automatically attaches to the iLO Virtual Serial Port (`COM1`).
3. **Stage 3 — Pre-Boot OS Boot LUKS (`dm_crypt-0` via iLO SSH `vsp`)**: Unlocks **only the primary OS boot SSD** over out-of-band SSH `vsp` (`ttyS0`), waits until Ubuntu truly clears its early-boot `/run/nologin` window and prints `nas login:`, and detaches atomically with `ESC (`. When unlocked, its button flips into the clean contra-action: **`Shutdown System`**.
4. **Stage 4 — Post-Boot NAS OS SSH + Script Runner (`administrator@nas.localdomain`)**: Connects directly to the booted Ubuntu host to administer Samba, unlock the **secondary 4 TB LUKS data & backup SSDs**, run `rsync` mirrors, and mount **SMB 3.1.1** shares rootlessly on your Ubuntu desktop (`~/nas/stuff`).

---

## Feature Walkthrough (Live on Real HPE ProLiant Hardware)

Every screenshot below was captured live while running `./gradlew :application:run` against an **HPE ProLiant MicroServer Gen10 Plus** (`iLO 5 v3.23`, `BIOS U48 v3.78`), **Ubuntu Server LTS**, **3 encrypted Samsung 870 EVO SSDs**, **Samba SMB 3.1.1**, and an **Ubuntu Desktop workstation**.

---

### 1. Mission Control Dashboard & Pipeline State Machine

Opening the app immediately loads saved credentials from Ubuntu's encrypted **GNOME Keyring**, probes HPE iLO 5 over Redfish, and lights up all four pipeline cards using a clear color vocabulary (**Gray** = offline, **Blue** = running, **Amber/Yellow** = action ready, **Green** = online/unlocked, **Red** = error or destructive contra-action):

![Main Pipeline Dashboard — Online & Ready for SSH](screenshots/01-main-pipeline-online.png)

Notice how much useful operational context lives in the left sidebar without cluttering the screen:
- **Live Vault Badge**: Confirms `Vault: Ubuntu GNOME Keyring (libsecret)` is active.
- **Quick CLI & REST Box**: Shows your exact `ssh administrator@nas.localdomain` and `ssh Administrator@ilo.localdomain` commands right up front.
- **Configured Targets & Auth Readiness**: At-a-glance green pills confirming every stage's credentials are ready before you touch power controls.
- **Tucked-Away Emergency Overrides**: Hard hardware resets (`Force Restart Server`, `Force Power Off`) stay collapsed inside *Emergency Hardware Controls* so you can't misclick them.

---

### 2. Cold Boot to Unlocked OS: The Real Pre-Boot iLO VSP Lifecycle

This is the heart of the project—taking an encrypted HPE server from completely powered off to a fully booted Ubuntu + Samba NAS without walking over to the hardware or touching a KVM.

#### Starting Cold & Encrypted at Rest
When you shut the server down (using Step 3's red **`Shutdown System`** contra-action, which fires a clean Redfish ACPI `GracefulShutdown`), Ubuntu cleanly unmounts filesystems, closes LUKS mappers, and powers off. Step 1 stays **Green (`ILO ONLINE`)**, while Step 2 drops to `POWERED OFF` and offers a crisp blue **`Power On`** button:

![Server Powered Off & Encrypted at Rest](screenshots/15-server-powered-off.png)

#### Step 2: Redfish Power On + Live HPE ProLiant BIOS POST over `vsp`
Click **`Power On`** and two protocols work in tandem:
- **Redfish HTTPS** turns the machine on and tracks `Oem.Hpe.PostState` (`InPost`).
- **Pure-Java SSH (`JSch`)** logs into HPE iLO 5 (`</>hpiLO->`), reclaims any stale VSP session automatically (`stop /system1/oemHPE_vsp1`), issues `vsp`, and streams live `COM1` serial output directly into the **iLO VSP Console** tab—so you literally watch `HPE ProLiant System BIOS U48` run memory initialization in real time:

![Live HPE ProLiant BIOS POST Streaming Over iLO 5 VSP](screenshots/16-bios-post-vsp-live.png)

#### Step 3: Catching the Pre-Boot LUKS Prompt (Amber Ready State!)
Here is a subtle Linux + HPE UEFI detail this app solves cleanly: HPE's UEFI firmware mirrors BIOS POST and GRUB to `COM1` (`vsp`) automatically, **but drops serial redirection the instant Linux calls `ExitBootServices()`**. Configuring `/etc/default/grub` with `GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"` (while deliberately leaving `#GRUB_TERMINAL=console` commented out to prevent UEFI `ConSplitter` double-echo!) keeps **both** the physical monitor and iLO `vsp` live seamlessly into `dracut`.

The exact moment `systemd-cryptsetup` prints `Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0):`, Step 3 lights up **Amber (`PROMPTED: OS LUKS`)** and enables **`Unlock Boot LUKS`**:

![Step 3 Highlighted Amber — Pre-Boot OS LUKS Prompt Detected Over iLO VSP](screenshots/17-preboot-luks-prompt-yellow.png)

*(What if you open the app late after the prompt already scrolled past? `VspAutomation` sends a non-submitting `TAB` (`0x09`) probe first—triggering `systemd-ask-password`'s `(no echo)` / `BEL` response without burning one of `cryptsetup`'s retry attempts!)*

#### Unlocking, Waiting Out `/run/nologin`, and Atomic `ESC (` Detach
Clicking **`Unlock Boot LUKS`** sends `Ctrl+U` + your Keyring passphrase straight into the active `vsp` stream (completely redacted from logs and screen). Even better, it handles a classic Ubuntu Server quirk on 4-NIC ProLiant boxes: `ssh.socket` opens TCP port 22 early while `systemd-networkd-wait-online.service` holds `/run/nologin` for unplugged NICs. Rather than detaching too early, the app waits until **`nas login:`** appears on `ttyS0` (or verified SSH authentication actually succeeds), then sends **`ESC (` atomically in a single packet** so raw `ESC` never leaks into GRUB or the host.

Step 3 turns **Green (`OS BOOT UNLOCKED`)**, and Step 4 lights up **Amber (`OS BOOTED · SSH READY`)**:

![OS Boot Drive Unlocked — VSP Detached Atomically, Step 4 SSH Ready](screenshots/18-luks-unlocked-vsp-complete.png)

*(Prefer zero-touch startup? The left sidebar also includes **`Auto Start & Unlock (1-Click)`** to run Steps 2 and 3 unattended from cold power-off straight to `nas login:`.)*

---

### 3. Step 4: Built-In Post-Boot NAS OS SSH Terminal

Click **`SSH Login`** on Step 4 and the app opens an interactive SSH shell right inside the **NAS OS SSH Terminal** tab as `administrator@nas.localdomain`—complete with Up/Down command history, `Ctrl+C`, automatic `/run/nologin` boot-retry, and a **`Mask Input`** toggle so `sudo` passwords or manual passphrases never appear on screen or in history.

Below, you can see the entire "no commercial NAS" stack verified right in the terminal: plain Linux (`tty0 ttyS0` dual consoles active), three encrypted Samsung SSDs (`dm_crypt-0` for `/`, `nasdrive` 3.6 TB unlocked at `/mnt/nasdrive`, `sdb` 3.6 TB backup disk still locked cold), and standard `smbd` serving `[stuff]`:

![Built-In Interactive NAS OS SSH Terminal Showing Plain Ubuntu + LUKS + Samba](screenshots/04-nas-ssh-terminal.png)

---

### 4. Real-Time HPE iLO 5 Hardware Telemetry & System Inventory

Because Stage 1 talks native **HPE iLO 5 Redfish**, you get live out-of-band server health monitoring without installing a single monitoring agent on Ubuntu:

- **Sensors & Telemetry**: Live inlet ambient, CPU, DIMM, chipset, VRM, BMC, PCI zone, and LOM temperatures (`°C`), system fan speeds (`%`), and PSU readings—with optional **Auto (15s)** refresh in the top-right bar.

![Live Redfish Sensors & Telemetry — Temperatures, Fan Speed, Power](screenshots/02-sensors-telemetry.png)

- **System Details**: Server model (`HPE ProLiant MicroServer Gen10 Plus`), iLO 5 firmware, System ROM / BIOS version, hardware serial, Keyring backend, and non-secret preferences path.

![Hardware & Firmware System Details via Redfish](screenshots/03-system-details.png)

---

### 5. Zero Plaintext Passwords: Native Ubuntu GNOME Keyring via Java 25 FFM

A NAS control app handles sensitive keys: iLO Redfish credentials, SSH keys, your pre-boot OS LUKS passphrase, and your NAS administrator password. Storing them in plaintext `.env` or `.properties` files defeats the whole point of encrypting your disks.

Instead of pulling in external native JNI/JNA wrapper libraries or spawning `secret-tool` subprocesses, **`iloCore` uses Java 25's built-in Foreign Function & Memory (FFM) API (`java.lang.foreign`)** to call Ubuntu's pre-installed **`libsecret-1.so.0`** directly—storing all 10 credential slots encrypted inside your OS `Login` keyring (unlocked automatically when you log into Ubuntu!).

#### 4-Stage Connection & Secrets Manager (`Ctrl+K`)
Each card maps 1-to-1 to a pipeline stage and includes live **`Probe URL`**, **`Test Redfish Login`**, **`Test iLO SSH`**, and **`Test NAS OS SSH`** verification buttons:

![Connection & Secrets Manager — Sections 1 & 2 (iLO Redfish & SSH VSP)](screenshots/05-secrets-ilo-and-vsp.png)

Scrolling down reveals Section 3 (**Pre-Boot OS LUKS** + customizable VSP prompt patterns) and Section 4 (**Post-Boot NAS OS SSH**, with support for password, `ssh-agent`, key file, or in-keyring PEM keys):

![Connection & Secrets Manager — Sections 3 & 4 (Pre-Boot LUKS & Post-Boot NAS SSH)](screenshots/06-secrets-luks-and-nas-ssh.png)

#### Live Keyring Storage Inspector
Want to audit exactly what is persisted in your encrypted OS vault vs. kept in memory? Switch to the **Keyring Storage Inspector** tab to inspect all 10 slots, see masked length previews, or wipe individual entries (or the entire vault) in one click:

![Keyring Storage Inspector — Auditing All 10 Encrypted GNOME Keyring Slots](screenshots/07-keyring-storage-inspector.png)

---

### 6. Modular Script Runner: 4 TB LUKS Data Drives, `rsync` Mirrors & Rootless Desktop SMB

Once Ubuntu is booted, your **OS SSD** is unlocked—but your **4 TB primary data SSD (`nasdrive`)** and **4 TB backup SSD (`backupdrive`)** stay safely LUKS-locked until you actually need them.

Rather than hardcoding host-specific drive paths into the core iLO engine, the project keeps a completely separate **`scriptRunner`** module with its own **Script Runner (`Ctrl+R`)** window and three live status cards across the top:
1. **`1 · NAS DATA DRIVE (hddsn1)`** — live mount & disk usage (`2.7T / 3.6T · 79%`)
2. **`2 · NAS BACKUP DRIVE (hddsn2)`** — stays locked cold until you run a backup
3. **`3 · THIS DESKTOP PC (SMB 3.1.1)`** — tracks live workstation mounts with a one-click **`Open ~/nas`** button

#### Remote NAS Scripts (Unlock, `rsync` Mirror, Lock)
Double-click any script on the **Remote NAS Server (9)** tab to unlock one or both 4 TB LUKS drives, mirror shares (`stuff`, `ubuntu_stuff`, `windows_backup`) onto the backup SSD via `rsync`, or cleanly flush and `luksClose` them:

![Script Runner — Remote NAS Server LUKS & Rsync Scripts](screenshots/09-script-runner-remote-nas.png)

#### Rootless Ubuntu Desktop SMB 3.1.1 Mounts (No `sudo`, No `~/.smbcreds`!)
Switch to the **This Desktop PC — SMB (6)** tab to mount any Samba share directly on your Ubuntu workstation using standard `gio mount` (`gvfs-smb` + `gvfs-fuse`). That means **zero `sudo` on your desktop**, **zero extra packages**, **zero plaintext `~/.smbcreds` files**, a clean POSIX symlink at `~/nas/stuff`, and automatic sidebar integration in Ubuntu Files (Nautilus):

![Script Runner — Local Ubuntu Desktop Rootless SMB 3.1.1 Mounts](screenshots/10-script-runner-desktop-smb.png)

#### Verified Execution & Color-Coded Toast Notifications
Every script reports a structured post-condition status code (`10`–`14` for verified outcomes, `20`–`25` for actionable errors), updating the top status cards live and popping animated bottom-right **Toast Notifications**:

- **Unlocking the 4 TB Primary LUKS SSD** (`10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh`) pipes `sudo` and the LUKS key from GNOME Keyring over non-echoed stdin (`setPty=false`), verifies `/dev/mapper/nasdrive` and `/mnt/nasdrive`, updates Card 1 to **`UNLOCKED · MOUNTED`**, and fires a **Green `UNLOCKED · CODE 10`** toast:

![Unlocking 4 TB Primary LUKS Drive — Green CODE 10 Toast Notification](screenshots/19-nasdrive-unlocked-toast.png)

- **Mounting `//nas.localdomain/stuff` on Your Ubuntu Desktop** (`60_local_smbuser__mount-smb-stuff.sh`) mounts via rootless SMB 3.1.1 in 0.2 seconds, symlinks `~/nas/stuff`, updates Card 3 to **`MOUNTED (1)`**, and fires a **Green `UNLOCKED · CODE 10`** toast:

![Mounting SMB 3.1.1 Share Rootlessly on Desktop — Green CODE 10 Toast](screenshots/20-desktop-smb-mounted-toast.png)

- **Locking Everything Back Down** reverses the flow cleanly—first unmounting `~/nas/stuff` on your desktop (**Amber `LOCKED · CODE 12`** toast, Card 3 → `NOT MOUNTED`), then closing idle SMB handles, unmounting `/mnt/nasdrive`, and running `cryptsetup luksClose` on the server (**Amber `LOCKED · CODE 12`** toast, Card 1 → `LOCKED`):

![Unmounting Desktop SMB Share — Amber CODE 12 Toast](screenshots/13-desktop-smb-unmounted-toast.png)

![Unmounting & LUKS-Locking 4 TB Primary NAS Drive — Amber CODE 12 Toast](screenshots/14-nasdrive-locked-toast.png)

---

### 7. Self-Describing Script Filenames & Interactive "Describe" Decoder

One of my favorite design touches in the `scriptRunner` module: **there are no hidden per-script YAML/JSON manifest files**. Every managed script declares its exact privileges, target drives, LUKS keys, and safety guards right in its filename:

```text
20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh
│  └──┬──┘ └──┬──┘ └──┬──┘ └──┬──┘ └──┬──┘  └────────┬────────┘
│     │       │       │       │       │              └─ Action slug ("Unlock All Drives" -> UNLOCK)
│     │       │       │       │       └──────────────── Pipe Drive 2 LUKS key on stdin (Keyring)
│     │       │       │       └──────────────────────── Inject Drive 2 env vars (HDD_SN2 / NAS_BACKUP_*)
│     │       │       └──────────────────────────────── Inject Drive 1 env vars (HDD_SN1 / NAS_DATA_*)
│     │       └──────────────────────────────────────── Pipe Drive 1 LUKS key on stdin (Keyring)
│     └──────────────────────────────────────────────── Elevate via sudo -S (administrator password on stdin line 1)
└────────────────────────────────────────────────────── Menu sort order (20)
```

Click **`? Conventions & Describe`** anytime to view the full built-in token & exit-code reference:

![Script Conventions Reference — Capability Tokens & Confirmation Exit Codes](screenshots/11-script-conventions-reference.png)

Or switch to **Tab 2 (`Interactive Describe / Filename Decoder`)**, pick any script (or type a custom filename), and inspect the exact stdin secret pipeline, injected `drives.env` variables, and post-condition verification before running a single command:

![Interactive Describe Decoder — Full Execution Plan & Clipboard Toast](screenshots/12-interactive-describe-decoder.png)

---

### 8. Transparent by Design: One-Click SSH, VSP & Redfish REST Cheat Sheet

A good homelab GUI should never trap you inside the GUI. Press **`Ctrl+T`** (or click **`REST & Tips...`**) anytime to pull up a live cheat sheet populated with your exact configured hosts—ready to copy-paste straight into a terminal for `ssh`, HPE iLO 5 `vsp` (`vsp log`, `stop /system1/oemHPE_vsp1`), or raw Redfish `curl` + `jq` inspection:

![Quick SSH, VSP & Redfish REST Tips Window](screenshots/08-quick-cli-rest-tips.png)

---

## Under the Hood: Architecture & Running with Gradle 9

The repository is structured as a clean, JPMS-modular **Java 25 + JavaFX 25** multi-module **Gradle 9** project using an included `build-logic/` convention-plugin build, a centralized `gradle/libs.versions.toml` Version Catalog, and Gradle Configuration Cache:

```text
hpe_ilo_nas/
├── build-logic/     # Gradle 9 convention plugins (nas.java-common, nas.java-library, nas.javafx)
├── iloCore/         # Pure backend: Redfish HTTPS, iLO SSH VSP automation, NAS SSH, Java 25 FFM libsecret
├── scriptRunner/    # Pluggable host Script Runner SPI, filename-token parser/Describe engine, desktop SMB runner
├── nasGui/          # JavaFX 25 desktop UI (4-stage pipeline, Secrets/Keyring inspector, Script Runner, Toasts)
├── application/     # Runnable modular launcher (MainNasGui)
├── internal/        # Server setup docs, Samba smb.conf, remote LUKS/rsync scripts & desktop SMB scripts
└── docs/            # Deep-dive engineering guides & this visual blog showcase
```

### Key Tech Stack Highlights
- **Java 25 FFM API (`java.lang.foreign`)** → Direct native binding to `libsecret-1.so.0` (Ubuntu GNOME Keyring) with zero third-party keyring JARs.
- **JDK `java.net.http.HttpClient` + Jackson** → Ephemeral `X-Auth-Token` HPE iLO 5 Redfish client (Systems, Thermal, Power, Reset).
- **JSch (`com.github.mwiede:jsch`)** → Pure-Java SSH client supporting HPE iLO 5's `mpSSH` (`ssh-rsa` compatibility + password fallback), `ssh-agent` (`SSH_AUTH_SOCK`), in-keyring PEM keys, live VSP serial console automation, and post-boot interactive NAS SSH.
- **JavaFX 25** → Dark-mode responsive desktop UI with non-blocking virtual-thread background workers (`Executors.newVirtualThreadPerTaskExecutor()`).

### Running & Testing with Gradle

```bash
# Clone & launch the desktop application
./gradlew :application:run

# Run the full build, FXML binding, VSP automation, script-parser & live GNOME Keyring test suite
./gradlew check test
```

---

## Final Thoughts

You don't need a proprietary NAS box to have a slick, effortless encrypted storage workflow. With an **HPE ProLiant server + iLO 5**, **stock Ubuntu Server**, **LUKS**, and **plain Samba (SMB 3.1.1)**, you keep 100% ownership of your hardware, filesystems, and encryption keys—while **HPE iLO NAS Manager** bridges the gap between cold, locked metal and a mounted `~/nas/stuff` folder on your desktop in just a few clicks.

### Dive Deeper in the Repo
- **[USER_MANUAL.md](../USER_MANUAL.md)** — Complete one-time GRUB (`console=tty0 console=ttyS0,115200n8`), HPE iLO 5 `vsp log`, and operator walkthrough.
- **[PREBOOT_LUKS_UNLOCK.md](PREBOOT_LUKS_UNLOCK.md)** — Deep dive on UEFI `ExitBootServices()`, non-submitting `TAB` (`0x09`) probing, atomic `ESC (` detaching, and Ubuntu's `/run/nologin` window.
- **[KEYRING_GUIDE.md](KEYRING_GUIDE.md)** — Hands-on tutorial for Ubuntu GNOME Keyring, `secret-tool`, Seahorse, and Java 25 FFM `libsecret` bindings.
- **[SCRIPT_CONVENTIONS.md](SCRIPT_CONVENTIONS.md)** — Full filename token grammar, stdin secret protocol, and status codes.
- **[DESKTOP_SMB_CLIENT.md](DESKTOP_SMB_CLIENT.md)** — Rootless Ubuntu `gio mount` SMB 3.1.1 setup.
