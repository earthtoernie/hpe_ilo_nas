#!/usr/bin/env bash
# @name: Unlock & Mount Primary NAS Drive
# @description: Unlocks LUKS primary NAS SSD ($HDD_SN1) with hddkey1 and mounts $HDD_MOUNT1 for Samba shares

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"

nas_unlock_slot 1 "$(basename "${BASH_SOURCE[0]}")"
rc=$?
if [ "$rc" -eq 11 ]; then
    nas_finish 11 "ALREADY_UNLOCKED" "${HDD_MAPPER1} is already unlocked and mounted at ${HDD_MOUNT1}"
else
    nas_finish 10 "UNLOCKED" "${HDD_MAPPER1} unlocked and mounted at ${HDD_MOUNT1}"
fi
