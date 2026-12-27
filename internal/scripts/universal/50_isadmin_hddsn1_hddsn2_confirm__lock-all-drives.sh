#!/usr/bin/env bash
# @name: Unmount & Lock Both NAS + Backup Drives
# @description: Flushes writes, unmounts both $HDD_MOUNT2 and $HDD_MOUNT1, and closes both LUKS mappers

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_lock_slot 2
rc1=$?
nas_lock_slot 1
rc2=$?

if [ "$rc1" -eq 13 ] && [ "$rc2" -eq 13 ]; then
    nas_finish 13 "ALREADY_LOCKED" "Both ${HDD_MAPPER1} and ${HDD_MAPPER2} were already unmounted and locked"
else
    nas_finish 12 "LOCKED" "Both ${HDD_MAPPER1} and ${HDD_MAPPER2} are unmounted and LUKS-locked"
fi
