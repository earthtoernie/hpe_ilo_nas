# Unlocking My HPE + SMB NAS Without a Commercial NAS Box

![HPE iLO NAS Manager waiting at the boot drive password prompt](screenshots/17-preboot-luks-prompt-yellow.png)

Looking at the screenshots, this app probably looks pretty complicated. There are serial consoles, sensor tables, keyring tabs, and script lists.

You don't actually need a program like this to run the server. You can always log into HPE iLO yourself to type the boot password, then SSH into Linux and run a couple of scripts to unlock your drives and mount your shares. I did it that way with scripts at first.

I put this app together because in normal use it only takes a few seconds. You don't have to remember commands or open extra terminals. You just click the big traffic-light buttons across the top as they turn yellow and green, or hit the **Auto Start & Unlock** button and let it handle the whole boot on its own.

Eventually I'd like to put the main controls into a system tray icon so I can start, unlock, or shut down the NAS straight from the desktop bar. I'm also going to write up the exact server build and keep customizing the app. Down the road I might try RAID, storage pools, or ZFS, though for now the storage setup is just one main encrypted drive and a second drive mirrored as a backup with `rsync`.

---

## Why Just SMB and an HPE Server with iLO?

When most people set up a home NAS, they buy a commercial NAS box like a Synology or QNAP, or install a dedicated NAS OS with its own web UI.

I didn't really want a commercial NAS box or extra layers sitting between me and Linux. All I wanted was:

- An HPE server with iLO (an **HPE ProLiant MicroServer Gen10 Plus** with **iLO 5**)
- Plain Ubuntu Server with LUKS disk encryption on all the drives
- Standard SMB (Samba) file shares

The one catch with encrypting the boot drive on a headless server is turning it on. Right after BIOS finishes, Linux stops and asks for the disk passphrase before the OS boots, which means SSH and Samba aren't running yet.

Since HPE servers have iLO built onto the motherboard (staying reachable on the network even when the server is turned off), the app connects to iLO to check power, turn the server on, watch the serial console during boot, and send the unlock passphrase when prompted.

---

## The Traffic-Light Buttons Across the Top

The four cards across the top of the window act like traffic lights so you can see where the server is in the boot process at a glance:

- **Gray**: off or waiting for an earlier step
- **Blue**: busy (powering on, watching the console, or connecting)
- **Yellow**: ready for you to click
- **Green**: online and done (the button switches to the opposite action, like *Shutdown System* or *Disconnect*)
- **Red**: error or unreachable

![Main window with Steps 1 to 3 green and Step 4 yellow](screenshots/01-main-pipeline-online.png)

From left to right:
1. **iLO / Redfish** checks that the HPE iLO management port is online.
2. **Hardware Power** powers the server on (or lets you force power off if needed).
3. **Initial OS LUKS (iLO VSP)** unlocks the Ubuntu boot drive over iLO's virtual serial port so Linux can finish booting. Once the server is up, this button becomes **Shutdown System** for a clean shutdown.
4. **NAS OS SSH (Admin)** logs into the booted Ubuntu system in the built-in SSH tab.

If you don't feel like clicking through the boot steps manually, **Auto Start & Unlock (1-Click)** in the left sidebar runs power-on and boot unlock automatically.

---

## A Full Cold Boot & Unlock

Booting real server hardware takes a couple of minutes because of HPE BIOS checks and Ubuntu startup, so here is what the whole process looks like from powered off to mounted.

### 1. Server Powered Off
When the NAS is shut down, all of the drives are unmounted and locked. Step 1 is still green because iLO stays on in standby, and Step 2 has a blue **Power On** button ready to go:

![Server powered off with iLO online](screenshots/15-server-powered-off.png)

### 2. Powering On & Watching BIOS Over iLO
After clicking **Power On**, the app turns the machine on through iLO and attaches to iLO's virtual serial port (`vsp`). You can watch the HPE BIOS memory check and startup messages stream live inside the console tab instead of opening a separate web console:

![HPE ProLiant BIOS output streaming in the VSP console tab](screenshots/16-bios-post-vsp-live.png)

### 3. Boot Password Prompt (Step 3 Turns Yellow)
Once BIOS hands off to Linux, Ubuntu asks for the boot drive password (`Please enter passphrase for disk Samsung_SSD_870...`). As soon as the app sees that prompt on the serial port, Step 3 lights up yellow and enables **Unlock Boot LUKS**:

![Step 3 yellow when Ubuntu prompts for the boot LUKS passphrase](screenshots/17-preboot-luks-prompt-yellow.png)

### 4. Boot Finished & Ready for SSH
Clicking **Unlock Boot LUKS** sends the saved passphrase from the Ubuntu Keyring (without printing it to the screen or logs), waits until Ubuntu finishes booting to `nas login:`, and detaches from the serial port. Step 3 turns green and Step 4 turns yellow:

![Boot drive unlocked and Ubuntu ready at the login prompt](screenshots/18-luks-unlocked-vsp-complete.png)

---

## Built-In SSH Terminal & Current Disk Setup

Clicking **SSH Login** on Step 4 opens a shell on `nas.localdomain` right inside the second tab. It supports command history with the Up/Down keys, `Ctrl+C`, and a **Mask Input** toggle for typing `sudo` passwords without echoing them.

In the terminal output below (`lsblk` and `testparm`), you can see the current storage layout on the server:
- `sdc` (250 GB SSD): encrypted Ubuntu OS boot drive
- `sda` (4 TB SSD): main encrypted data drive mounted at `/mnt/nasdrive` and shared over Samba
- `sdb` (4 TB SSD): second encrypted 4 TB drive, kept locked until I run an `rsync` backup mirror from the main drive

![SSH terminal tab showing lsblk drives and Samba share config](screenshots/04-nas-ssh-terminal.png)

---

## Checking Temperatures, Fan Speed & Hardware Details

Since Stage 1 talks to HPE iLO's Redfish API, you can also check server sensors and hardware info without logging into Linux:

- **Sensors & Telemetry** shows temperatures around the board along with fan speed (`12%`) and power status:

![Sensors and telemetry table from HPE iLO](screenshots/02-sensors-telemetry.png)

- **System Details** shows the server model, iLO version, BIOS version, and config path:

![System details tab](screenshots/03-system-details.png)

---

## Storing Passwords in Ubuntu's Keyring

Rather than putting passwords or disk keys in a config file on disk, the app saves them in **Ubuntu's GNOME Keyring** (using Java 25's native `libsecret` support), which unlocks automatically when you log into your desktop.

**Connection & Secrets** (`Ctrl+K`) breaks the settings into four boxes matching the four steps at the top of the app, with test buttons on each one:

![Connection and Secrets window showing iLO and VSP settings](screenshots/05-secrets-ilo-and-vsp.png)

Scrolling down shows the boot drive passphrase and NAS SSH settings:

![Connection and Secrets window showing boot LUKS and NAS SSH settings](screenshots/06-secrets-luks-and-nas-ssh.png)

The second tab, **Keyring Storage Inspector**, shows exactly which items are stored in the keyring right now and lets you clear any of them:

![Keyring Storage Inspector tab](screenshots/07-keyring-storage-inspector.png)

---

## Unlocking the 4 TB Drives, Running `rsync` & Mounting SMB Shares

After Ubuntu boots, the two 4 TB drives are still locked. Clicking **NAS Script Runner...** (`Ctrl+R`) opens a separate window that handles both server-side drive scripts and local desktop SMB mounts.

The three cards at the top show the current state of:
1. **NAS Data Drive** (whether `/mnt/nasdrive` is locked or mounted, plus disk space used)
2. **NAS Backup Drive** (kept locked until needed for backups)
3. **This Desktop PC (SMB 3.1.1)** (which shares are mounted locally under `~/nas`, with an **Open ~/nas** button)

### Server Scripts (Unlock, `rsync` Backup, Lock)
On the **Remote NAS Server** tab, double-clicking a script unlocks the main drive, unlocks the backup drive, mirrors folders (`stuff`, `ubuntu_stuff`, `windows_backup`) from the main drive to the backup drive with `rsync`, or unmounts and locks the drives:

![Script Runner showing remote NAS unlock, rsync, and lock scripts](screenshots/09-script-runner-remote-nas.png)

### Desktop SMB Mounts
On the **This Desktop PC — SMB** tab, double-clicking a share mounts it onto your Ubuntu desktop at `~/nas/<share>` (and in the Ubuntu Files sidebar) using `gio mount`, so you don't need `sudo` on your desktop or a `.smbcreds` file:

![Script Runner showing local desktop SMB mount scripts](screenshots/10-script-runner-desktop-smb.png)

### Toast Notifications on Unlock, Mount & Lock
Each script checks that the mount or lock actually succeeded and shows a small popup toast in the bottom-right corner:

- Unlocking the 4 TB primary drive updates Card 1 and shows a green **Unlocked** toast:

![Unlocking the 4 TB primary NAS drive with green toast](screenshots/19-nasdrive-unlocked-toast.png)

- Mounting the `stuff` SMB share locally takes a fraction of a second and shows `~/nas/stuff` is mounted:

![Mounting the SMB share on the desktop with green toast](screenshots/20-desktop-smb-mounted-toast.png)

- Unmounting the SMB share from the desktop and locking the 4 TB drive on the server show amber **Locked** toasts as each card flips back to locked:

![Unmounting the desktop SMB share with amber toast](screenshots/13-desktop-smb-unmounted-toast.png)

![Locking the 4 TB primary NAS drive with amber toast](screenshots/14-nasdrive-locked-toast.png)

---

## Script Filename Keywords & the "Describe" Tool

To make it easy to add or tweak scripts later without editing JSON or YAML config files, the Script Runner reads keywords straight from each script's filename (for example, `isadmin` if it needs `sudo`, `hddkey1` if it needs Drive 1's LUKS key from the keyring, or `local` if it runs on the desktop PC).

Clicking **? Conventions & Describe** opens a quick table explaining all of the filename keywords and return codes:

![Script filename conventions and status codes window](screenshots/11-script-conventions-reference.png)

And the **Interactive Describe / Filename Decoder** tab lets you pick a script (or type a filename) to see everything the runner will pass to it:

![Interactive filename decoder tab](screenshots/12-interactive-describe-decoder.png)

---

## Quick CLI & REST Commands

If you ever want to run the raw `ssh`, iLO `vsp`, or `curl` commands yourself in a normal terminal, clicking **REST & Tips...** (`Ctrl+T`) gives you copy buttons with your configured hostnames already filled in:

![Quick SSH, VSP, and Redfish curl commands window](screenshots/08-quick-cli-rest-tips.png)

---

## Running It with Gradle

The app is built with Java 25, JavaFX 25, and Gradle. To run it locally from the project root:

```bash
# Run the app
./gradlew :application:run

# Run the tests
./gradlew check test
```

If you want more detail on any part of the setup, the rest of the docs are in the repo:
- **[USER_MANUAL.md](../USER_MANUAL.md)** — Setup steps for GRUB serial output, iLO, and daily use
- **[DESKTOP_SMB_CLIENT.md](DESKTOP_SMB_CLIENT.md)** — Desktop SMB mounting details
- **[SERVER_AND_SAMBA_SETUP.md](SERVER_AND_SAMBA_SETUP.md)** — Server accounts, drives, and `smb.conf`
- **[SCRIPT_CONVENTIONS.md](SCRIPT_CONVENTIONS.md)** — Filename keywords and exit codes
- **[PREBOOT_LUKS_UNLOCK.md](PREBOOT_LUKS_UNLOCK.md)** — Technical notes on HPE iLO 5 serial console unlocking
- **[KEYRING_GUIDE.md](KEYRING_GUIDE.md)** — Ubuntu GNOME Keyring and `libsecret` notes
