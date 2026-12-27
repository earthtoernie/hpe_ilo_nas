# Universal NAS Script Convention (`@NAS-SCRIPT-META`)

To keep system-specific storage and backup workflows decoupled from HPE iLO hardware management (`iloCore`), the **`scriptRunner`** module discovers and executes remote scripts on the NAS host that follow a self-describing header, environment-variable, credential, and exit-status convention.

---

## 1. Special Script Header Block (`@NAS-SCRIPT-META`)

Every managed `.sh` script inside the configured script directory (default `~/scripts`) starts with `#!/usr/bin/env bash` followed immediately by a `# --- @NAS-SCRIPT-META ---` block:

```bash
#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: unlock-nas-drive
# @name: Unlock & Mount NAS Data Drive
# @category: UNLOCK
# @order: 10
# @target_drive: NAS_DATA
# @description: Unlocks primary LUKS NAS drive ($NAS_DATA_DRIVE) and mounts $NAS_DATA_MOUNT
# @needs_sudo: true
# @needs_luks: true
# @confirm: false
# @requires_env: NAS_DATA_DRIVE,NAS_DATA_MAPPER,NAS_DATA_MOUNT
# --- @END-NAS-SCRIPT-META ---
```

### Supported Header Tags

| Tag | Required | Values / Purpose |
| --- | --- | --- |
| `@id` | Yes | Stable kebab-case identifier (e.g. `unlock-nas-drive`, `rsync-stuff`). |
| `@name` | Yes | Human-friendly title displayed in the GUI Script Runner menu and Toast notifications. |
| `@category` | Yes | `UNLOCK` · `LOCK` · `SYNC` · `STATUS` — controls menu badge styling and completion Toast type. |
| `@order` | No | Integer sort order in the Script Runner menu (defaults to `100`). |
| `@target_drive` | No | `NAS_DATA` · `NAS_BACKUP` · `ALL` · `NONE` — associates the script with live drive status pills. |
| `@description` | Yes | One-line summary displayed underneath the script title in the double-click menu. |
| `@needs_sudo` | No | `true` / `false` (default `false`). When `true`, the runner elevates via `sudo -S -p ''` using the `administrator` SSH password. |
| `@needs_luks` | No | `true` / `false` (default `false`). When `true`, the runner pipes the stored LUKS disk passphrase over stdin after `sudo` authentication. |
| `@confirm` | No | `true` / `false` (default `false`). When `true`, asks for confirmation before running destructive operations. |
| `@requires_env` | No | Comma-separated list of required universal drive environment variables validated before execution. |

---

## 2. Universal Drive Environment Variables (`drives.env`)

Scripts **never** hardcode `/dev/sda`, `/dev/sdb`, or device serial numbers. Instead, all hardware and path bindings come from environment variables injected by the Script Runner (and mirrored in `~/.config/nas-scripts/drives.env` so manual SSH execution uses the exact same settings):

| Variable | Default on `nas.localdomain` | Purpose |
| --- | --- | --- |
| `NAS_DATA_DRIVE` | `/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL>` | Primary 4 TB LUKS block device (stable `/dev/disk/by-id/` or `/dev/disk/by-uuid/` path) |
| `NAS_DATA_MAPPER` | `nasdrive` | Device-mapper target name (`/dev/mapper/$NAS_DATA_MAPPER`) |
| `NAS_DATA_MOUNT` | `/mnt/nasdrive` | Mount directory backing Samba shares |
| `NAS_BACKUP_DRIVE` | `/dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL>` | Secondary 4 TB LUKS backup block device |
| `NAS_BACKUP_MAPPER` | `backupdrive` | Device-mapper target name (`/dev/mapper/$NAS_BACKUP_MAPPER`) |
| `NAS_BACKUP_MOUNT` | `/mnt/backupdrive` | Mount directory receiving `rsync` mirrors |
| `NAS_SAMBA_USER` | `nasuser` | Samba share owner account (`UID 1001`) |
| `NAS_RUNNER_PROTOCOL` | `1` *(set automatically by GUI runner)* | Signals non-interactive GUI execution & semantic exit codes (`10`–`14`) |

---

## 3. Credential Delivery Convention (Zero Secrets on CLI or Disk)

By convention on this NAS:
1. Scripts run over SSH as **`administrator`** (`UID 1000`), using the **same `administrator` SSH password** for `sudo`.
2. Secondary data drives (`NAS_DATA_DRIVE` and `NAS_BACKUP_DRIVE`) use the **same stored LUKS unlock passphrase** from Ubuntu GNOME Keyring (with an optional override in memory if ever needed).

To keep secrets out of `ps aux` arguments, `/proc/<pid>/environ`, shell history, and disk files:
- `scriptRunner` opens an SSH `ChannelExec` **without a PTY** (`setPty(false)` so stdin never echoes).
- When `@needs_sudo: true`, the runner launches `sudo -S -p '' env NAS_RUNNER_PROTOCOL=1 ... bash <script>` and writes `sudo_password\n` as the first line on stdin.
- When `@needs_luks: true`, the runner immediately writes `luks_passphrase\n` as the next line on stdin and closes stdin (`EOF`). Inside the script, `IFS= read -r LUKS_PASSPHRASE` reads the passphrase once into shell memory and pipes `printf '%s' "$LUKS_PASSPHRASE"` (no trailing newline, matching interactive `cryptsetup` byte-for-byte) into `cryptsetup luksOpen --batch-mode --key-file=-`.
- If you run any script **manually** in an interactive SSH terminal (`NAS_RUNNER_PROTOCOL` unset and stdin is a TTY), the script sources `~/.config/nas-scripts/drives.env` and lets `sudo` and `cryptsetup` prompt interactively as usual.

---

## 4. Deterministic Confirmation Status Codes & Structured Status Marker

Every script verifies actual post-execution kernel state (`cryptsetup status`, `mountpoint -q`, `rsync` return code) before exiting, prints a machine-parsable trailer line:

```text
@NAS_STATUS:code=10;outcome=UNLOCKED;message=nasdrive unlocked and mounted at /mnt/nasdrive
```

and returns a deterministic exit status code (when `NAS_RUNNER_PROTOCOL=1`; interactive shell runs return `0` on `10..14` so bash `&&` chains work naturally):

| Status Code | Symbolic Name | Meaning & Post-Condition Verified | GUI Toast Notification |
| --- | --- | --- | --- |
| `0` | `OK_GENERIC` | Generic script succeeded | Green Success Toast |
| `10` | `OK_UNLOCKED` | **LUKS unlock & mount confirmed** (`/dev/mapper/<name>` active **and** `mountpoint -q <dir>` true) | **Green Unlock Toast** (*"Drive Unlocked & Mounted"*) |
| `11` | `OK_ALREADY_UNLOCKED` | Idempotent check: drive was already unlocked and mounted | **Info/Green Toast** (*"Already Unlocked & Mounted"*) |
| `12` | `OK_LOCKED` | **Unmount & LUKS lock confirmed** (`mountpoint -q <dir>` false **and** `/dev/mapper/<name>` closed) | **Amber/Blue Lock Toast** (*"Drive Unmounted & Locked"*) |
| `13` | `OK_ALREADY_LOCKED` | Idempotent check: drive was already unmounted and locked | **Info Toast** (*"Drive Already Locked"*) |
| `14` | `OK_SYNCED` | **`rsync` mirror completed** with both `$NAS_DATA_MOUNT` and `$NAS_BACKUP_MOUNT` verified mounted | **Teal/Green Sync Toast** (*"Rsync Backup Completed"*) |
| `20` | `ERR_ENV_MISSING` | Required `NAS_*` drive environment variable is unset or blank | **Red Error Toast** |
| `21` | `ERR_DEVICE_NOT_FOUND` | Block device symlink/node (`$NAS_DATA_DRIVE` / `$NAS_BACKUP_DRIVE`) does not exist | **Red Error Toast** |
| `22` | `ERR_LUKS_UNLOCK_FAILED` | `cryptsetup luksOpen` rejected passphrase or failed | **Red Error Toast** |
| `23` | `ERR_MOUNT_OR_BUSY` | `mount` failed or `umount` / `luksClose` blocked by open files / active SMB handles | **Red Error Toast** |
| `24` | `ERR_PREREQ_NOT_MOUNTED` | Safety guard tripped: `rsync --delete` refused to run because source or backup drive is not mounted | **Amber Warning Toast** (*"Unlock Both Drives Before Sync"*) |
| `25` | `ERR_SYNC_FAILED` | `rsync` exited with a transfer/I/O error | **Red Error Toast** |
