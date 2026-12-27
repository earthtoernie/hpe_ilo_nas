#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: unlock-nas-drive
# @name: Unlock & Mount Primary NAS Drive
# @category: UNLOCK
# @order: 10
# @target_drive: NAS_DATA
# @description: Unlocks LUKS primary NAS SSD ($NAS_DATA_DRIVE) and mounts $NAS_DATA_MOUNT for Samba shares
# @needs_sudo: true
# @needs_luks: true
# @confirm: false
# @requires_env: NAS_DATA_DRIVE,NAS_DATA_MAPPER,NAS_DATA_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_unlock_one "Primary NAS Drive" "${NAS_DATA_DRIVE:-}" "${NAS_DATA_MAPPER}" "${NAS_DATA_MOUNT}"
rc=$?
if [ "$rc" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "${NAS_DATA_MAPPER} is already unlocked and mounted at ${NAS_DATA_MOUNT}"
else
    nas_finish 10 "UNLOCKED" "${NAS_DATA_MAPPER} unlocked and mounted at ${NAS_DATA_MOUNT}"
fi
