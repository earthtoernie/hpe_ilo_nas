#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: lock-nas-drive
# @name: Unmount & Lock Primary NAS Drive
# @category: LOCK
# @order: 45
# @target_drive: NAS_DATA
# @description: Closes idle Samba handles, unmounts $NAS_DATA_MOUNT, and closes LUKS mapper /dev/mapper/$NAS_DATA_MAPPER
# @needs_sudo: true
# @needs_luks: false
# @confirm: true
# @requires_env: NAS_DATA_MAPPER,NAS_DATA_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_lock_one "Primary NAS Drive" "${NAS_DATA_MAPPER}" "${NAS_DATA_MOUNT}"
rc=$?
if [ "$rc" -eq 13 ]; then
    nas_finish 13 "ALREADY_LOCKED" "${NAS_DATA_MAPPER} is already unmounted and locked"
else
    nas_finish 12 "LOCKED" "${NAS_DATA_MAPPER} unmounted from ${NAS_DATA_MOUNT} and LUKS-locked"
fi
