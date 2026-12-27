#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: lock-all-drives
# @name: Unmount & Lock Both NAS + Backup Drives
# @category: LOCK
# @order: 50
# @target_drive: ALL
# @description: Flushes writes, unmounts both $NAS_BACKUP_MOUNT and $NAS_DATA_MOUNT, and closes both LUKS mappers
# @needs_sudo: true
# @needs_luks: false
# @confirm: true
# @requires_env: NAS_DATA_MAPPER,NAS_DATA_MOUNT,NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_lock_one "Backup NAS Drive" "${NAS_BACKUP_MAPPER}" "${NAS_BACKUP_MOUNT}"
rc1=$?
nas_lock_one "Primary NAS Drive" "${NAS_DATA_MAPPER}" "${NAS_DATA_MOUNT}"
rc2=$?

if [ "$rc1" -eq 13 ] && [ "$rc2" -eq 13 ]; then
    nas_finish 13 "ALREADY_LOCKED" "Both ${NAS_DATA_MAPPER} and ${NAS_BACKUP_MAPPER} were already unmounted and locked"
else
    nas_finish 12 "LOCKED" "Both ${NAS_DATA_MAPPER} and ${NAS_BACKUP_MAPPER} are unmounted and LUKS-locked"
fi
