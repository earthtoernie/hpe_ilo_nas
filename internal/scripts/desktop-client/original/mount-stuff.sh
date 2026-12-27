#!/bin/bash
set -e
sudo mount -t cifs //nas.localdomain/stuff /mnt/stuff \
  -o credentials=${HOME}/.smbcreds,uid=<desktop-user>,gid=<desktop-user>,vers=3.1.1,file_mode=0770,dir_mode=0770
echo "Mounted //nas.localdomain/stuff at /mnt/stuff"
