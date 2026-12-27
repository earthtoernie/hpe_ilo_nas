#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: unlock-all-drives
# @name: Unlock & Mount Both NAS + Backup Drives
# @category: UNLOCK
# @order: 20
# @target_drive: ALL
# @description: Unlocks and mounts both primary ($NAS_DATA_MOUNT) and backup ($NAS_BACKUP_MOUNT) 4 TB LUKS drives
# @needs_sudo: true
# @needs_luks: true
# @confirm: false
# @requires_env: NAS_DATA_DRIVE,NAS_DATA_MAPPER,NAS_DATA_MOUNT,NAS_BACKUP_DRIVE,NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_unlock_one "Primary NAS Drive" "${NAS_DATA_DRIVE:-}" "${NAS_DATA_MAPPER}" "${NAS_DATA_MOUNT}"
rc1=$?
nas_unlock_one "Backup NAS Drive" "${NAS_BACKUP_DRIVE:-}" "${NAS_BACKUP_MAPPER}" "${NAS_BACKUP_MOUNT}"
rc2=$?

if [ "$rc1" -eq 11 ] && [ "$rc2" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "Both ${NAS_DATA_MAPPER} and ${NAS_BACKUP_MAPPER} were already unlocked and mounted"
else
    nas_finish 10 "UNLOCKED" "Both ${NAS_DATA_MAPPER} (${NAS_DATA_MOUNT}) and ${NAS_BACKUP_MAPPER} (${NAS_BACKUP_MOUNT}) are unlocked and mounted"
fi
