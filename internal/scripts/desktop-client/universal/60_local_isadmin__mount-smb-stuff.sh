#!/usr/bin/env bash
# @name: Mount NAS 'stuff' Share on Desktop (SMB 3.1.1)
# @description: Mounts //nas.localdomain/stuff at /mnt/stuff on the local Ubuntu workstation using ~/.smbcreds
set -euo pipefail

LOCAL_USER="${SUDO_USER:-${USER}}"
LOCAL_HOME="$(getent passwd "$LOCAL_USER" | cut -d: -f6)"
[ -z "$LOCAL_HOME" ] && LOCAL_HOME="/home/${LOCAL_USER}"

NAS_SMB_HOST="${NAS_SMB_HOST:-nas.localdomain}"
NAS_SMB_SHARE="${NAS_SMB_SHARE:-stuff}"
NAS_LOCAL_MOUNT="${NAS_LOCAL_MOUNT:-/mnt/${NAS_SMB_SHARE}}"
NAS_SMB_CREDS="${NAS_SMB_CREDS:-${LOCAL_HOME}/.smbcreds}"

if [ ! -f "$NAS_SMB_CREDS" ]; then
    echo "[ERROR] Missing SMB credentials file: ${NAS_SMB_CREDS} (expected username=nasuser / password=...)" >&2
    exit 20
fi

if mountpoint -q "$NAS_LOCAL_MOUNT" 2>/dev/null; then
    echo "[OK] //${NAS_SMB_HOST}/${NAS_SMB_SHARE} is already mounted at ${NAS_LOCAL_MOUNT}"
    echo "@NAS_STATUS:code=11;outcome=ALREADY_UNLOCKED;message=//${NAS_SMB_HOST}/${NAS_SMB_SHARE} already mounted at ${NAS_LOCAL_MOUNT}"
    [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ] && exit 11 || exit 0
fi

sudo mkdir -p "$NAS_LOCAL_MOUNT"
sudo mount -t cifs "//${NAS_SMB_HOST}/${NAS_SMB_SHARE}" "$NAS_LOCAL_MOUNT" \
    -o "credentials=${NAS_SMB_CREDS},uid=${LOCAL_USER},gid=${LOCAL_USER},vers=3.1.1,file_mode=0770,dir_mode=0770"

echo "[OK] Mounted //${NAS_SMB_HOST}/${NAS_SMB_SHARE} at ${NAS_LOCAL_MOUNT}"
echo "@NAS_STATUS:code=10;outcome=UNLOCKED;message=Mounted //${NAS_SMB_HOST}/${NAS_SMB_SHARE} at ${NAS_LOCAL_MOUNT}"
[ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ] && exit 10 || exit 0
