#!/usr/bin/env bash
# @name: Mount 'more_stuff' on This Desktop (~/nas/more_stuff)
# @description: Mounts //nas.localdomain/more_stuff on this Ubuntu PC via rootless SMB 3.1.1 (~/nas/more_stuff)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

desktop_mount_share "more_stuff" "${1:-gio}"
