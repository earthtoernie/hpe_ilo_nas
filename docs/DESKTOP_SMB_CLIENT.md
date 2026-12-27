# Ubuntu Desktop Workstation — Rootless NAS Samba (`SMB 3.1.1`) Mounts

Once `nas.localdomain` is booted and **`10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh`** has unlocked `/mnt/nasdrive` on the NAS, your Ubuntu desktop workstation can mount the NAS Samba shares (`stuff`, `ubuntu_stuff`, `windows_backup`, `more_stuff`) **with zero `sudo`, zero extra packages, and zero plaintext `.smbcreds` files on disk**.

---

## 1. Why Rootless `gio mount` (`gvfs-smb` + `gvfs-fuse`) Is Used by Default

A standard Ubuntu Desktop installation already ships with **`gio`** (`gvfs-backends` + `gvfs-fuse` + `libsmbclient0`), whereas `cifs-utils` (`/sbin/mount.cifs`) is not pre-installed and requires root `sudo` + a plaintext `~/.smbcreds` file.

Our local desktop scripts use `gio mount smb://nasuser@nas.localdomain/<share>`:
- **No `sudo` required on your desktop** (`local_smbuser` tokens only—no `isadmin`).
- **No plaintext `~/.smbcreds` file required**: When launched from the app, `LocalDesktopScriptRunner` pipes your stored GNOME Keyring password directly over non-echoed stdin (`setPty=false`). When run manually in a terminal, `gio mount` prompts interactively or uses GNOME Keyring.
- **SMB 3.1.1 enforced**: Negotiates `SMB3_11` cleanly against `nas.localdomain`'s `/etc/samba/smb.conf`.
- **Clean POSIX path + Ubuntu Files integration**: Automatically symlinks **`~/nas/<share>`** (e.g. `~/nas/stuff` → `/run/user/$UID/gvfs/smb-share:server=nas.localdomain,share=stuff,user=nasuser`) **and** surfaces the mounted share in Ubuntu's **Files (Nautilus)** sidebar.
- **Smart Prerequisite Guard (`Code 24`)**: If you try to mount a share before unlocking `nasdrive` on the server, the script detects `BAD_NETWORK_NAME` / `No such file` and triggers an Amber/Red Toast reminding you to unlock **Primary NAS Drive** first.

---

## 2. Included Desktop Scripts (`internal/scripts/desktop-client/`)

All local desktop scripts are included in the repository (and auto-synced to `~/.local/share/hpe-ilo-nas/desktop-scripts/` by the app):

### Universal Rootless Desktop Scripts (`internal/scripts/desktop-client/universal/`)

| Script | Filename Tokens | Purpose |
| --- | --- | --- |
| [`_lib_desktop_smb.sh`](../internal/scripts/desktop-client/universal/_lib_desktop_smb.sh) | *(hidden helper)* | Shared rootless `gio mount` + `~/nas/<share>` symlink & optional `--cifs` helper library |
| [`60_local_smbuser__mount-smb-stuff.sh`](../internal/scripts/desktop-client/universal/60_local_smbuser__mount-smb-stuff.sh) | `60`, `local`, `smbuser` | Mount `//nas.localdomain/stuff` at `~/nas/stuff` (`Code 10` / `11`) |
| [`61_local_smbuser__mount-smb-ubuntu-stuff.sh`](../internal/scripts/desktop-client/universal/61_local_smbuser__mount-smb-ubuntu-stuff.sh) | `61`, `local`, `smbuser` | Mount `//nas.localdomain/ubuntu_stuff` at `~/nas/ubuntu_stuff` (`Code 10` / `11`) |
| [`62_local_smbuser__mount-smb-windows-backup.sh`](../internal/scripts/desktop-client/universal/62_local_smbuser__mount-smb-windows-backup.sh) | `62`, `local`, `smbuser` | Mount `//nas.localdomain/windows_backup` at `~/nas/windows_backup` (`Code 10` / `11`) |
| [`63_local_smbuser__mount-smb-more-stuff.sh`](../internal/scripts/desktop-client/universal/63_local_smbuser__mount-smb-more-stuff.sh) | `63`, `local`, `smbuser` | Mount `//nas.localdomain/more_stuff` at `~/nas/more_stuff` (`Code 10` / `11`) |
| [`65_local_smbuser__unmount-smb-stuff.sh`](../internal/scripts/desktop-client/universal/65_local_smbuser__unmount-smb-stuff.sh) | `65`, `local`, `smbuser` | Unmount `stuff` on this PC and remove `~/nas/stuff` symlink (`Code 12` / `13`) |
| [`69_local_smbuser__unmount-all-smb.sh`](../internal/scripts/desktop-client/universal/69_local_smbuser__unmount-all-smb.sh) | `69`, `local`, `smbuser` | Unmount all 4 NAS SMB shares on this PC before locking NAS drives (`Code 12` / `13`) |

*(Your original `sudo mount -t cifs` scripts are also preserved verbatim in [`internal/scripts/desktop-client/original/mount-stuff.sh`](../internal/scripts/desktop-client/original/mount-stuff.sh) and [`unmount-stuff.sh`](../internal/scripts/desktop-client/original/unmount-stuff.sh).)*

---

## 3. Running Desktop Mounts from the App or Terminal

### From the JavaFX App (Recommended — Zero `sudo`)

1. **Quick Menu**: Click **`Scripts → This PC: Mount 'stuff' (~/nas/stuff)`** (or **`Scripts → This PC: Unmount 'stuff'`**, or **`Scripts → This PC: More Desktop SMB Shares ▸`**).
2. **Script Runner Window (`Ctrl+R`)**: Open **`Scripts → Open Script Runner (NAS & This PC)...`**, switch to the **`This Desktop PC — SMB (6)`** tab, and **double-click** any share to mount or unmount it.
   - Card **`3 · THIS DESKTOP PC (SMB 3.1.1)`** at the top updates live (`MOUNTED (1)` → `~/nas/{stuff}`), has an **`Open ~/nas`** button to launch Ubuntu Files, and pops a Green (`CODE 10`) or Amber (`CODE 12`) **Toast Notification**.

### From a Local Terminal on This PC (Zero `sudo`)

```bash
# Mount //nas.localdomain/stuff -> ~/nas/stuff
./internal/scripts/desktop-client/universal/60_local_smbuser__mount-smb-stuff.sh
ls -la ~/nas/stuff

# Unmount ~/nas/stuff (or unmount all shares before locking NAS drives)
./internal/scripts/desktop-client/universal/65_local_smbuser__unmount-smb-stuff.sh
./internal/scripts/desktop-client/universal/69_local_smbuser__unmount-all-smb.sh
```

---

## 4. Optional Kernel `CIFS` Mode (`--cifs`, Only If You Specifically Need `/mnt/<share>`)

If you ever specifically need a root-mounted kernel `cifs` mount at `/mnt/stuff` instead of rootless `~/nas/stuff`:

1. Install `cifs-utils` once on your desktop and create `~/.smbcreds` (`0600`):
   ```bash
   sudo apt update && sudo apt install -y cifs-utils
   printf 'username=nasuser\npassword=YOUR_NASUSER_PASSWORD\n' > ~/.smbcreds
   chmod 600 ~/.smbcreds
   ```
2. Pass `--cifs` to any of the desktop mount scripts:
   ```bash
   ./internal/scripts/desktop-client/universal/60_local_smbuser__mount-smb-stuff.sh --cifs
   ```
