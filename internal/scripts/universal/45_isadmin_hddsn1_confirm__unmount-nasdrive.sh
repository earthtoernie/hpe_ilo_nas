#!/usr/bin/env bash
# @name: Unmount & Lock Primary NAS Drive
# @description: Closes idle Samba handles, unmounts $HDD_MOUNT1, and closes LUKS mapper /dev/mapper/$HDD_MAPPER1

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_lock_slot 1
rc=$?
if [ "$rc" -eq 13 ]; then
    nas_finish 13 "ALREADY_LOCKED" "${HDD_MAPPER1} is already unmounted and locked"
else
    nas_finish 12 "LOCKED" "${HDD_MAPPER1} unmounted from ${HDD_MOUNT1} and LUKS-locked"
fi
