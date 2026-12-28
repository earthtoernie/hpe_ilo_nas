# Server Accounts, LUKS Topology & Samba Setup (`nas.localdomain`)

This document summarizes the host configuration on **`nas.localdomain`** (example LAN IP `192.168.1.20`) and links directly to the canonical server configuration files in **[internal/](../internal/)**.

- **Full Server Rebuild & Account Reference**: **[internal/SERVER_SETUP.md](../internal/SERVER_SETUP.md)**
- **Active Samba Configuration (`/etc/samba/smb.conf`)**: **[internal/samba/smb.conf](../internal/samba/smb.conf)**
- **Pre-Edit Default Samba Backup (`/home/administrator/_smb.conf`)**: **[internal/samba/_smb.conf](../internal/samba/_smb.conf)**
- **Script Convention & Status Codes**: **[SCRIPT_CONVENTIONS.md](SCRIPT_CONVENTIONS.md)**

---

## Quick Account & Storage Summary

### `/etc/passwd` & Samba Accounts

| Account | UID | GID | Groups | Role |
| --- | --- | --- | --- | --- |
| `administrator` | `1000` | `1000` | `administrator(1000)`, `sudo(27)`, `users(100)`, `adm(4)`, `cdrom(24)`, `dip(30)`, `plugdev(46)`, `lxd(101)` | SSH login, `sudo` operator (`isadmin`), LUKS unlock/lock & `rsync` runner |
| `nasuser` | `1001` | `1001` | `nasuser(1001)`, `users(100)` | Samba `tdbsam` share user (`valid users = nasuser` on `[stuff]`, `[ubuntu_stuff]`, `[windows_backup]`, `[more_stuff]`) |

### LUKS Drives & Filename Token Mapping

| Filename Tokens | Drive Role | `/dev/disk/by-id/...` | Mapper | Mount Point |
| --- | --- | --- | --- | --- |
| *(Stage 3 iLO VSP)* | 250 GB OS Boot SSD | `ata-Samsung_SSD_870_EVO_250GB_<OS_SSD_SERIAL>-part3` | `dm_crypt-0` → `ubuntu--vg-ubuntu--lv` | `/` |
| `hddsn1` + `hddkey1` | 4 TB Primary NAS SSD (`HDD_SN1` / `NAS_DATA_DRIVE`) | `ata-Samsung_SSD_870_EVO_4TB_<PRIMARY_SSD_SERIAL>` | `nasdrive` | `/mnt/nasdrive` |
| `hddsn2` + `hddkey2` | 4 TB Backup NAS SSD (`HDD_SN2` / `NAS_BACKUP_DRIVE`) | `ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL>` | `backupdrive` | `/mnt/backupdrive` |
