#!/usr/bin/env bash
# @name: Mount 'windows_backup' on This Desktop (~/nas/windows_backup)
# @description: Mounts //nas.localdomain/windows_backup on this Ubuntu PC via rootless SMB 3.1.1 (~/nas/windows_backup)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

desktop_mount_share "windows_backup" "${1:-gio}"
