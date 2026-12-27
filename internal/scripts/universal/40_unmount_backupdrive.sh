#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: lock-backup-drive
# @name: Unmount & Lock Backup NAS Drive
# @category: LOCK
# @order: 40
# @target_drive: NAS_BACKUP
# @description: Flushes writes, unmounts $NAS_BACKUP_MOUNT, and closes LUKS mapper /dev/mapper/$NAS_BACKUP_MAPPER
# @needs_sudo: true
# @needs_luks: false
# @confirm: false
# @requires_env: NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_lock_one "Backup NAS Drive" "${NAS_BACKUP_MAPPER}" "${NAS_BACKUP_MOUNT}"
rc=$?
if [ "$rc" -eq 13 ]; then
    nas_finish 13 "ALREADY_LOCKED" "${NAS_BACKUP_MAPPER} is already unmounted and locked"
else
    nas_finish 12 "LOCKED" "${NAS_BACKUP_MAPPER} unmounted from ${NAS_BACKUP_MOUNT} and LUKS-locked"
fi
