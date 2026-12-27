# HPE iLO NAS Manager — User Manual, Setup & Verification Guide

This manual covers:
1. **One-time manual setup steps** on your NAS Linux OS and HPE iLO 5 (with exact commands to verify each step).
2. **Configuring credentials & secrets** in the Ubuntu GNOME Keyring via the app's **Connection & Secrets** window.
3. **Daily operation** using the 4-step sequential top status bar, pre-boot OS LUKS unlock, post-boot NAS SSH terminal, and clean system shutdown.
4. **End-to-end verification checklist & troubleshooting**.

---

## Quick Front-Page CLI & Redfish REST Reference

*(Also accessible inside the app via the compact **`QUICK CLI & REST`** sidebar box or **`Help → Quick SSH & Redfish REST Tips...` / `Ctrl+T`**.)*

| Target | Command |
| --- | --- |
| **NAS Host SSH** *(post-boot OS & secondary disks)* | `ssh administrator@nas.localdomain` |
| **HPE iLO 5 SSH** *(password)* | `ssh Administrator@ilo.localdomain` |
| **HPE iLO 5 SSH** *(2048-bit RSA key)* | `ssh -o PubkeyAcceptedAlgorithms=+ssh-rsa -o HostKeyAlgorithms=+ssh-rsa Administrator@ilo.localdomain` |
| **iLO VSP Console Commands** *(at `</>hpiLO->`)* | `vsp` *(attach `COM1`)* · `Esc (` *(detach)* · `vsp log` *(view serial buffer)* · `stop /system1/oemHPE_vsp1` *(clear busy lock)* |
| **Redfish Probe** *(no auth)* | `curl -sk https://ilo.localdomain/redfish/v1/ \| jq .` |
| **Redfish Power / POST / Health** | `curl -sk -u Administrator https://ilo.localdomain/redfish/v1/Systems/1/ \| jq '{PowerState, PostState: .Oem.Hpe.PostState, Health: .Status.HealthRollup}'` |
| **Redfish Power Consumption** | `curl -sk -u Administrator https://ilo.localdomain/redfish/v1/Chassis/1/Power/ \| jq '.PowerControl[0].PowerConsumedWatts'` |
| **Redfish Power On** | `curl -sk -u Administrator -X POST https://ilo.localdomain/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ -H 'Content-Type: application/json' -d '{"ResetType":"On"}'` |
| **Redfish Graceful Shutdown** | `curl -sk -u Administrator -X POST https://ilo.localdomain/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/ -H 'Content-Type: application/json' -d '{"ResetType":"GracefulShutdown"}'` |

---

## 1. Architecture & Two-Stage Disk Encryption Overview

Your HPE ProLiant NAS uses **two separate encryption/access layers**, reflected directly in the app's 4-step top status bar:

```text
┌─────────────────────┐   ┌─────────────────────┐   ┌──────────────────────────┐   ┌──────────────────────────┐
│ 1 · ILO / REDFISH   │──▶│ 2 · HARDWARE POWER  │──▶│ 3 · INITIAL OS LUKS      │──▶│ 4 · NAS OS SSH (ADMIN)   │
│ Out-of-band HTTPS   │   │ Redfish Power/POST  │   │ Out-of-band iLO SSH VSP  │   │ In-band Linux OS sshd    │
└─────────────────────┘   └─────────────────────┘   └──────────────────────────┘   └──────────────────────────┘
```

- **Stage 3 — Initial Pre-Boot OS Boot LUKS (`dm_crypt-0` via iLO SSH `vsp`)**:
  Unlocks **only the primary OS boot SSD** (e.g. `Samsung_SSD_870`) during pre-boot `dracut` / `initramfs`, before Linux mounts `/` or starts `sshd`. Because the OS network stack is not running yet, this step talks out-of-band to **HPE iLO 5 SSH (`vsp` → `COM1` / `ttyS0`)**. Its contra-action (**`Shutdown System`**) cleanly shuts down the whole server and re-locks the drive.
- **Stage 4 — Post-Boot NAS OS SSH (`administrator@<nas-host>`)**:
  Once Stage 3 unlocks the OS boot SSD and Ubuntu starts `sshd`, Stage 4 opens an **in-app interactive SSH shell** directly to the booted NAS Linux OS as `administrator`. Any **secondary NAS data drives / storage pools** are unlocked and managed post-boot from this OS shell.

### How & Why We Use HPE iLO 5 Redfish Alongside SSH `vsp`

Instead of driving everything blindly through SSH `expect` scripts, the app pairs **HPE iLO 5 Redfish (`HTTPS + JSON`)** with **JSch SSH (`vsp`)** so each protocol handles what it does best:

| Redfish Endpoint (`RedfishClient.java`) | What It Provides |
| --- | --- |
| `GET /redfish/v1/` *(no auth)* | Fast startup probe returning server model (`ProLiant MicroServer Gen10 Plus`), iLO 5 firmware (`v3.23`), and Redfish version (`1.20.0`). |
| `POST /redfish/v1/SessionService/Sessions/` + `DELETE` | Ephemeral `X-Auth-Token` sessions closed immediately in `try-with-resources` so iLO's session table never leaks or fills up. |
| `GET /redfish/v1/Systems/1/` | Exact hardware `PowerState` (`Off`/`On`), HPE OEM `Oem.Hpe.PostState` (`InPost` → `InPostDiscoveryStart` → `InPostDiscoveryComplete` → `FinishedPost`), `Status.HealthRollup`, BIOS version, serial number, and OS `HostName`. |
| `GET /redfish/v1/Chassis/1/Thermal/` & `/Power/` | Live temperature sensors, fan speeds (`%`), PSU status, and real-time watt draw (`PowerConsumedWatts`). |
| `POST /redfish/v1/Systems/1/Actions/ComputerSystem.Reset/` | Clean hardware & ACPI power actions (`On`, `GracefulShutdown`, `ForceRestart`, `ForceOff`). |

**Why Redfish + SSH `vsp` works better than SSH alone:**
1. **No VSP port contention**: HPE iLO 5 allows only **one** active `vsp` session at a time (`/system1/oemHPE_vsp1`). Redfish status and auto-refresh polls run over HTTPS in ~150 ms without ever touching or locking `COM1`.
2. **Exact BIOS POST → Linux pre-boot boundary**: Only Redfish reports `Oem.Hpe.PostState = FinishedPost`, which tells the pipeline bar the exact moment UEFI BIOS finished POST and handed off to GRUB / pre-boot LUKS (lighting up Step 3 in **Yellow**).
3. **Clean ACPI shutdown & hardware telemetry**: Step 3's contra-action (**`Shutdown System`**) uses Redfish `GracefulShutdown` to trigger a clean Linux ACPI shutdown that unmounts filesystems and locks LUKS volumes safely, while supplying thermal/wattage telemetry unavailable over `vsp`.
4. **Why SSH `vsp` is still required**: HPE iLO 5 Redfish does not stream interactive serial console I/O (`/redfish/v1/Managers/1/` exposes `SerialConsole.ConnectTypesSupported: ["SSH", "IPMI", "Oem"]`), making SSH `vsp` the dedicated transport for pre-boot LUKS console input/output.

---

## 2. One-Time Manual Setup Steps (and How to Verify Each)

### Step A — Enable Simultaneous Display (`tty0`) + Serial (`ttyS0`) in GRUB on the NAS Host

> **Status on `nas.localdomain`:** **Already applied and verified live!** `/etc/default/grub` has been backed up to `/etc/default/grub.bak`, updated with `GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"`, regenerated into `/boot/grub/grub.cfg` via `sudo update-grub`, and `serial-getty@ttyS0.service` is `enabled` and `active` (`nas login:` verified over HPE iLO 5 `vsp`). Keep the reference below if you ever reinstall Ubuntu or migrate to another host.
>
> **Why this is required:** HPE BIOS redirects `COM1` (`vsp`) automatically during BIOS POST and UEFI GRUB, **but UEFI serial redirection stops as soon as Linux boots (`ExitBootServices()`)**. Adding **both** `tty0` (physical monitor) and `ttyS0,115200n8` (iLO VSP `COM1`) to `GRUB_CMDLINE_LINUX` ensures **both the physical display and iLO serial port work at the same time** across GRUB, the pre-boot LUKS prompt, and post-boot `login:`.

#### Manual Procedure (run once on the NAS Linux host: `ssh administrator@nas.localdomain`)

1. Log into Ubuntu on the NAS (`ssh administrator@nas.localdomain`, or unlock once via physical keyboard / HPE iLO 5 HTML5 Integrated Remote Console at `https://<ilo-host>/irc.html`).
2. Back up `/etc/default/grub` and open it in an editor:
   ```bash
   sudo cp /etc/default/grub /etc/default/grub.bak
   sudo nano /etc/default/grub
   ```
3. Configure `/etc/default/grub` for **dual display + serial** (never specify `ttyS0` without `tty0`, or the physical display would stop receiving prompts):
   ```ini
   GRUB_CMDLINE_LINUX_DEFAULT=""

   # Register BOTH physical monitor (tty0) and iLO VSP (ttyS0 @ 115200 8N1) as active kernel consoles
   GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"

   # Leave GRUB_TERMINAL commented out on HPE ProLiant UEFI systems (see why below):
   #GRUB_TERMINAL=console
   ```
   > **Why `#GRUB_TERMINAL=console` is left commented out (the UEFI + GRUB "Double-Echo" problem):**
   > - Generic Linux serial tutorials often tell you to set `GRUB_TERMINAL="console serial"`. That advice applies to machines **without** firmware serial redirection, where GRUB itself must open the `0x3F8` (`COM1`) UART directly.
   > - On **HPE ProLiant UEFI servers** (`VirtualSerialPort=Com1Irq4`, `SerialConsolePort=Auto`), HPE's UEFI firmware (`ConSplitterDxe`) **already multiplexes** UEFI `ConOut`/`ConIn` across **both** physical VGA/USB and `COM1` (`vsp`) while UEFI Boot Services are running. With `#GRUB_TERMINAL=console` left at its default, GRUB writes once to UEFI `ConOut` and HPE firmware mirrors it cleanly to both your monitor and `vsp`.
   > - If you *also* enable `GRUB_TERMINAL="console serial"` on HPE UEFI, **two drivers talk to `COM1` (`0x3F8`) at the same time**:
   >   1. **Double-echoed / garbled output (`TX`)**: Every character GRUB prints is sent once through UEFI `ConOut` (which HPE firmware transmits out `COM1`) **and** a second time through GRUB's own `0x3F8` `serial` driver—producing duplicated characters (`GGRRUUBB`) and colliding ANSI escape sequences on `vsp`.
   >   2. **Corrupted keystrokes (`RX` FIFO race)**: When you type in `vsp` (especially multi-byte keys like `Down Arrow` = `ESC [ B`), HPE's UEFI serial timer and GRUB's `0x3F8` poller compete for bytes from the same UART receive FIFO, splitting escape codes into stray `ESC` presses or dropping letters.
   > - **Why `GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"` never double-echoes**: As soon as GRUB boots Linux, the kernel's EFI stub calls UEFI `ExitBootServices()`, which **terminates HPE UEFI serial redirection completely**. From that exact handoff forward, only the Linux kernel drives `tty0` and `ttyS0`—giving you seamless dual display + serial across BIOS → GRUB → pre-boot LUKS → OS `login:` with zero overlap.
   >
   > **How dual `console=` ordering works in Linux:**
   > - Kernel messages and **`systemd-tty-ask-password-agent` (your pre-boot LUKS prompt)** attach to **every** console listed in `/sys/class/tty/console/active`—so **both** the physical monitor (`tty0`) and iLO `vsp` (`ttyS0`) display `Please enter passphrase for disk ...` and accept your passphrase simultaneously.
   > - Whichever `console=` is listed **last** becomes `/dev/console` (where `systemd` prints `[  OK  ] Started ...` service lines):
   >   - `console=tty0 console=ttyS0,115200n8` *(applied on `nas.localdomain`)* streams `[  OK  ]` service lines to **iLO VSP** while still showing kernel messages, the LUKS prompt, and `tty1` login on the physical monitor.
   >   - Swap to `console=ttyS0,115200n8 console=tty0` if you prefer `[  OK  ]` service lines on the **physical monitor** (iLO VSP will still receive kernel messages, the LUKS prompt, and the `ttyS0` `login:` prompt).
4. Rebuild the GRUB configuration on the NAS:
   ```bash
   sudo update-grub
   ```
5. Enable systemd's serial `login:` prompt (`agetty`) on `ttyS0` (alongside Ubuntu's default `getty@tty1` on the physical monitor) so **both** display and serial present `login:` once booted:
   ```bash
   sudo systemctl enable --now serial-getty@ttyS0.service
   ```

#### How to Verify Step A on the NAS Host

1. **Before rebooting**, confirm both `console=tty0` and `console=ttyS0,115200n8` were written into `/boot/grub/grub.cfg`:
   ```bash
   sudo grep -E '^\s*linux\s+' /boot/grub/grub.cfg | head -n 4
   ```
   *Expected:* `linux /vmlinuz-... console=tty0 console=ttyS0,115200n8`.

2. **After rebooting**, confirm Linux activated **both** consoles simultaneously:
   ```bash
   cat /proc/cmdline
   cat /sys/class/tty/console/active
   cat /proc/consoles
   systemctl is-active getty@tty1.service serial-getty@ttyS0.service
   ```
   *Expected:*
   - `/sys/class/tty/console/active` outputs: `tty0 ttyS0`
   - `/proc/consoles` lists **both** `tty0` and `ttyS0`
   - Both `getty@tty1.service` (physical display) and `serial-getty@ttyS0.service` (iLO VSP) report `active`

---

### Step B — Special HPE iLO 5 & BIOS Configurations for Virtual Serial Port & VSP Buffer

During live hardware setup on your `ProLiant MicroServer Gen10 Plus` (`iLO 5 v3.23`, `BIOS U48 v3.78`), the following specific iLO 5 and BIOS configurations were verified and enabled so Virtual Serial Port (`vsp`) and serial history buffering work reliably:

1. **Enabled HPE iLO 5 Hardware VSP Ring Buffer (`oemHPE_vsp_log_enable=yes`)**:
   - By default, HPE iLO 5 ships with `oemHPE_vsp_log_enable=no` (causing `vsp log` to fail with `VSP Logging is not enabled`).
   - We enabled it permanently on your iLO 5 via SMASH CLP over SSH (`ssh Administrator@ilo.localdomain`):
     ```text
     </>hpiLO-> set /map1/config1 oemHPE_vsp_log_enable=yes
     ```
   - **What this does**: HPE iLO 5 now continuously records `COM1` serial output into an internal BMC RAM ring buffer even when no SSH session is connected.
   - **How to verify or inspect the buffer manually**:
     ```text
     </>hpiLO-> show /map1/config1
     # Confirm: oemHPE_vsp_log_enable=yes

     </>hpiLO-> vsp log
     # Inside playback: press 'D' to dump full history, 'L' for most recent page, 'Ctrl-Q' to exit
     ```
     *(When enabled with an iLO Advanced license, the compressed buffer endpoint is also listed in Redfish `/redfish/v1/Managers/1/` under `Oem.Hpe.Links.VSPLogLocation` → `/sol.log.gz`, alongside the live VGA snapshot `/images/thumbnail.bmp`.)*

2. **Verified VSP Target State & Automatic Stale-Lock Reset (`/system1/oemHPE_vsp1`)**:
   - HPE iLO 5 exposes the Virtual Serial Port state object at `/system1/oemHPE_vsp1`:
     ```text
     </>hpiLO-> show /system1/oemHPE_vsp1
     # Confirm: enabledstate=enabled
     ```
   - Because HPE iLO 5 permits only one active `vsp` session, an unclosed SSH session causes `vsp` to return `Virtual Serial Port is currently in use by another session`. Both our app (`VspAutomation.java`) and manual CLI recovery reclaim it via:
     ```text
     </>hpiLO-> stop /system1/oemHPE_vsp1
     ```

3. **Verified HPE ProLiant UEFI BIOS Serial Port Mapping**:
   - Checked via Redfish `GET /redfish/v1/Systems/1/Bios/` (also viewable during boot via `F9 → System Configuration → BIOS/Platform Configuration (RBSU) → System Options → Serial Port Options`):
     - `VirtualSerialPort`: `Com1Irq4` *(routes `COM1` / `0x3F8` IRQ 4 internally to iLO `vsp`)*
     - `SerialConsoleBaudRate`: `BaudRate115200` *(`115200 8N1` — must match `115200n8` in GRUB)*
     - `SerialConsoleEmulation`: `Vt100Plus`
     - `SerialConsolePort`: `Auto`
     - `EmsConsole`: `Disabled`
   - *(Note: HPE iLO's `textcons` command only works in legacy VGA text mode and prints `Monitor is in graphics mode` once Linux KMS loads—which is why UART `vsp` on `COM1` + GRUB `console=ttyS0,115200n8` is required.)*

4. **Enabled JSch `ssh-rsa` Compatibility (& Optional 2048-bit RSA SSH Key Setup)**:
   HPE iLO 5 (`SSH-2.0-mpSSH_0.2.1`) **only accepts 2048-bit RSA (`ssh-rsa`) public keys** and does not advertise RFC 8332 `server-sig-algs`.
   - In code ([`SshSessionFactory.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/SshSessionFactory.java)), we enabled `ssh-rsa` in `PubkeyAcceptedAlgorithms` and `server_host_key` (plus `diffie-hellman-group14-sha1` in `kex` and automatic fallback to your shared iLO password during VSP sessions).
   - If you want passwordless SSH key auth to iLO 5, generate a 2048-bit RSA key (`ed25519` is not supported by iLO 5):
     ```bash
     ssh-keygen -t rsa -b 2048 -C "ilo5-vsp" -f ~/.ssh/ilo_rsa
     ```
     Upload `~/.ssh/ilo_rsa.pub` in the iLO 5 Web UI (**Security → Access Settings / Secure Shell Key**) and verify from Ubuntu:
     ```bash
     ssh -o PubkeyAcceptedAlgorithms=+ssh-rsa -o HostKeyAlgorithms=+ssh-rsa \
         -i ~/.ssh/ilo_rsa Administrator@ilo.localdomain
     ```

---

### Step C — Verify Your Ubuntu Desktop Workstation

From the project root (`hpe_ilo_nas/`), run the automated build and test suite:

```bash
./gradlew check test
```

*Expected:* `BUILD SUCCESSFUL` — this verifies Java 25, JavaFX 25, JSch key loading, FXML UI bindings, and a live round-trip against Ubuntu GNOME Keyring (`libsecret-1.so.0`).

---

## 3. Launching & Configuring the App

### Starting the App

```bash
./gradlew :application:run
```

### Setting Up Credentials (`Secrets → Manage Connection & Secrets...` or `Ctrl+K`)

Open **`Secrets → Manage Connection & Secrets...`** from the top menu bar (or click **`Connection & Secrets...`** in the left sidebar). Configure the 4 sections matching the 4 pipeline steps:

1. **Section 1 — iLO Connection & Redfish API (Pre-OS Status & Power)**
   - **iLO Connection URL or Host**: e.g. `https://ilo.localdomain` or `https://192.168.1.10`
   - **iLO Username**: `Administrator`
   - **iLO Login / Redfish Password**: Your HPE iLO password
   - Click **`Probe URL`** (verifies HTTPS reachability) and **`Test Redfish Login`** (verifies credentials and displays server model, power state, and health).

2. **Section 2 — iLO SSH & Virtual Serial Port (VSP Console Auth)**
   - Choose how the app authenticates over SSH (port `22`) to HPE iLO:
     - **`SSH Private Key (Stored in Keyring)`**: Click **`Import Key File...`** (e.g. `~/.ssh/ilo_rsa`) to store the PEM directly inside Ubuntu GNOME Keyring.
     - **`SSH Private Key File (on Disk)`**: Point to a key file path on disk + optional passphrase.
     - **`System SSH Agent (ssh-agent)`**: Uses unlocked keys in `$SSH_AUTH_SOCK` (and automatically falls back to your Section 1 iLO password during VSP sessions if *"Reuse iLO Login Password"* is enabled).
     - **`SSH Password`**: Uses your Section 1 iLO password (or a separate iLO SSH password).
   - Click **`Test iLO SSH`** to verify iLO SSH authentication immediately.

3. **Section 3 — Initial Pre-Boot OS LUKS Unlock (via iLO SSH VSP)**
   - **Initial OS Boot LUKS Passphrase (`dm_crypt-0`)**: Passphrase for your primary OS boot SSD (`Samsung_SSD_870`).
   - Check *"Store initial OS boot LUKS passphrase in Keyring"*, or uncheck it if you prefer to be prompted on-demand each time you click **`Unlock Boot LUKS`**.
   - **Boot Prompt Patterns**: Leave blank to use the built-in defaults shown in grey (`Default: Please enter passphrase for disk` and `Default: login:`), or enter a custom match string and click **`Reset to Defaults`** anytime to restore the defaults.

4. **Section 4 — Post-Boot NAS OS SSH Login (Administrator Shell & Secondary Disks)**
   - **NAS OS Host / IP**: Your booted Ubuntu NAS IP or hostname on the LAN (e.g. `192.168.1.60` or `nas.localdomain` — **separate** from the iLO BMC IP `192.168.1.10`).
   - **Administrator Username**: Defaults to `administrator`.
   - **NAS OS SSH Authentication Method**: Select `SSH Password` (and enter the Linux `administrator` password) or any SSH key / `ssh-agent` option.
   - *(Once the NAS OS is booted, click **`Test NAS OS SSH`** to verify login.)*

5. Click **`Save & Close`**.
   - Switch to the **`Keyring Storage Inspector`** tab anytime (`Secrets → Keyring Storage Inspector...`) to view exact vault status for all 10 credential slots or clear individual items.

---

## 4. Daily Operation: The 4-Step Sequential Top Status Bar

At the top of the main window, the 4 pipeline cards progress from left to right, paired with **`↻ Refresh`**, **`Auto (15s)`**, and **`Cancel Task`** on the right:

| Card Color | Meaning |
| --- | --- |
| **Gray** | Offline / waiting for an earlier stage |
| **Blue** | Operation actively running (powering on, streaming VSP, or connecting SSH) |
| **Yellow / Amber** | **Prompted / Action Ready** — waiting for you to press the step's button |
| **Green** | Completed / online (button switches to that step's contra-action) |
| **Red** | Unreachable or authentication error |

### Step-by-Step Boot & Login Walkthrough

1. **Step 1 (`1 · ILO / REDFISH`)**:
   - On launch (or when clicking **`↻ Refresh`**), Step 1 authenticates to HPE iLO Redfish and turns **Green (`ILO ONLINE`)**, displaying health and live power draw in watts.

2. **Step 2 (`2 · HARDWARE POWER`)**:
   - When the server is off, click **`Power On`**.
   - Redfish powers on the server, polls BIOS POST states (`InPost` → `InPostDiscoveryComplete` → `FinishedPost`), and automatically attaches **iLO VSP** in the **`iLO VSP Console (Initial OS Boot LUKS)`** tab so you can watch BIOS, GRUB, and Linux boot messages live.

3. **Step 3 (`3 · INITIAL OS LUKS (ILO VSP)`)**:
   - As soon as Linux `dracut` prints `Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0):` (or `unlock disk dm_crypt-0:`), Step 3 lights up **Yellow (`PROMPTED: OS LUKS`)**.
   - Press **`Unlock Boot LUKS`**:
     - The app sends `Ctrl+U` + your initial OS LUKS passphrase (redacted from logs/console) into the open VSP stream.
     - It watches both `COM1` (for `login:`) and your NAS OS SSH port (`SSH-2.0` banner) in parallel, then detaches VSP atomically (`ESC (`).
   - Step 3 turns **Green (`OS BOOT UNLOCKED`)**, and its button becomes the contra-action: **`Shutdown System`**.
   - *(Tip: If you ever prefer a single unattended click from cold off through OS boot unlock, click **`Auto Start & Unlock (1-Click)`** under Quick Tools in the left sidebar.)*

4. **Step 4 (`4 · NAS OS SSH (ADMIN)`)**:
   - Once the OS boot drive is unlocked, Step 4 turns **Yellow (`OS BOOTED · SSH READY`)**.
   - Press **`SSH Login`**:
     - The app logs into `administrator@<nas-host>` (retrying automatically for up to 14 seconds if `sshd` is still finishing startup) and switches to the **`NAS OS SSH Terminal (Administrator / Post-Boot)`** tab.
     - Step 4 turns **Green (`NAS SSH CONNECTED`)** (contra-action: **`Disconnect SSH`**).
   - Inside the **`NAS OS SSH Terminal`** tab:
     - Run normal commands (`Up` / `Down` arrows cycle command history; **`Ctrl+C`** sends SIGINT).
     - Toggle **`Mask Input`** whenever entering sensitive input such as a `sudo` password or a passphrase to unlock **secondary NAS data drives**, so secrets are never echoed to the terminal screen or command history.

### Shutting Down the Whole System

- Click **`Shutdown System`** (the red contra-action button on **Step 3** when unlocked, or `Actions → Shutdown Whole System (Graceful)`).
- After confirmation, the app disconnects any open NAS SSH terminal session, sends Redfish `GracefulShutdown` (clean Linux ACPI shutdown that unmounts filesystems and locks all LUKS volumes), and polls Redfish every 4 seconds until Step 2 returns to `POWERED OFF`.
- Emergency hardware overrides (**`Force Restart Server`** and **`Force Power Off`**) are tucked inside the collapsed *Emergency Hardware Controls* pane at the bottom of the left sidebar so they cannot be clicked accidentally.

---

## 5. End-to-End Verification Checklist

After adding `console=tty0 console=ttyS0,115200n8` to `/etc/default/grub` and running `sudo update-grub` on the NAS:

1. [ ] **Save & Test Credentials**: Open `Secrets → Manage Connection & Secrets...` (`Ctrl+K`), fill Sections 1–4, verify **`Test Redfish Login`** and **`Test iLO SSH`** turn green, and click **`Save & Close`**.
2. [ ] **Verify Clean Shutdown**: With the NAS running, click **`↻ Refresh`**, then click **`Shutdown System`** on Step 3 and confirm Step 2 reaches **`POWERED OFF`**.
3. [ ] **Verify Cold Power On & Live VSP**: Click **`Power On`** on Step 2; confirm BIOS POST and GRUB messages stream in the *iLO VSP Console* tab and Step 2 transitions `BIOS POSTING...` → `POWERED ON`.
4. [ ] **Verify Yellow Pre-Boot LUKS Prompt**: Confirm `Please enter passphrase for disk ...` appears in the VSP console and Step 3 turns **Yellow (`PROMPTED: OS LUKS`)**.
5. [ ] **Verify Initial OS LUKS Unlock**: Click **`Unlock Boot LUKS`** on Step 3; confirm the passphrase is never echoed in plaintext, VSP detaches cleanly at `login:` / `sshd` ready, Step 3 turns **Green (`OS BOOT UNLOCKED`)**, and Step 4 turns **Yellow (`OS BOOTED · SSH READY`)**.
6. [ ] **Verify Post-Boot NAS OS SSH Shell**: Click **`SSH Login`** on Step 4; confirm Step 4 turns **Green (`NAS SSH CONNECTED`)** and run `whoami && cat /proc/consoles` in the *NAS OS SSH Terminal* tab.
7. [ ] **Verify Late Reattach / App Restart**: Close and reopen the app while the NAS is running; confirm saved Keyring secrets auto-load, Steps 1–3 turn **Green**, and Step 4 turns **Yellow (`SSH Login`)** automatically.

---

## 6. Troubleshooting

| Symptom | Cause | Fix |
| --- | --- | --- |
| Physical monitor shows `Please enter passphrase for disk ...`, but VSP prints 0 bytes after GRUB and ignores `Unlock Boot LUKS` | Linux kernel lacks `console=ttyS0,115200n8`, so `systemd-tty-ask-password-agent` only attached to `/dev/tty0` (VGA) | Complete **[Step A](#step-a--enable-simultaneous-display-tty0--serial-ttys0-in-grub-on-the-nas-host)** once (`/etc/default/grub` + `sudo update-grub`). |
| `Virtual Serial Port is currently in use by another session` | A previous SSH session did not detach VSP cleanly | Handled automatically (`VspAutomation` runs `stop /system1/oemHPE_vsp1` and retries `vsp`). Manually: SSH to iLO and run `stop /system1/oemHPE_vsp1`. |
| `Test iLO SSH` says `Auth fail for methods 'password,publickey'` | Selected SSH key is not uploaded to iLO 5 (or is `ed25519` instead of 2048-bit `ssh-rsa`) | Either upload a 2048-bit RSA `.pub` key to iLO 5 (**[Step B](#step-b--special-hpe-ilo-5--bios-configurations-for-virtual-serial-port--vsp-buffer)**) or switch Section 2 to **`SSH Password`**. |
| `nas.localdomain:22` responds to ping/TCP right after LUKS unlock, yet manual `ssh administrator@nas.localdomain` briefly rejects login for ~90s | On 4-NIC ProLiant servers with unplugged spare ports, Ubuntu's `ssh.socket` opens TCP 22 early while `systemd-networkd-wait-online.service` holds `/run/nologin` for up to 2 min before `nas login:` appears | Handled automatically in the app (`VspAutomation` waits for `nas login:` / verified SSH readiness, and **`SSH Login`** waits through `/run/nologin`). Optional speedup on NAS: mark unused NICs `optional: true` in `/etc/netplan/*.yaml`. |
| Server sitting at `grub>` prompt | Raw `ESC` reached UEFI GRUB during boot | Type `normal` in the VSP console *Send* bar and press Enter, then press Enter again to boot Ubuntu. |
| App launches with `0 of 10 items stored in Keyring` after restarting `gnome-keyring-daemon` | GNOME `Login` keyring is locked mid-session | Open Ubuntu's *Passwords and Keys* (`seahorse`), unlock **Login** with your Ubuntu password, then click `Secrets → Reload Saved Secrets`. |

---

## Related Technical Guides

- **[PREBOOT_LUKS_UNLOCK.md](PREBOOT_LUKS_UNLOCK.md)** — Deep dive into HPE iLO 5 VSP buffering (`vsp log`), UEFI `ExitBootServices()` serial handoff, non-submitting `TAB` (`0x09`) missed-prompt detection, and atomic `ESC (` detaching.
- **[KEYRING_GUIDE.md](KEYRING_GUIDE.md)** — Tutorial on Ubuntu GNOME Keyring, `libsecret-1.so.0`, `secret-tool`, Seahorse, and Java 25 Foreign Function & Memory (FFM) bindings.
- **[GRADLE_UPGRADE.md](GRADLE_UPGRADE.md)** — Architecture notes on migrating from `buildSrc/` to Gradle 9 `build-logic/`, Version Catalogs, and Configuration Cache.
