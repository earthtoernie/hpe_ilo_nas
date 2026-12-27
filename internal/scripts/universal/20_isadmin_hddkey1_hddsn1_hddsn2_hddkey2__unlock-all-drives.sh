#!/usr/bin/env bash
# @name: Unlock & Mount Both NAS + Backup Drives
# @description: Unlocks and mounts both primary ($HDD_SN1 -> $HDD_MOUNT1) and backup ($HDD_SN2 -> $HDD_MOUNT2) 4 TB LUKS drives

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

CALLER="$(basename "${BASH_SOURCE[0]}")"
nas_unlock_slot 1 "$CALLER"
rc1=$?
nas_unlock_slot 2 "$CALLER"
rc2=$?

if [ "$rc1" -eq 11 ] && [ "$rc2" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "Both ${HDD_MAPPER1} and ${HDD_MAPPER2} were already unlocked and mounted"
else
    nas_finish 10 "UNLOCKED" "Both ${HDD_MAPPER1} (${HDD_MOUNT1}) and ${HDD_MAPPER2} (${HDD_MOUNT2}) are unlocked and mounted"
fi
