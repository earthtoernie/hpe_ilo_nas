#!/usr/bin/env bash
# @name: Mount 'ubuntu_stuff' on This Desktop (~/nas/ubuntu_stuff)
# @description: Mounts //nas.localdomain/ubuntu_stuff on this Ubuntu PC via rootless SMB 3.1.1 (~/nas/ubuntu_stuff)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_desktop_smb.sh
source "${SCRIPT_DIR}/_lib_desktop_smb.sh"

desktop_mount_share "ubuntu_stuff" "${1:-gio}"
