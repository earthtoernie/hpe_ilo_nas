# `nas.localdomain` — Internal Ubuntu Server, Accounts, LUKS & Samba Setup

This guide documents how **`nas.localdomain`** (`192.168.1.20`, **HPE ProLiant MicroServer Gen10 Plus**, **Ubuntu 26.04.1 LTS**, kernel `7.0.0-56-generic`) is configured from a fresh default Ubuntu Server install, including user UIDs/GIDs, packages, three-drive LUKS layout, Samba shares, and script organization.

---

## 1. Required Ubuntu Packages

Starting from a default **Ubuntu Server LTS** install (with the installer's LVM + LUKS option enabled on the 250 GB OS SSD), install the NAS storage, encryption, sync, and SMB packages:

```bash
sudo apt update
sudo apt install -y samba cryptsetup rsync openssh-server smbclient cifs-utils
```

### Verified Package Versions on `nas.localdomain`

| Package | Verified Version | Purpose |
| --- | --- | --- |
| `openssh-server` | `1:10.2p1-2ubuntu3.8` | Post-boot `administrator@nas.localdomain` SSH & Script Runner transport |
| `cryptsetup` | `2:2.8.4-1ubuntu4` | LUKS2 unlock/lock for `nasdrive` and `backupdrive` |
| `rsync` | `3.5.2+ds1-2ubuntu0.26.04.1` | Incremental mirror syncs from `/mnt/nasdrive/*` → `/mnt/backupdrive/*` |
| `samba` | `2:4.23.6+dfsg-1ubuntu2.8` | SMB 3.1.1 file shares (`smbd` + `nmbd`) for Linux & Windows clients |

---

## 2. UNIX Accounts (`/etc/passwd` & `/etc/group`) and Samba Account

The server separates **system administration / LUKS / rsync operations** (`administrator`, UID `1000`) from **SMB network share access** (`nasuser`, UID `1001`):

### `/etc/passwd` Entries

| Username | UID | Primary GID | Home Directory | Shell | `/etc/passwd` Line |
| --- | --- | --- | --- | --- | --- |
| `administrator` | `1000` | `1000` (`administrator`) | `/home/administrator` | `/bin/bash` | `administrator:x:1000:1000:Administrator:/home/administrator:/bin/bash` |
| `nasuser` | `1001` | `1001` (`nasuser`) | `/home/nasuser` | `/bin/bash` | `nasuser:x:1001:1001:,,,:/home/nasuser:/bin/bash` |

### `/etc/group` Memberships

```text
adm:x:4:syslog,administrator
cdrom:x:24:administrator
sudo:x:27:administrator
dip:x:30:administrator
plugdev:x:46:administrator
users:x:100:administrator,nasuser
lxd:x:101:administrator
sambashare:x:983:
administrator:x:1000:
nasuser:x:1001:
```

- **`administrator` (`1000:1000`)**: Created during the Ubuntu Server install; member of `sudo (27)` and `users (100)`. Used by Stage 4 SSH and by the **NAS Custom Script Runner** (which uses the same `administrator` SSH password for `sudo`).
- **`nasuser` (`1001:1001`)**: Dedicated Samba share user (`valid users = nasuser` across all 4 SMB shares); member of `users (100)` and registered in Samba's `tdbsam` passdb (`SID S-1-5-21-<DOMAIN-SID>-1000`), **not** in `sudo`.

### How to Recreate `administrator` & `nasuser` on a Fresh Install

(`administrator` with UID `1000` is created automatically by the Ubuntu installer if chosen as the primary admin user.)

```bash
# 1. Create 'nasuser' with explicit UID/GID 1001 so filesystem ownership on existing 4 TB drives matches!
sudo groupadd -g 1001 nasuser
sudo useradd -m -u 1001 -g 1001 -s /bin/bash nasuser
sudo passwd nasuser

# 2. Add both accounts to the shared 'users' (GID 100) group
sudo usermod -aG users administrator
sudo usermod -aG users nasuser

# 3. Register and enable 'nasuser' in Samba's tdbsam database
sudo smbpasswd -a nasuser
sudo smbpasswd -e nasuser

# 4. Verify UNIX IDs and Samba database entry
id administrator
id nasuser
sudo pdbedit -L -v nasuser
```

---

## 3. Storage & Three-SSD LUKS Layout

All three internal drives are **Samsung SSD 870 EVO** units. Because Linux `/dev/sdX` letters (`sda`, `sdb`, `sdc`) can shift across reboots, data drives are addressed via stable `/dev/disk/by-id/...` paths stored in `~/.config/nas-scripts/drives.env`:

| Role | Capacity | `/dev/disk/by-id/...` Path | LUKS UUID | Mapper Name | Mount Point | Unlocked When |
| --- | --- | --- | --- | --- | --- | --- |
| **OS Boot SSD** | `250 GB` (`sdc3`) | `ata-Samsung_SSD_870_EVO_250GB_<OS_SSD_SERIAL>-part3` | `<OS_LUKS_UUID>` | `dm_crypt-0` → LVM `ubuntu--vg-ubuntu--lv` | `/` | **Pre-boot** via HPE iLO 5 SSH `vsp` (Pipeline Step 3) |
| **Primary NAS Data SSD** (`HDD_SN1` / `NAS_DATA_DRIVE`) | `4 TB` (`sda`) | `ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL>` | `<PRIMARY_LUKS_UUID>` | `nasdrive` | `/mnt/nasdrive` | **Post-boot** via Script Runner (`10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh`) |
| **Backup NAS Data SSD** (`HDD_SN2` / `NAS_BACKUP_DRIVE`) | `4 TB` (`sdb`) | `ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL>` | `<BACKUP_LUKS_UUID>` | `backupdrive` | `/mnt/backupdrive` | **Post-boot** via Script Runner (`15_isadmin_hddkey2_hddsn2__unlock-backupdrive.sh`) |

*(Note: Both secondary 4 TB LUKS SSDs are intentionally **omitted** from `/etc/crypttab` and `/etc/fstab` so the OS boots unattended after Stage 3 unlocks `dm_crypt-0`, and data drives remain encrypted at rest until unlocked on demand.)*

### Creating Mount Points (One-Time Setup on Fresh OS Install)

```bash
sudo mkdir -p /mnt/nasdrive /mnt/backupdrive
# Keep unmounted mountpoint directories root-owned & non-writable so writes fail safely if unmounted
sudo chown root:root /mnt/nasdrive /mnt/backupdrive
sudo chmod 0755 /mnt/nasdrive /mnt/backupdrive
```

Once `nasdrive` is unlocked and mounted at `/mnt/nasdrive`, ensure the four share directories exist and are owned by `nasuser:nasuser` (`1001:1001`):

```bash
sudo mkdir -p /mnt/nasdrive/{ubuntu_stuff,windows_backup,stuff,more_stuff}
sudo chown -R nasuser:nasuser /mnt/nasdrive/{ubuntu_stuff,windows_backup,stuff,more_stuff}
```

---

## 4. Samba Setup (`/etc/samba/smb.conf`)

Full copies of the server's active `/etc/samba/smb.conf` and original backup `/home/administrator/_smb.conf` are stored in **[internal/samba/smb.conf](samba/smb.conf)** and **[internal/samba/_smb.conf](samba/_smb.conf)**.

### Key Customizations Made Over Ubuntu's Default `smb.conf`

1. **Global Security & Logging (`[global]`)**:
   - Added `server min protocol = SMB3_11` (rejects legacy SMB1/SMB2/SMB3.0 dialects; enforces SMB 3.1.1).
   - Added `log level = 3` (detailed per-client logs in `/var/log/samba/log.%m`).
   - Kept `workgroup = WORKGROUP`, `server role = standalone server`, `map to guest = bad user`.
2. **Disabled Printer Shares**:
   - Commented out `[printers]` and `[print$]`.
3. **Configured Four Authenticated Shares on `/mnt/nasdrive` (`valid users = nasuser`)**:
   ```ini
   [ubuntu_stuff]
      path = /mnt/nasdrive/ubuntu_stuff
      browseable = yes
      read only = no
      valid users = nasuser

   [windows_backup]
      path = /mnt/nasdrive/windows_backup
      browseable = yes
      read only = no
      valid users = nasuser

   [stuff]
      path = /mnt/nasdrive/stuff
      browseable = yes
      read only = no
      valid users = nasuser

   [more_stuff]
      path = /mnt/nasdrive/more_stuff
      browseable = yes
      read only = no
      valid users = nasuser
   ```

### Installing & Verifying `smb.conf` on a Fresh Server

```bash
# 1. Back up stock config and install our smb.conf
sudo cp /etc/samba/smb.conf /etc/samba/smb.conf.orig
sudo cp smb.conf /etc/samba/smb.conf

# 2. Validate syntax & effective share definitions
testparm -s

# 3. Enable and restart Samba daemons
sudo systemctl enable --now smbd nmbd
sudo systemctl restart smbd nmbd

# 4. If UFW firewall is enabled later, allow Samba & SSH:
# sudo ufw allow OpenSSH
# sudo ufw allow Samba

# 5. Test local share listing as 'nasuser'
smbclient -L //localhost -U nasuser
```

---

## 5. Script Layout on `nas.localdomain`

- **`/home/administrator/.config/nas-scripts/drives.env`**: Holds the hardware-specific `/dev/disk/by-id/...` variables (`HDD_SN1` / `NAS_DATA_DRIVE`, `HDD_SN2` / `NAS_BACKUP_DRIVE`, mapper names, and mountpoints) so scripts remain 100% hardware-agnostic.
- **`/home/administrator/scripts/`**: Houses the filename-convention universal scripts (`10_isadmin_hddkey1_hddsn1__unlock-nasdrive.sh`, `15_isadmin_hddkey2_hddsn2__unlock-backupdrive.sh`, `20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh`, `30_isadmin_hddsn1_hddsn2_confirm__rsync-stuff.sh`, `31_isadmin_hddsn1_hddsn2_confirm__rsync-ubuntu-stuff.sh`, `32_isadmin_hddsn1_hddsn2_confirm__rsync-windows-backup.sh`, `40_isadmin_hddsn2__unmount-backupdrive.sh`, `45_isadmin_hddsn1_confirm__unmount-nasdrive.sh`, `50_isadmin_hddsn1_hddsn2_confirm__lock-all-drives.sh`), discovered automatically by the JavaFX **NAS Script Runner** (documented in **[../docs/SCRIPT_CONVENTIONS.md](../docs/SCRIPT_CONVENTIONS.md)**).
- **`/home/administrator/scripts_archive/`**: Preserves the original pre-refactor scripts (`mountme_nasdrive.sh`, `mountme_backupdrive.sh`, `unmountme_nasdrive.sh`, `rsync_*.sh`), also archived in **[internal/scripts/original/](scripts/original/)**.
