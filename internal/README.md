# Internal NAS Server Setup, Samba Config & Script Assets

This `internal/` directory holds the **host-specific server configuration** for `nas.localdomain` (**HPE ProLiant MicroServer Gen10 Plus**, **Ubuntu 26.04.1 LTS**), Samba configuration files, and both **remote NAS** and **local Ubuntu desktop client** scripts.

For the maintained documentation collection, see **[../docs/README.md](../docs/README.md)**.

## Contents

- **[SERVER_SETUP.md](SERVER_SETUP.md)** — Complete server build & rebuild reference (`administrator` UID `1000`, `nasuser` UID `1001`, 3-SSD Samsung 870 EVO LUKS topology, Samba `SMB3_11` setup).
- **[SCRIPT_CONVENTION.md](SCRIPT_CONVENTION.md)** — Summary pointer to **[../docs/SCRIPT_CONVENTIONS.md](../docs/SCRIPT_CONVENTIONS.md)** covering filename capability tokens (`isadmin_hddkey1_hddsn1_hddsn2_hddkey2`), `drives.env`, and confirmation exit codes (`10`–`14`, `20`–`25`).
- **[samba/smb.conf](samba/smb.conf)** & **[samba/_smb.conf](samba/_smb.conf)** — Active `/etc/samba/smb.conf` and pre-edit backup from `nas.localdomain`.
- **[scripts/drives.env.example](scripts/drives.env.example)** — Universal drive environment template (`~/.config/nas-scripts/drives.env`).
- **[scripts/original/](scripts/original/)** — Verbatim snapshot of the original `/home/administrator/*.sh` scripts on `nas.localdomain`.
- **[scripts/universal/](scripts/universal/)** — Filename-convention NAS scripts deployed to `administrator@nas.localdomain:~/scripts/` (and bundled as classpath resources inside `scriptRunner`).
- **[scripts/desktop-client/](scripts/desktop-client/)** — Local Ubuntu desktop workstation SMB 3.1.1 mount & unmount scripts (rootless `gio mount` → `~/nas/<share>` by default, zero `sudo`):
  - **[scripts/desktop-client/original/](scripts/desktop-client/original/)** — Original `mount-stuff.sh` and `unmount-stuff.sh` moved from the repository root.
  - **[scripts/desktop-client/universal/](scripts/desktop-client/universal/)** — Convention-named `60_local_smbuser__mount-smb-stuff.sh` .. `69_local_smbuser__unmount-all-smb.sh` + `_lib_desktop_smb.sh` (documented in **[../docs/DESKTOP_SMB_CLIENT.md](../docs/DESKTOP_SMB_CLIENT.md)**).
