# Script Filename Conventions & Interactive "Describe" Reference

*(Also accessible inside the desktop app via **`Scripts → Script Conventions & Describe...`** or the **`? Conventions / Describe`** button inside the **NAS Script Runner** window.)*

Instead of hiding execution requirements inside bespoke config files, every managed script encodes its required privileges, drive targets, and LUKS unlock keys **directly in its filename** using underscore-separated convention tokens—for example:

```text
20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh
│  └──┬──┘ └──┬──┘ └──┬──┘ └──┬──┘ └──┬──┘  └────────┬────────┘
│     │       │       │       │       │              └─ Action slug ("Unlock All Drives" -> UNLOCK)
│     │       │       │       │       └──────────────── Pipe Drive 2 LUKS key on stdin (Keyring)
│     │       │       │       └──────────────────────── Inject Drive 2 env vars (HDD_SN2 / NAS_BACKUP_*)
│     │       │       └──────────────────────────────── Inject Drive 1 env vars (HDD_SN1 / NAS_DATA_*)
│     │       └──────────────────────────────────────── Pipe Drive 1 LUKS key on stdin (Keyring)
│     └──────────────────────────────────────────────── Elevate via sudo -S using administrator SSH password
└────────────────────────────────────────────────────── Optional numeric menu sort order (20)
```

---

## 1. Filename Grammar

```text
[NN_]<token1>[_<token2>...]__<action-slug>.sh
```

- **`__` (double underscore)** cleanly separates the **convention token prefix** from the **action slug** (`unlock-nasdrive`, `rsync-stuff`, `lock-all-drives`).
- **Single-underscore fallback**: Even if you omit `__` (e.g. `isadmin_hddkey1_hddsn1_hddsn2_hddkey2_unlock_all.sh`), `FilenameConventionParser` scans left-to-right, extracts every recognized convention token at the start of the filename, and converts the remaining words into the script's action title (`Unlock All`)!
- **Helper / library files** starting with `_` (such as `_lib_nas.sh`) have no convention tokens and are automatically hidden from the Script Runner menu.
- Optional `# @name:` and `# @description:` comment lines at the top of a script can override the display title or add a detailed subtitle, while **all runtime privileges, stdin secrets, and drive environment requirements are derived directly from the filename tokens**.

---

## 2. Complete Filename Token Reference

| Token | Category | Meaning & Runner Behavior |
| --- | --- | --- |
| `NN` *(e.g. `10`, `30`, `50`)* | Sort Order | Optional leading integer sorting the script in the GUI menu (`10` at top, `100` default if omitted). |
| `isadmin` | Privilege (`sudo`) | Runs the script elevated under `sudo -S -p ''` as `administrator` (`UID 1000`), piping the `administrator` SSH password on **stdin line 1** (never on the command line). |
| `hddsn1` | Drive 1 Env | Injects Primary NAS Drive environment variables (`HDD_SN1` / `NAS_DATA_DRIVE`, `HDD_MAPPER1` / `NAS_DATA_MAPPER`, `HDD_MOUNT1` / `NAS_DATA_MOUNT`) and validates `HDD_SN1` is configured before running. |
| `hddsn2` | Drive 2 Env | Injects Backup NAS Drive environment variables (`HDD_SN2` / `NAS_BACKUP_DRIVE`, `HDD_MAPPER2` / `NAS_BACKUP_MAPPER`, `HDD_MOUNT2` / `NAS_BACKUP_MOUNT`) and validates `HDD_SN2` is configured before running. |
| `hddkey1` | Drive 1 LUKS Key | Pipes Drive 1's LUKS unlock passphrase from Ubuntu GNOME Keyring over **non-echoed stdin** (in the exact left-to-right order `hddkey1`/`hddkey2` appear in the filename). Defaults to the shared stored Keyring LUKS passphrase. |
| `hddkey2` | Drive 2 LUKS Key | Pipes Drive 2's LUKS unlock passphrase from Ubuntu GNOME Keyring over **non-echoed stdin**. Defaults to the shared stored Keyring LUKS passphrase. |
| `smbuser` | Samba Env | Injects `NAS_SAMBA_USER` (default `nasuser`, `UID 1001`). |
| `confirm` | UI Guard | Prompts a confirmation dialog before execution when *"Confirm Sync/Unmount"* is enabled (used on `rsync --delete` and `unmount` scripts). |
| `local` | Execution Target | Marks a workstation-local script (such as the desktop CIFS/SMB mount scripts in [`internal/scripts/desktop-client/`](../internal/scripts/desktop-client/)) rather than a remote NAS SSH script. |

---

## 3. Stdin Secret Delivery Order (Zero CLI Args, Zero Files on Disk)

Because SSH `ChannelExec` runs with `PTY` disabled (`setPty(false)`), piped secrets are never echoed and never appear in `ps aux` or `/proc/<pid>/environ`. The runner writes stdin lines in the exact order declared by the filename tokens and immediately closes stdin (`EOF`):

1. **If `isadmin` is present**: Line 1 = `<administrator SSH / sudo password>\n` (consumed by `sudo -S -p ''`).
2. **For each `hddkey1` / `hddkey2` token (in left-to-right filename order)**: Next line(s) = `<LUKS passphrase>\n` (read into shell memory via `nas_read_luks_keys` in `_lib_nas.sh` and piped via `printf '%s'` without trailing newline into `cryptsetup luksOpen --batch-mode --key-file=-`).

*(When run manually in an interactive SSH terminal where `NAS_RUNNER_PROTOCOL` is unset, scripts source `~/.config/nas-scripts/drives.env` and let `sudo` and `cryptsetup` prompt interactively.)*

---

## 4. Injected Universal Environment Variables (`drives.env`)

| Canonical Variable | Short Token Alias | Example Value in `~/.config/nas-scripts/drives.env` |
| --- | --- | --- |
| `NAS_DATA_DRIVE` | `HDD_SN1` | `/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL>` |
| `NAS_DATA_MAPPER` | `HDD_MAPPER1` | `nasdrive` |
| `NAS_DATA_MOUNT` | `HDD_MOUNT1` | `/mnt/nasdrive` |
| `NAS_BACKUP_DRIVE` | `HDD_SN2` | `/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL>` |
| `NAS_BACKUP_MAPPER` | `HDD_MAPPER2` | `backupdrive` |
| `NAS_BACKUP_MOUNT` | `HDD_MOUNT2` | `/mnt/backupdrive` |
| `NAS_SAMBA_USER` | `SMB_USER` | `nasuser` |
| `NAS_RUNNER_PROTOCOL` | — | `1` *(set automatically by the GUI Script Runner)* |

---

## 5. Confirmation Exit Status Codes & Toast Notifications

| Exit Code | Enum Constant | Verified Post-Condition | Toast Shown |
| --- | --- | --- | --- |
| `0` | `OK_GENERIC` | Generic command succeeded | Blue Info Toast |
| `10` | `OK_UNLOCKED` | `/dev/mapper/<name>` active **and** `mountpoint -q <dir>` mounted | **Green Unlock Toast** (`UNLOCKED · CODE 10`) |
| `11` | `OK_ALREADY_UNLOCKED` | Drive was already unlocked and mounted | **Blue Info Toast** (`STATUS · CODE 11`) |
| `12` | `OK_LOCKED` | Filesystem unmounted **and** `/dev/mapper/<name>` closed | **Amber Lock Toast** (`LOCKED · CODE 12`) |
| `13` | `OK_ALREADY_LOCKED` | Drive was already unmounted and locked | **Blue Info Toast** (`STATUS · CODE 13`) |
| `14` | `OK_SYNCED` | Both drives verified mounted + `rsync -av --delete` succeeded | **Teal Sync Toast** (`SYNCED · CODE 14`) |
| `20` | `ERR_ENV_MISSING` | Required `HDD_SN*` / `NAS_*` env var blank | **Red Error Toast** (`FAILED · CODE 20`) |
| `21` | `ERR_DEVICE_NOT_FOUND` | Block device node missing | **Red Error Toast** (`FAILED · CODE 21`) |
| `22` | `ERR_LUKS_UNLOCK_FAILED` | `cryptsetup luksOpen` failed (passphrase rejected) | **Red Error Toast** (`FAILED · CODE 22`) |
| `23` | `ERR_MOUNT_OR_BUSY` | `mount` failed or `umount` blocked by open files | **Red Error Toast** (`FAILED · CODE 23`) |
| `24` | `ERR_PREREQ_NOT_MOUNTED` | `rsync` aborted safely because a drive is not mounted | **Red/Amber Toast** (`FAILED · CODE 24`) |
| `25` | `ERR_SYNC_FAILED` | `rsync` exited with an I/O or transfer error | **Red Error Toast** (`FAILED · CODE 25`) |

---

## 6. Inventory of Convention-Named Scripts

### Remote NAS Server Scripts (`internal/scripts/universal/` → `administrator@nas.localdomain:~/scripts/`)

| Filename | Parsed Tokens | Action |
| --- | --- | --- |
| `10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh` | `10`, `isadmin`, `hddkey1`, `hddsn1` | Unlock & mount primary 4 TB NAS drive (`/mnt/nasdrive`) |
| `15_isadmin_hddkey2_hddsn2__unlock-backupdrive.sh` | `15`, `isadmin`, `hddkey2`, `hddsn2` | Unlock & mount backup 4 TB NAS drive (`/mnt/backupdrive`) |
| `20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh` | `20`, `isadmin`, `hddkey1`, `hddsn1`, `hddsn2`, `hddkey2` | Unlock & mount both 4 TB LUKS drives in one step |
| `30_isadmin_hddsn1_hddsn2_confirm__rsync-stuff.sh` | `30`, `isadmin`, `hddsn1`, `hddsn2`, `confirm` | Mirror `/mnt/nasdrive/stuff/` → `/mnt/backupdrive/stuff/` |
| `31_isadmin_hddsn1_hddsn2_confirm__rsync-ubuntu-stuff.sh` | `31`, `isadmin`, `hddsn1`, `hddsn2`, `confirm` | Mirror `/mnt/nasdrive/ubuntu_stuff/` → `/mnt/backupdrive/ubuntu_stuff/` |
| `32_isadmin_hddsn1_hddsn2_confirm__rsync-windows-backup.sh` | `32`, `isadmin`, `hddsn1`, `hddsn2`, `confirm` | Mirror `/mnt/nasdrive/windows_backup/` → `/mnt/backupdrive/windows_backup/` |
| `40_isadmin_hddsn2__unmount-backupdrive.sh` | `40`, `isadmin`, `hddsn2` | Flush, unmount, and `luksClose` backup drive |
| `45_isadmin_hddsn1_confirm__unmount-nasdrive.sh` | `45`, `isadmin`, `hddsn1`, `confirm` | Close idle SMB handles, unmount, and `luksClose` primary NAS drive |
| `50_isadmin_hddsn1_hddsn2_confirm__lock-all-drives.sh` | `50`, `isadmin`, `hddsn1`, `hddsn2`, `confirm` | Flush, unmount, and `luksClose` both 4 TB drives |

### Desktop Workstation SMB Mount Scripts (`internal/scripts/desktop-client/universal/` — Rootless, No `sudo`!)

| Filename | Parsed Tokens | Action |
| --- | --- | --- |
| `60_local_smbuser__mount-smb-stuff.sh` | `60`, `local`, `smbuser` | Rootless `gio mount` of `//nas.localdomain/stuff` at `~/nas/stuff` (`SMB 3.1.1`) |
| `61_local_smbuser__mount-smb-ubuntu-stuff.sh` | `61`, `local`, `smbuser` | Rootless `gio mount` of `//nas.localdomain/ubuntu_stuff` at `~/nas/ubuntu_stuff` |
| `62_local_smbuser__mount-smb-windows-backup.sh` | `62`, `local`, `smbuser` | Rootless `gio mount` of `//nas.localdomain/windows_backup` at `~/nas/windows_backup` |
| `63_local_smbuser__mount-smb-more-stuff.sh` | `63`, `local`, `smbuser` | Rootless `gio mount` of `//nas.localdomain/more_stuff` at `~/nas/more_stuff` |
| `65_local_smbuser__unmount-smb-stuff.sh` | `65`, `local`, `smbuser` | Unmount `stuff` on this PC and clean up `~/nas/stuff` shortcut |
| `69_local_smbuser__unmount-all-smb.sh` | `69`, `local`, `smbuser` | Unmount all mounted NAS SMB shares on this PC before locking NAS drives |
