# HPE iLO NAS Manager — Documentation Index

All technical, architectural, convention, server setup, and desktop client guides live in this `docs/` directory (alongside the top-level **[README.md](../README.md)** and operator **[USER_MANUAL.md](../USER_MANUAL.md)**).

## Guides in `docs/`

0. **[BLOG_POST.md](BLOG_POST.md)** — **Blog Post & Full Visual Feature Showcase** *(20 live screenshots in [`screenshots/`](screenshots/))* — End-to-end walkthrough of unlocking and operating an encrypted DIY Ubuntu + Samba (`SMB 3.1.1`) NAS on an HPE ProLiant server with iLO 5 (no commercial NAS required).
1. **[SCRIPT_CONVENTIONS.md](SCRIPT_CONVENTIONS.md)** — **Filename Token Convention & Describe Guide**:
   - How script filenames encode capabilities directly (e.g. `20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh`)
   - Complete token reference (`isadmin`, `hddkey1`, `hddkey2`, `hddsn1`, `hddsn2`, `smbuser`, `confirm`, `local`)
   - Non-echoed stdin credential line order, universal environment variables (`HDD_SN1`/`NAS_DATA_DRIVE`, `HDD_SN2`/`NAS_BACKUP_DRIVE`), and confirmation exit status codes (`10`–`14`, `20`–`25`)
   - How to use **`Scripts → Script Conventions & Describe...`** in the GUI
2. **[DESKTOP_SMB_CLIENT.md](DESKTOP_SMB_CLIENT.md)** — **Ubuntu Desktop CIFS / Samba Client Mount Guide**:
   - Mounting `//nas.localdomain/stuff` (and sibling shares) on the Ubuntu desktop workstation (`/mnt/stuff`)
   - Rootless `gio mount` (`~/nas/stuff`) plus optional `~/.smbcreds` (`chmod 600`) and `cifs-utils` (`vers=3.1.1`)
   - Reference for the desktop scripts moved from repo root into **[internal/scripts/desktop-client/](../internal/scripts/desktop-client/)**
3. **[SERVER_AND_SAMBA_SETUP.md](SERVER_AND_SAMBA_SETUP.md)** — **NAS Host (`nas.localdomain`) Accounts, LUKS & Samba Setup**:
   - Required Ubuntu Server packages, `/etc/passwd` UIDs (`administrator = 1000`, `nasuser = 1001`), 3-SSD Samsung 870 EVO LUKS layout, and Samba `SMB3_11` configuration (paired with **[internal/samba/smb.conf](../internal/samba/smb.conf)**)
4. **[PREBOOT_LUKS_UNLOCK.md](PREBOOT_LUKS_UNLOCK.md)** — **Pre-Boot Initial OS LUKS Unlock over HPE iLO 5 SSH (`vsp`)**:
   - UEFI `ConSplitter` vs. GRUB `serial` double-echo explanation, `ExitBootServices()` → `ttyS0` handoff, BMC VSP ring buffer (`vsp log`), non-submitting `TAB` (`0x09`) missed-prompt probing, atomic `ESC (` detach, and Ubuntu's early-boot `/run/nologin` window
5. **[KEYRING_GUIDE.md](KEYRING_GUIDE.md)** — **Ubuntu GNOME Keyring & Java 25 FFM Guide**:
   - `libsecret-1.so.0`, `secret-tool` CLI, Seahorse GUI, and Java 25 Foreign Function & Memory native bindings
6. **[GRADLE_UPGRADE.md](GRADLE_UPGRADE.md)** — **Gradle 9 Multi-Module Build Architecture**:
   - `build-logic/` convention plugins, Version Catalog (`gradle/libs.versions.toml`), Configuration Cache, and module boundaries (`iloCore`, `scriptRunner`, `nasGui`, `application`)
