# Pre-Boot Initial OS LUKS Unlock via HPE iLO 5 SSH (`vsp`)

> **Looking for step-by-step setup & daily usage instructions?** See **[USER_MANUAL.md](../USER_MANUAL.md)** for the operator runbook, `/etc/default/grub` verification checklist, and troubleshooting table.

This technical guide explains how the **initial pre-boot OS drive LUKS unlock** works over HPE iLO 5 SSH Virtual Serial Port (`vsp`), how it is separated from post-boot secondary NAS storage disks, how missed prompts and serial buffers are handled on reconnect, and what Linux GRUB serial settings are required on modern Ubuntu (`dracut` + `systemd-cryptsetup`).

---

## 1. Two Distinct Disk Encryption Layers

On this HPE ProLiant MicroServer Gen10 Plus NAS, disk encryption is split into **two completely separate stages**:

| Stage | Target Drive(s) | When It Happens | Network / Console Path | Handled By |
| --- | --- | --- | --- | --- |
| **Stage 3 — Initial OS Boot LUKS** | Primary OS boot SSD (e.g. `Samsung_SSD_870` / `dm_crypt-0`) | **Pre-boot (`initramfs` / `dracut`)**, before the Linux root filesystem is mounted or `sshd` exists | Out-of-band **HPE iLO 5 SSH** (`Administrator@ilo.localdomain`) → `vsp` (`COM1` / `ttyS0`) | Pipeline **Step 3 (`Unlock Boot LUKS`)** & [`VspAutomation.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/VspAutomation.java) |
| **Stage 4 — Secondary NAS Data Disks** | Secondary NAS storage drives / pool | **Post-boot**, after Ubuntu mounts `/` and starts `sshd` on the LAN | In-band **NAS OS SSH** (`administrator@<nas-host>`) | Pipeline **Step 4 (`SSH Login`)** & in-app **`NAS OS SSH Terminal`** tab |

Because the OS network stack and `sshd` cannot start until `dm_crypt-0` (the OS boot SSD) is unlocked, Stage 3 **must** use HPE iLO 5's out-of-band management processor, whereas secondary NAS data drives are unlocked normally inside Linux after logging in via Stage 4.

### Why Redfish + SSH `vsp` Are Paired Together

- **HPE iLO 5 Redfish (`HTTPS + JSON`)** handles everything structured and stateless: unauthenticated discovery (`GET /redfish/v1/`), short-lived `X-Auth-Token` sessions (`/redfish/v1/SessionService/Sessions/`), hardware power & BIOS POST tracking (`PowerState` and `Oem.Hpe.PostState` on `/redfish/v1/Systems/1/`), thermal/fan/wattage telemetry (`/redfish/v1/Chassis/1/Thermal/` & `/Power/`), and clean power transitions (`On`, ACPI `GracefulShutdown`, `ForceRestart`, `ForceOff`). Crucially, Redfish polls run in ~150 ms without locking the single-session VSP serial port, and `Oem.Hpe.PostState = FinishedPost` signals the exact moment UEFI BIOS hands off to GRUB/Linux.
- **HPE iLO 5 SSH (`vsp`)** handles live pre-boot character I/O: HPE iLO 5's Redfish implementation does not stream interactive serial console traffic (`SerialConsole.ConnectTypesSupported: ["SSH", "IPMI", "Oem"]`), so JSch connects over SSH to `</>hpiLO->` and attaches `vsp` (`COM1` / `ttyS0`) strictly during boot watch and initial OS LUKS unlock.
- **Special iLO 5 & BIOS settings verified/enabled on this server**:
  - `set /map1/config1 oemHPE_vsp_log_enable=yes` — enabled HPE iLO 5's BMC RAM serial ring buffer (`vsp log` / `/sol.log.gz`), which ships disabled (`no`) by default.
  - `/system1/oemHPE_vsp1` (`enabledstate=enabled`) — with automatic `stop /system1/oemHPE_vsp1` lock recovery if a previous SSH session left VSP busy.
  - UEFI BIOS `VirtualSerialPort=Com1Irq4`, `SerialConsoleBaudRate=BaudRate115200`, `SerialConsoleEmulation=Vt100Plus`, `SerialConsolePort=Auto` (verified via `GET /redfish/v1/Systems/1/Bios/`).

---

## 2. Live Hardware Findings: UEFI Serial Redirection vs. Linux Kernel `ttyS0`

Connecting directly to `ProLiant MicroServer Gen10 Plus` (`iLO 5 v3.23`, `System ROM U48 v3.78`) revealed a critical handoff boundary on `COM1`:

```text
[Power On]
   │
   ├─► 1. HPE UEFI BIOS POST (Redfish PostState = InPost -> InPostDiscoveryComplete)
   │      BIOS Serial Console Redirection (VirtualSerialPort=Com1Irq4, 115200 8N1) is ACTIVE.
   │      ~2.4 KB of POST progress streams over iLO 'vsp'.
   │
   ├─► 2. GNU GRUB 2.14 (UEFI Boot Services still active)
   │      UEFI SimpleTextInput/Output bridges COM1 <-> GRUB.
   │      ~435 bytes stream over 'vsp'; keystrokes on 'vsp' go into GRUB.
   │
   └─► 3. Linux Kernel + dracut initramfs (Redfish PostState = FinishedPost)
          Linux calls UEFI ExitBootServices(), which TERMINATES BIOS serial redirection!
          From this instant forward, COM1 (/dev/ttyS0) is ONLY active if the Linux
          kernel command line explicitly includes console=ttyS0,115200n8.
```

### Required `/etc/default/grub` Setting on the NAS OS

After Ubuntu's transition to **GRUB 2.14 + `dracut` + `systemd-cryptsetup`**, if `console=ttyS0,115200n8` is missing from `/etc/default/grub`, `systemd-tty-ask-password-agent` only opens `/dev/tty0` (the physical VGA monitor):
- Physical monitor (`tty0`) shows:
  `Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0): (press TAB for no echo)`
- Meanwhile `COM1` (`/dev/ttyS0` on iLO `vsp`) receives **0 bytes** and ignores all keystrokes after GRUB exits.

To make `systemd-cryptsetup` display the LUKS prompt and accept the passphrase on **both** the physical monitor (`tty0`) **and** HPE iLO SSH `vsp` (`ttyS0`) simultaneously *(now configured and verified on `nas.localdomain`)*:

1. Over SSH on the booted NAS (`ssh administrator@nas.localdomain`), edit `/etc/default/grub`:
   ```bash
   sudo cp /etc/default/grub /etc/default/grub.bak
   sudo nano /etc/default/grub
   ```
2. Ensure `/etc/default/grub` configures **both** the physical display (`tty0`) and serial port (`ttyS0,115200n8`) so both work simultaneously across GRUB and Linux:
   ```ini
   GRUB_CMDLINE_LINUX_DEFAULT=""
   GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"
   # Leave #GRUB_TERMINAL=console commented out on HPE ProLiant UEFI systems (see note below)
   ```
   *(Note: Never omit `console=tty0` from `GRUB_CMDLINE_LINUX`, or the physical monitor will stop receiving kernel/LUKS prompts. With both listed, `/sys/class/tty/console/active` contains `tty0 ttyS0`, and `systemd-tty-ask-password-agent --watch --console` prompts and reads input on **both** the physical monitor and iLO `vsp` simultaneously. Whichever `console=` is listed last receives `[  OK  ]` systemd service status lines—swap to `console=ttyS0,115200n8 console=tty0` if you prefer `[  OK  ]` lines on the physical monitor.)*
3. Regenerate GRUB config and enable post-boot serial `login:` on `ttyS0`:
   ```bash
   sudo update-grub
   sudo systemctl enable --now serial-getty@ttyS0.service
   ```

### Why `#GRUB_TERMINAL=console` Avoids Double-Echoing on HPE ProLiant UEFI

Generic BIOS serial guides often recommend adding `GRUB_TERMINAL="console serial"` and `GRUB_SERIAL_COMMAND="serial --speed=115200 --unit=0 ..."`. On **HPE ProLiant UEFI** systems (`VirtualSerialPort=Com1Irq4`, `SerialConsolePort=Auto`), leaving `#GRUB_TERMINAL=console` commented out is deliberate:

1. **Before `ExitBootServices()` (BIOS POST & UEFI GRUB)**: HPE's UEFI `ConSplitter` firmware already mirrors UEFI `ConOut`/`ConIn` (`SimpleTextOutput` / `SimpleTextInput`) to **both** physical VGA/USB and `COM1` (`0x3F8` → iLO `vsp`). When `grubx64.efi` uses the default UEFI `console`, both the physical monitor and `vsp` render the GRUB menu cleanly.
2. **What causes "double-echo" if `GRUB_TERMINAL="console serial"` is enabled on UEFI**:
   - **Double TX**: GRUB writes each character/ANSI sequence to UEFI `ConOut` (which HPE firmware writes to `0x3F8`) *and* writes a second copy directly to `0x3F8` via GRUB's `serial` driver, interleaving duplicate characters (`GGRRUUBB`) and corrupting VT100 cursor positioning on `vsp`.
   - **Split RX**: Both HPE's UEFI timer-polled serial driver and GRUB's direct `0x3F8` driver read from the same UART receive FIFO, splitting multi-byte ANSI sequences (like `ESC [ B` for Down Arrow) into raw `ESC` characters or dropping keystrokes.
3. **After `ExitBootServices()` (Linux Kernel, `dracut` LUKS, and Ubuntu `agetty`)**: Calling `ExitBootServices()` shuts down HPE's UEFI serial splitter completely, so `GRUB_CMDLINE_LINUX="console=tty0 console=ttyS0,115200n8"` takes sole ownership of `tty0` and `ttyS0` with zero duplication and zero blind spot.

---

## 3. How Buffering, Missed-Prompt Re-Request, and Detection Work

A classic problem with serial-over-SSH (`vsp`) is **late attach / reattach**:
> *What happens if the server already finished BIOS POST and printed `"Please enter passphrase for disk Samsung_SSD_870 (dm_crypt-0):"` two minutes **before** the app attached to `vsp`?*

UART serial (`COM1`) is a live character stream, not a frame buffer—once bytes are transmitted, attaching `vsp` later only prints HPE iLO's banner:

```text
Virtual Serial Port Active: COM1
Starting virtual serial port.
Press 'ESC (' to return to the CLI Session.
```

followed by silence. Below is how HPE iLO 5 and [`VspAutomation.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/VspAutomation.java) solve every part of this problem.

### A. HPE iLO 5 BMC Hardware Ring Buffer (`oemHPE_vsp_log_enable` & `vsp log`)

HPE iLO 5 (with iLO Advanced) includes a built-in **BMC RAM serial ring buffer** that records `COM1` output even when no SSH session is attached—disabled by default (`oemHPE_vsp_log_enable=no`), now enabled on your iLO (`oemHPE_vsp_log_enable=yes`):

```text
</>hpiLO-> set /map1/config1 oemHPE_vsp_log_enable=yes
</>hpiLO-> vsp log
   D       Dump the entire buffered serial history
   L       Jump to the most recent page of serial history
   Ctrl-Q  Exit playback back to </>hpiLO->
```

*(It is also downloadable over authenticated HTTPS at `https://<ilo-host>/sol.log.gz`, while a live `256×192` VGA monitor snapshot is exposed at `https://<ilo-host>/images/thumbnail.bmp`.)*

### B. Why Empty `Enter` (`\r`) Doesn't Redraw `systemd-ask-password` — and Why `TAB` (`0x09`) Works

When Linux is waiting at a prompt and `vsp` attaches late:
- **At an OS `login:` prompt (`agetty`)**: Sending `\r` (empty Enter) immediately echoes `\r\n<hostname> login: ` within ~100 ms.
- **At `systemd-ask-password` (`Please enter passphrase for disk ... (press TAB for no echo)`)**:
  - Sending empty `Enter` (`\r`) outputs only `\r\n\r\n` (no prompt text redraw!) or submits an empty passphrase attempt to `cryptsetup`.
  - Sending **`TAB` (`0x09`)** triggers `systemd-ask-password`'s built-in echo-toggle handler:
    - **1st `TAB`**: Erases `(press TAB for no echo)` with backspaces (`0x08 0x20 0x08...`) and prints **`(no echo) `**!
    - **2nd+ `TAB`**: Emits **`0x07` (ASCII `BEL`)**!
    - Crucially, `TAB` **never** submits an empty password and **never** consumes one of `cryptsetup`'s retry attempts.

### C. Two-Stage Quiet-Attach State Machine in `VspAutomation`

When `VspAutomation` attaches to `vsp` and sees no live serial output for `2.2s`:

```text
vsp attached & quiet for 2.2s
   │
   ├─► Probe 1: Send TAB (0x09), wait 650 ms
   │      ├── Receives "(no echo)" or BEL (0x07)?
   │      │     └─► CONFIRMED: systemd-ask-password is active on ttyS0!
   │      │         (Send Ctrl+U + passphrase, or enter yellow PROMPTED state)
   │      │
   │      └── Still quiet after 650 ms?
   │            │
   │            └─► Probe 2: Send Enter (\r), wait 850 ms
   │                   ├── Receives "login:"?
   │                   │     └─► CONFIRMED: OS boot drive is already unlocked!
   │                   │         Detach VSP with atomic ESC ( -> mark Step 3 Green.
   │                   │
   │                   └── 0 bytes received from COM1 for both TAB and Enter?
   │                         └─► Log diagnostic hint (check console=ttyS0,115200n8 in GRUB),
   │                             send Ctrl+U + passphrase if user clicked Unlock, and poll NAS sshd.
```

### D. Post-Unlock Boot Confirmation & Default Ubuntu Early-Boot `/run/nologin` Window

On a **default Ubuntu Server install** on a 4-NIC HPE ProLiant MicroServer Gen10 Plus (`eno1` plugged in, `eno2`–`eno4` unplugged), Subiquity's `/etc/netplan/00-installer-config.yaml` enables DHCP on all 4 interfaces without `optional: true`:
- ~30 seconds after `dm_crypt-0` unlocks, systemd's **`ssh.socket`** opens TCP port `22` (`SSH-2.0-OpenSSH_10.2p1`).
- However, **`systemd-networkd-wait-online.service`** waits its full 2-minute timeout (`~2min 153ms`) for the unplugged NICs before `systemd-user-sessions.service` removes **`/run/nologin`** and starts `nas login:` (`getty@tty1` + `serial-getty@ttyS0`).
- During that ~90-second `/run/nologin` gap, TCP port `22` prints an `SSH-2.0` banner, **but PAM (`pam_nologin.so`) rejects non-root `administrator` logins with `Auth fail`** (`"System is booting up. Unprivileged users are not permitted to log in yet."`).

To handle a stock default Ubuntu install seamlessly across Stage 3 → Stage 4:
1. **Serial `COM1` (`vsp`) primary readiness** ([`VspAutomation.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/VspAutomation.java)): While `ttyS0` is actively streaming `[  OK  ]` systemd lines, `VspAutomation` keeps VSP attached until `serial-getty@ttyS0.service` prints **`login:`** (which has `After=systemd-user-sessions.service`, guaranteeing `/run/nologin` is already cleared).
2. **Verified SSH readiness fallback** ([`NasManagerService.java`](iloCore/src/main/java/com/earthtoernie/ilo/NasManagerService.java)): Once `COM1` has been quiet for `8s`, `isNasOsSshReady(...)` verifies actual SSH authentication (not just the raw `ssh.socket` TCP banner) when NAS SSH credentials are available—preventing premature VSP detach while `/run/nologin` is still active.
3. **Banner-aware Stage 4 retry & shared-password fallback** ([`SshSessionFactory.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/SshSessionFactory.java), [`NasSshSession.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/NasSshSession.java), [`MainWindowController.java`](nasGui/src/main/java/com/earthtoernie/nas/gui/controller/MainWindowController.java), [`NasCredentials.java`](iloCore/src/main/java/com/earthtoernie/ilo/secrets/NasCredentials.java)):
   - `SshSessionFactory` captures OpenSSH `/run/nologin` banners and `NasSshSession.connectInteractive(...)` retries cleanly for up to `135s` if **`SSH Login`** is clicked while Ubuntu is still finishing boot.
   - `NasCredentials.effectiveNasPassword(...)` automatically falls back to the stored Keyring `ILO_PASSWORD` when a separate `NAS_SSH_PASSWORD` has not been configured yet.

---

## 4. Three HPE iLO 5 `mpSSH` Quirks Handled in Code

1. **HPE iLO 5 `ssh-rsa` Requirement** ([`SshSessionFactory.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/SshSessionFactory.java)):
   HPE iLO 5 (`SSH-2.0-mpSSH_0.2.1`) only accepts 2048-bit RSA SSH keys and does not send RFC 8332 `server-sig-algs`. JSch 0.2.25 disables `ssh-rsa` by default, so we append `ssh-rsa` to `PubkeyAcceptedAlgorithms` and `server_host_key` (plus automatic fallback to the shared iLO password during VSP sessions).
2. **Reclaiming Orphaned VSP Locks (`stop /system1/oemHPE_vsp1`)** ([`VspAutomation.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/VspAutomation.java)):
   HPE iLO 5 allows only one active `vsp` session at a time. If a previous connection dropped and `vsp` returns `Virtual Serial Port is currently in use by another session.`, `VspAutomation` automatically runs `stop /system1/oemHPE_vsp1` at `</>hpiLO->` and retries `vsp`.
3. **Atomic `ESC (` Detach Chord (`0x1B 0x28`)** ([`VspAutomation.java`](iloCore/src/main/java/com/earthtoernie/ilo/ssh/VspAutomation.java)):
   HPE iLO 5's VSP exit sequence is `ESC (` (not `ESC )`). Moreover, if there is a delay (e.g. `150 ms`) between `ESC` and `(`, or a trailing `\r`, `mpSSH` forwards raw `ESC` into the host—which drops UEFI GRUB into a `grub>` command prompt! Writing `"\u001B("` atomically in a single write packet with no trailing `\r` detaches cleanly back to `</>hpiLO->` every time.
