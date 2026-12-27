# Ubuntu Desktop Workstation — Mounting NAS Samba (`SMB 3.1.1`) Shares

Once `nas.localdomain` is booted and **`10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh`** has unlocked `/mnt/nasdrive` (via **`Scripts → Open NAS Script Runner...`**), your Ubuntu desktop workstation can mount the NAS Samba shares over `CIFS` (`SMB 3.1.1`).

> **In-App Quick Copy + Toast:** In the main window's top menu bar, open **`Local Scripts`** and click any share (`Copy: Mount 'stuff' (/mnt/stuff)`, `Copy: Unmount 'stuff'`, or any of `ubuntu_stuff`, `windows_backup`, `more_stuff`). It copies the exact command to your clipboard and pops a **Toast** showing what to paste into your local PC terminal—without storing your local desktop's `sudo` password in the app.

The desktop mount scripts you placed in the repository root have been archived and organized under **[internal/scripts/desktop-client/](../internal/scripts/desktop-client/)**:
- **Original verbatim scripts**:
  - [`internal/scripts/desktop-client/original/mount-stuff.sh`](../internal/scripts/desktop-client/original/mount-stuff.sh)
  - [`internal/scripts/desktop-client/original/unmount-stuff.sh`](../internal/scripts/desktop-client/original/unmount-stuff.sh)
- **Convention-named universal desktop scripts**:
  - [`internal/scripts/desktop-client/universal/60_local_isadmin__mount-smb-stuff.sh`](../internal/scripts/desktop-client/universal/60_local_isadmin__mount-smb-stuff.sh)
  - [`internal/scripts/desktop-client/universal/65_local_isadmin__unmount-smb-stuff.sh`](../internal/scripts/desktop-client/universal/65_local_isadmin__unmount-smb-stuff.sh)

---

## 1. One-Time Ubuntu Desktop Prerequisite Setup

1. **Install `cifs-utils`** on your Ubuntu desktop:
   ```bash
   sudo apt update
   sudo apt install -y cifs-utils
   ```

2. **Create your local SMB credentials file (`~/.smbcreds`)** with `0600` permissions (never commit this file to Git):
   ```bash
   cat > ~/.smbcreds << 'EOF'
   username=nasuser
   password=YOUR_NASUSER_SMB_PASSWORD
   EOF
   chmod 600 ~/.smbcreds
   ```
   *(Note: Samba shares on `nas.localdomain` use `valid users = nasuser` (`UID 1001`) and enforce `server min protocol = SMB3_11`; see **[SERVER_AND_SAMBA_SETUP.md](SERVER_AND_SAMBA_SETUP.md)**.)*

3. **Create the local mountpoint directory** on your desktop:
   ```bash
   sudo mkdir -p /mnt/stuff
   ```

---

## 2. Mounting & Unmounting from the Desktop

### Mount `//nas.localdomain/stuff` → `/mnt/stuff`

```bash
./internal/scripts/desktop-client/universal/60_local_isadmin__mount-smb-stuff.sh
```

Or to mount a different share (such as `ubuntu_stuff`, `windows_backup`, or `more_stuff`) using environment overrides:

```bash
NAS_SMB_SHARE=ubuntu_stuff NAS_LOCAL_MOUNT=/mnt/ubuntu_stuff \
  ./internal/scripts/desktop-client/universal/60_local_isadmin__mount-smb-stuff.sh
```

Key CIFS mount flags used:
- `vers=3.1.1` — matches `server min protocol = SMB3_11` in `/etc/samba/smb.conf` on `nas.localdomain`
- `credentials=/home/<desktop-user>/.smbcreds` — authenticates as `nasuser` without exposing credentials in `ps aux`
- `uid=<desktop-uid>,gid=<desktop-gid>,file_mode=0770,dir_mode=0770` — maps mounted files cleanly to your local desktop user (`ernie`) while Samba writes files as `nasuser` (`1001:1001`) on `/mnt/nasdrive`

### Unmount `/mnt/stuff` (Recommended Before Locking `nasdrive` or Shutting Down NAS)

```bash
./internal/scripts/desktop-client/universal/65_local_isadmin__unmount-smb-stuff.sh
```

Unmounting `/mnt/stuff` on your desktop first avoids hanging CIFS handles on your workstation and ensures `/mnt/nasdrive` unmounts cleanly when you run **`45_isadmin_hddsn1_confirm__unmount-nasdrive.sh`** or **`50_isadmin_hddsn1_hddsn2_confirm__lock-all-drives.sh`**.
