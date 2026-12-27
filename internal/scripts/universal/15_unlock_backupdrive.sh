#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: unlock-backup-drive
# @name: Unlock & Mount Backup NAS Drive
# @category: UNLOCK
# @order: 15
# @target_drive: NAS_BACKUP
# @description: Unlocks LUKS backup SSD ($NAS_BACKUP_DRIVE) and mounts $NAS_BACKUP_MOUNT for rsync mirrors
# @needs_sudo: true
# @needs_luks: true
# @confirm: false
# @requires_env: NAS_BACKUP_DRIVE,NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_unlock_one "Backup NAS Drive" "${NAS_BACKUP_DRIVE:-}" "${NAS_BACKUP_MAPPER}" "${NAS_BACKUP_MOUNT}"
rc=$?
if [ "$rc" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "${NAS_BACKUP_MAPPER} is already unlocked and mounted at ${NAS_BACKUP_MOUNT}"
else
    nas_finish 10 "UNLOCKED" "${NAS_BACKUP_MAPPER} unlocked and mounted at ${NAS_BACKUP_MOUNT}"
fi
