#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: rsync-windows-backup
# @name: Rsync 'windows_backup' -> Backup Drive
# @category: SYNC
# @order: 32
# @target_drive: ALL
# @description: Mirrors $NAS_DATA_MOUNT/windows_backup/ -> $NAS_BACKUP_MOUNT/windows_backup/ (verifies both mounted)
# @needs_sudo: true
# @needs_luks: false
# @confirm: true
# @requires_env: NAS_DATA_MOUNT,NAS_BACKUP_MOUNT
# --- @END-NAS-SCRIPT-META ---

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"
nas_rsync_subdir "windows_backup"
