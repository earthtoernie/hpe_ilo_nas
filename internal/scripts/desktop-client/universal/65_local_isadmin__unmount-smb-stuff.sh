#!/usr/bin/env bash
# @name: Unmount NAS 'stuff' Share on Desktop
# @description: Flushes and unmounts /mnt/stuff on the local Ubuntu workstation before locking NAS drives
set -euo pipefail

NAS_SMB_SHARE="${NAS_SMB_SHARE:-stuff}"
NAS_LOCAL_MOUNT="${NAS_LOCAL_MOUNT:-/mnt/${NAS_SMB_SHARE}}"

if ! mountpoint -q "$NAS_LOCAL_MOUNT" 2>/dev/null; then
    echo "[OK] ${NAS_LOCAL_MOUNT} is already unmounted"
    echo "@NAS_STATUS:code=13;outcome=ALREADY_LOCKED;message=${NAS_LOCAL_MOUNT} is already unmounted"
    [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ] && exit 13 || exit 0
fi

sync
sudo umount "$NAS_LOCAL_MOUNT"
echo "[OK] Unmounted ${NAS_LOCAL_MOUNT}"
echo "@NAS_STATUS:code=12;outcome=LOCKED;message=Unmounted ${NAS_LOCAL_MOUNT}"
[ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ] && exit 12 || exit 0
