#!/bin/bash
# Sanitized template of original script (real SSD serial backed up locally to ~/nas_scripts_private_backup/)

cryptsetup luksOpen /dev/disk/by-id/ata-Samsung_SSD_870_EVO_4TB_<BACKUP_SSD_SERIAL> backupdrive
mount /dev/mapper/backupdrive /mnt/backupdrive
