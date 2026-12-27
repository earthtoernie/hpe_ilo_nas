# Internal NAS Server Setup, Samba Config & Universal Script Convention

This `internal/` directory captures the **host-specific server configuration** for `nas.localdomain` (**HPE ProLiant MicroServer Gen10 Plus**, **Ubuntu 26.04.1 LTS**) and the **Universal NAS Script Runner Convention**, kept separate from core HPE iLO / Redfish / VSP code (`iloCore`) so alternative server backends can be plugged into `scriptRunner`.

## Contents

- **[SERVER_SETUP.md](SERVER_SETUP.md)** — Complete server build & rebuild reference:
  - Required Ubuntu packages (`samba`, `cryptsetup`, `rsync`, `openssh-server`)
  - Exact `/etc/passwd` & `/etc/group` accounts (`administrator` UID/GID `1000`, `nasuser` UID/GID `1001`) and Samba `tdbsam` setup (`smbpasswd -a nasuser`)
  - Three-SSD Samsung 870 EVO LUKS storage topology (`dm_crypt-0` OS drive, `nasdrive` 4 TB primary SSD, `backupdrive` 4 TB mirror SSD) and `/mnt/{nasdrive,backupdrive}` mountpoints
  - Samba `SMB3_11` setup, share definitions, and verification commands
- **[SCRIPT_CONVENTION.md](SCRIPT_CONVENTION.md)** — Formal specification of the **`@NAS-SCRIPT-META`** header block, universal drive environment variables (`drives.env`), non-echoed SSH stdin `sudo` + LUKS credential delivery, and deterministic confirmation status codes (`10`–`14`, `20`–`25`).
- **[samba/smb.conf](samba/smb.conf)** — Active `/etc/samba/smb.conf` running on `nas.localdomain` (with `[ubuntu_stuff]`, `[windows_backup]`, `[stuff]`, `[more_stuff]` shares and `server min protocol = SMB3_11`), alongside **[samba/_smb.conf](samba/_smb.conf)** (the pre-edit Ubuntu default backup from `/home/administrator/_smb.conf`).
- **[scripts/original/](scripts/original/)** — Verbatim snapshot of the original `/home/administrator/*.sh` scripts prior to refactoring into the universal convention.
- **[scripts/drives.env.example](scripts/drives.env.example)** — Universal drive environment configuration template (`~/.config/nas-scripts/drives.env` on the NAS host).
- **[scripts/universal/](scripts/universal/)** — Universal convention-compliant scripts deployed to `/home/administrator/scripts/` (and bundled as resources inside the `scriptRunner` Gradle module).
