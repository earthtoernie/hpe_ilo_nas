#!/usr/bin/env bash
# @name: Unlock & Mount Backup NAS Drive
# @description: Unlocks LUKS backup SSD ($HDD_SN2) with hddkey2 and mounts $HDD_MOUNT2 for rsync mirrors

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_unlock_slot 2 "$(basename "${BASH_SOURCE[0]}")"
rc=$?
if [ "$rc" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "${HDD_MAPPER2} is already unlocked and mounted at ${HDD_MOUNT2}"
else
    nas_finish 10 "UNLOCKED" "${HDD_MAPPER2} unlocked and mounted at ${HDD_MOUNT2}"
fi
