#!/usr/bin/env bash
# @name: Mount 'stuff' on This Desktop (~/nas/stuff)
# @description: Mounts //nas.localdomain/stuff on this Ubuntu PC via rootless SMB 3.1.1 (GVFS + ~/nas/stuff shortcut)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

desktop_mount_share "stuff" "${1:-gio}"
