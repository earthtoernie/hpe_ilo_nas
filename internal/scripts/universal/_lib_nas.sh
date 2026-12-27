#!/usr/bin/env bash
# Shared helper library for @NAS-SCRIPT-META universal scripts (no header -> hidden from menu).
set -uo pipefail

nas_resolve_user_home() {
    local target_user="${SUDO_USER:-${USER:-administrator}}"
    local resolved=""
    if command -v getent >/dev/null 2>&1; then
        resolved="$(getent passwd "$target_user" | cut -d: -f6)"
    fi
    if [ -z "$resolved" ]; then
        resolved="/home/${target_user}"
    fi
    printf '%s' "$resolved"
}

nas_load_env() {
    local pre_data_drive="${NAS_DATA_DRIVE:-}"
    local pre_data_mapper="${NAS_DATA_MAPPER:-}"
    local pre_data_mount="${NAS_DATA_MOUNT:-}"
    local pre_backup_drive="${NAS_BACKUP_DRIVE:-}"
    local pre_backup_mapper="${NAS_BACKUP_MAPPER:-}"
    local pre_backup_mount="${NAS_BACKUP_MOUNT:-}"
    local pre_samba_user="${NAS_SAMBA_USER:-}"

    local user_home
    user_home="$(nas_resolve_user_home)"
    local env_file="${NAS_DRIVES_ENV_FILE:-${user_home}/.config/nas-scripts/drives.env}"
    if [ -f "$env_file" ]; then
        # shellcheck disable=SC1090
        source "$env_file"
    fi

    [ -n "$pre_data_drive" ]   && NAS_DATA_DRIVE="$pre_data_drive"
    [ -n "$pre_data_mapper" ]  && NAS_DATA_MAPPER="$pre_data_mapper"
    [ -n "$pre_data_mount" ]   && NAS_DATA_MOUNT="$pre_data_mount"
    [ -n "$pre_backup_drive" ] && NAS_BACKUP_DRIVE="$pre_backup_drive"
    [ -n "$pre_backup_mapper" ] && NAS_BACKUP_MAPPER="$pre_backup_mapper"
    [ -n "$pre_backup_mount" ] && NAS_BACKUP_MOUNT="$pre_backup_mount"
    [ -n "$pre_samba_user" ]   && NAS_SAMBA_USER="$pre_samba_user"

    : "${NAS_DATA_MAPPER:=nasdrive}"
    : "${NAS_DATA_MOUNT:=/mnt/nasdrive}"
    : "${NAS_BACKUP_MAPPER:=backupdrive}"
    : "${NAS_BACKUP_MOUNT:=/mnt/backupdrive}"
    : "${NAS_SAMBA_USER:=nasuser}"
}

nas_finish() {
    local code="$1"
    local outcome="$2"
    local msg="$3"

    if [ "$code" -lt 20 ]; then
        echo "[OK] ${msg}"
    else
        echo "[ERROR] ${msg}" >&2
    fi
    echo "@NAS_STATUS:code=${code};outcome=${outcome};message=${msg}"

    if [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ]; then
        exit "$code"
    else
        if [ "$code" -lt 20 ]; then
            exit 0
        else
            exit "$code"
        fi
    fi
}

NAS_CACHED_LUKS_PW=""
NAS_LUKS_PW_READ=0

nas_get_luks_passphrase() {
    if [ "$NAS_LUKS_PW_READ" -eq 0 ]; then
        IFS= read -r NAS_CACHED_LUKS_PW || true
        NAS_LUKS_PW_READ=1
    fi
}

nas_require_root() {
    if [ "$(id -u)" -ne 0 ]; then
        echo "Elevating via sudo..."
        exec sudo --preserve-env=NAS_RUNNER_PROTOCOL,NAS_DATA_DRIVE,NAS_DATA_MAPPER,NAS_DATA_MOUNT,NAS_BACKUP_DRIVE,NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT,NAS_SAMBA_USER bash "$0" "$@"
    fi
}

nas_unlock_one() {
    local label="$1"
    local device="$2"
    local mapper="$3"
    local mount_dir="$4"

    if [ -z "$device" ] || [ -z "$mapper" ] || [ -z "$mount_dir" ]; then
        nas_finish 20 "ERR_ENV_MISSING" "Missing drive environment variable for ${label} (check drives.env)."
    fi

    if [ -e "/dev/mapper/${mapper}" ] && mountpoint -q "$mount_dir"; then
        return 11
    fi

    if [ ! -e "$device" ]; then
        nas_finish 21 "ERR_DEVICE_NOT_FOUND" "Block device not found for ${label}: ${device}"
    fi

    mkdir -p "$mount_dir"

    if [ ! -e "/dev/mapper/${mapper}" ]; then
        echo "Unlocking LUKS volume ${device} -> /dev/mapper/${mapper}..."
        if [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ]; then
            nas_get_luks_passphrase
            if [ -z "$NAS_CACHED_LUKS_PW" ]; then
                nas_finish 22 "ERR_LUKS_UNLOCK_FAILED" "No LUKS passphrase supplied on stdin for ${mapper}."
            fi
            if ! printf '%s' "$NAS_CACHED_LUKS_PW" | cryptsetup luksOpen --batch-mode --key-file=- "$device" "$mapper"; then
                nas_finish 22 "ERR_LUKS_UNLOCK_FAILED" "cryptsetup luksOpen failed for ${mapper} (check passphrase)."
            fi
        else
            if ! cryptsetup luksOpen "$device" "$mapper"; then
                nas_finish 22 "ERR_LUKS_UNLOCK_FAILED" "cryptsetup luksOpen failed for ${mapper}."
            fi
        fi
    fi

    if ! mountpoint -q "$mount_dir"; then
        echo "Mounting /dev/mapper/${mapper} -> ${mount_dir}..."
        if ! mount "/dev/mapper/${mapper}" "$mount_dir"; then
            nas_finish 23 "ERR_MOUNT_OR_BUSY" "Failed to mount /dev/mapper/${mapper} at ${mount_dir}."
        fi
    fi

    if ! cryptsetup status "$mapper" >/dev/null 2>&1 || ! mountpoint -q "$mount_dir"; then
        nas_finish 23 "ERR_MOUNT_OR_BUSY" "Post-unlock verification failed for ${mapper} at ${mount_dir}."
    fi

    df -h "$mount_dir" || true
    return 10
}

nas_lock_one() {
    local label="$1"
    local mapper="$2"
    local mount_dir="$3"

    if [ -z "$mapper" ] || [ -z "$mount_dir" ]; then
        nas_finish 20 "ERR_ENV_MISSING" "Missing mapper or mountpoint env var for ${label}."
    fi

    if ! mountpoint -q "$mount_dir" && [ ! -e "/dev/mapper/${mapper}" ]; then
        return 13
    fi

    sync

    if mountpoint -q "$mount_dir"; then
        echo "Unmounting ${mount_dir}..."
        if ! umount "$mount_dir" 2>/dev/null; then
            if command -v smbcontrol >/dev/null 2>&1; then
                echo "Closing idle Samba share handles before retrying unmount..."
                smbcontrol smbd close-share '*' >/dev/null 2>&1 || true
                sleep 1
            fi
            if ! umount "$mount_dir"; then
                fuser -vm "$mount_dir" 2>&1 || true
                nas_finish 23 "ERR_MOUNT_OR_BUSY" "${mount_dir} is busy (close active SMB files or shells in ${mount_dir})."
            fi
        fi
    fi

    if [ -e "/dev/mapper/${mapper}" ]; then
        echo "Closing LUKS mapper /dev/mapper/${mapper}..."
        if ! cryptsetup luksClose "$mapper"; then
            nas_finish 23 "ERR_MOUNT_OR_BUSY" "cryptsetup luksClose failed for /dev/mapper/${mapper}."
        fi
    fi

    if mountpoint -q "$mount_dir" || [ -e "/dev/mapper/${mapper}" ]; then
        nas_finish 23 "ERR_MOUNT_OR_BUSY" "Post-lock verification failed for ${mapper}."
    fi

    return 12
}

nas_rsync_subdir() {
    local subdir="$1"

    if [ -z "${NAS_DATA_MOUNT:-}" ] || [ -z "${NAS_BACKUP_MOUNT:-}" ]; then
        nas_finish 20 "ERR_ENV_MISSING" "NAS_DATA_MOUNT and NAS_BACKUP_MOUNT must be set."
    fi

    if ! mountpoint -q "$NAS_DATA_MOUNT"; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Primary NAS drive (${NAS_DATA_MOUNT}) is NOT mounted — unlock it first."
    fi

    if ! mountpoint -q "$NAS_BACKUP_MOUNT"; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Backup NAS drive (${NAS_BACKUP_MOUNT}) is NOT mounted — unlock it first."
    fi

    local src="${NAS_DATA_MOUNT%/}/${subdir}/"
    local dst="${NAS_BACKUP_MOUNT%/}/${subdir}/"

    if [ ! -d "$src" ]; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Source folder does not exist: ${src}"
    fi

    mkdir -p "$dst"
    echo "Syncing ${src} -> ${dst} ..."
    if rsync -av --delete --info=progress2 "$src" "$dst"; then
        sync
        nas_finish 14 "SYNCED" "Synced '${subdir}' (${src} -> ${dst})"
    else
        local rc=$?
        nas_finish 25 "ERR_SYNC_FAILED" "rsync failed for '${subdir}' (rsync exit ${rc})"
    fi
}
