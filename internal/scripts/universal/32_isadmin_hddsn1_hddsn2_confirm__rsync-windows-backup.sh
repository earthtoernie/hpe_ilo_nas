#!/usr/bin/env bash
# @name: Rsync 'windows_backup' -> Backup Drive
# @description: Mirrors $HDD_MOUNT1/windows_backup/ -> $HDD_MOUNT2/windows_backup/ (verifies both drives mounted first)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"
nas_rsync_subdir "windows_backup"
