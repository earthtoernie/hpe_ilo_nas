#!/usr/bin/env bash
# @name: Unmount 'stuff' from This Desktop
# @description: Unmounts //nas.localdomain/stuff on this Ubuntu PC and removes ~/nas/stuff shortcut

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

desktop_unmount_one "stuff"
rc=$?
if [ "$rc" -eq 12 ]; then
    desktop_finish 12 "LOCKED" "Unmounted //nas.localdomain/stuff from this PC"
elif [ "$rc" -eq 13 ]; then
    desktop_finish 13 "ALREADY_LOCKED" "'stuff' was not mounted on this PC"
else
    desktop_finish 23 "ERR_MOUNT_OR_BUSY" "Could not unmount 'stuff' (close open files in ~/nas/stuff)"
fi
