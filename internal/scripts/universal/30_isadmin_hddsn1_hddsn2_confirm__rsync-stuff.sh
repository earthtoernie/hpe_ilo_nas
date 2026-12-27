#!/usr/bin/env bash
# @name: Rsync 'stuff' -> Backup Drive
# @description: Mirrors $HDD_MOUNT1/stuff/ -> $HDD_MOUNT2/stuff/ (verifies both drives mounted first)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_lib_nas.sh
source "${SCRIPT_DIR}/_lib_nas.sh"

nas_load_env
nas_require_root "$@"
nas_rsync_subdir "stuff"
