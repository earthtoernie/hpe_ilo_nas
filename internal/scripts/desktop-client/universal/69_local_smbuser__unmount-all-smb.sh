#!/usr/bin/env bash
# @name: Unmount All NAS Shares from This Desktop
# @description: Unmounts all mounted NAS SMB shares (stuff, ubuntu_stuff, windows_backup, more_stuff) on this PC

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

any_unmounted=0
for sh in stuff ubuntu_stuff windows_backup more_stuff; do
    desktop_unmount_one "$sh"
    rc=$?
    if [ "$rc" -eq 12 ]; then
        any_unmounted=1
    elif [ "$rc" -eq 23 ]; then
        desktop_finish 23 "ERR_MOUNT_OR_BUSY" "Share '${sh}' is busy on this PC (close open files in ~/nas/${sh})"
    fi
done

if [ "$any_unmounted" -eq 1 ]; then
    desktop_finish 12 "LOCKED" "Unmounted all NAS SMB shares from this PC"
else
    desktop_finish 13 "ALREADY_LOCKED" "No NAS SMB shares were mounted on this PC"
fi
