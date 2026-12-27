#!/usr/bin/env bash
# --- @NAS-SCRIPT-META ---
# @id: rsync-stuff
# @name: Rsync 'stuff' -> Backup Drive
# @category: SYNC
# @order: 30
# @target_drive: ALL
# @description: Mirrors $NAS_DATA_MOUNT/stuff/ -> $NAS_BACKUP_MOUNT/stuff/ (verifies both drives mounted first)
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
nas_rsync_subdir "stuff"
