#!/bin/bash
# Sanitized template of original desktop CIFS script (verbatim copy backed up locally to ~/nas_scripts_private_backup/)
set -e
sudo mount -t cifs //nas.localdomain/stuff /mnt/stuff \
  -o "credentials=${HOME}/.smbcreds,uid=$(id -u),gid=$(id -g),vers=3.1.1,file_mode=0770,dir_mode=0770"
echo "Mounted //nas.localdomain/stuff at /mnt/stuff"
