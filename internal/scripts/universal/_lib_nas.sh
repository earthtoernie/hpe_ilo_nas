#!/usr/bin/env bash
# Shared helper library for filename-convention NAS scripts (starts with '_' -> hidden from menu).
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
    local pre_sn1="${HDD_SN1:-${NAS_DATA_DRIVE:-}}"
    local pre_map1="${HDD_MAPPER1:-${NAS_DATA_MAPPER:-}}"
    local pre_mnt1="${HDD_MOUNT1:-${NAS_DATA_MOUNT:-}}"
    local pre_sn2="${HDD_SN2:-${NAS_BACKUP_DRIVE:-}}"
    local pre_map2="${HDD_MAPPER2:-${NAS_BACKUP_MAPPER:-}}"
    local pre_mnt2="${HDD_MOUNT2:-${NAS_BACKUP_MOUNT:-}}"
    local pre_smb="${SMB_USER:-${NAS_SAMBA_USER:-}}"

    local user_home
    user_home="$(nas_resolve_user_home)"
    local env_file="${NAS_DRIVES_ENV_FILE:-${user_home}/.config/nas-scripts/drives.env}"
    if [ -f "$env_file" ]; then
        # shellcheck disable=SC1090
        source "$env_file"
    fi

    [ -n "$pre_sn1" ]  && NAS_DATA_DRIVE="$pre_sn1"
    [ -n "$pre_map1" ] && NAS_DATA_MAPPER="$pre_map1"
    [ -n "$pre_mnt1" ] && NAS_DATA_MOUNT="$pre_mnt1"
    [ -n "$pre_sn2" ]  && NAS_BACKUP_DRIVE="$pre_sn2"
    [ -n "$pre_map2" ] && NAS_BACKUP_MAPPER="$pre_map2"
    [ -n "$pre_mnt2" ] && NAS_BACKUP_MOUNT="$pre_mnt2"
    [ -n "$pre_smb" ]  && NAS_SAMBA_USER="$pre_smb"

    : "${NAS_DATA_MAPPER:=nasdrive}"
    : "${NAS_DATA_MOUNT:=/mnt/nasdrive}"
    : "${NAS_BACKUP_MAPPER:=backupdrive}"
    : "${NAS_BACKUP_MOUNT:=/mnt/backupdrive}"
    : "${NAS_SAMBA_USER:=nasuser}"

    # Export canonical & short filename-token aliases together
    export NAS_DATA_DRIVE="${NAS_DATA_DRIVE:-}"
    export HDD_SN1="${NAS_DATA_DRIVE}"
    export NAS_DATA_MAPPER HDD_MAPPER1="${NAS_DATA_MAPPER}"
    export NAS_DATA_MOUNT HDD_MOUNT1="${NAS_DATA_MOUNT}"

    export NAS_BACKUP_DRIVE="${NAS_BACKUP_DRIVE:-}"
    export HDD_SN2="${NAS_BACKUP_DRIVE}"
    export NAS_BACKUP_MAPPER HDD_MAPPER2="${NAS_BACKUP_MAPPER}"
    export NAS_BACKUP_MOUNT HDD_MOUNT2="${NAS_BACKUP_MOUNT}"

    export NAS_SAMBA_USER SMB_USER="${NAS_SAMBA_USER}"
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

NAS_KEY_1=""
NAS_KEY_2=""
NAS_KEYS_LOADED=0

# Reads piped LUKS keys from stdin in the exact left-to-right order that 'hddkey1' / 'hddkey2'
# appear in the calling script's filename (e.g. isadmin_hddkey1_hddsn1_hddsn2_hddkey2__...).
nas_load_luks_keys_from_filename() {
    local script_base="$1"
    if [ "$NAS_KEYS_LOADED" -eq 1 ] || [ "${NAS_RUNNER_PROTOCOL:-0}" != "1" ]; then
        return 0
    fi
    NAS_KEYS_LOADED=1

    local prefix="${script_base%%__*}"
    prefix="${prefix%.sh}"
    local IFS='_'
    local last_read=""
    for tok in $prefix; do
        case "$tok" in
            hddkey1)
                IFS= read -r NAS_KEY_1 || true
                [ -n "$NAS_KEY_1" ] && last_read="$NAS_KEY_1"
                ;;
            hddkey2)
                IFS= read -r NAS_KEY_2 || true
                [ -z "$NAS_KEY_2" ] && NAS_KEY_2="$last_read"
                [ -n "$NAS_KEY_2" ] && last_read="$NAS_KEY_2"
                ;;
        esac
    done
    if [ -z "$NAS_KEY_1" ] && [ -z "$NAS_KEY_2" ]; then
        IFS= read -r NAS_KEY_1 || true
        NAS_KEY_2="$NAS_KEY_1"
    fi
    [ -z "$NAS_KEY_1" ] && NAS_KEY_1="$NAS_KEY_2"
    [ -z "$NAS_KEY_2" ] && NAS_KEY_2="$NAS_KEY_1"
}

nas_require_root() {
    if [ "$(id -u)" -ne 0 ]; then
        echo "Elevating via sudo..."
        exec sudo --preserve-env=NAS_RUNNER_PROTOCOL,NAS_DATA_DRIVE,NAS_DATA_MAPPER,NAS_DATA_MOUNT,NAS_BACKUP_DRIVE,NAS_BACKUP_MAPPER,NAS_BACKUP_MOUNT,NAS_SAMBA_USER,HDD_SN1,HDD_MAPPER1,HDD_MOUNT1,HDD_SN2,HDD_MAPPER2,HDD_MOUNT2,SMB_USER bash "$0" "$@"
    fi
}

nas_unlock_slot() {
    local slot="$1"
    local caller_file="$2"
    local label device mapper mount_dir key_val

    nas_load_luks_keys_from_filename "$caller_file"

    if [ "$slot" = "1" ]; then
        label="Primary NAS Drive (hddsn1)"
        device="${HDD_SN1:-}"
        mapper="${HDD_MAPPER1}"
        mount_dir="${HDD_MOUNT1}"
        key_val="${NAS_KEY_1}"
    else
        label="Backup NAS Drive (hddsn2)"
        device="${HDD_SN2:-}"
        mapper="${HDD_MAPPER2}"
        mount_dir="${HDD_MOUNT2}"
        key_val="${NAS_KEY_2}"
    fi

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
            if [ -z "$key_val" ]; then
                nas_finish 22 "ERR_LUKS_UNLOCK_FAILED" "No LUKS passphrase supplied on stdin for ${mapper}."
            fi
            if ! printf '%s' "$key_val" | cryptsetup luksOpen --batch-mode --key-file=- "$device" "$mapper"; then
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

nas_lock_slot() {
    local slot="$1"
    local label mapper mount_dir

    if [ "$slot" = "1" ]; then
        label="Primary NAS Drive (hddsn1)"
        mapper="${HDD_MAPPER1}"
        mount_dir="${HDD_MOUNT1}"
    else
        label="Backup NAS Drive (hddsn2)"
        mapper="${HDD_MAPPER2}"
        mount_dir="${HDD_MOUNT2}"
    fi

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
                for sh in stuff ubuntu_stuff windows_backup more_stuff; do
                    smbcontrol smbd close-share "$sh" >/dev/null 2>&1 || true
                done
                sleep 1
            fi
            if ! umount "$mount_dir"; then
                fuser -vm "$mount_dir" 2>&1 || true
                nas_finish 23 "ERR_MOUNT_OR_BUSY" "${mount_dir} is busy (unmount desktop SMB shares or close open files first)."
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

    if [ -z "${HDD_MOUNT1:-}" ] || [ -z "${HDD_MOUNT2:-}" ]; then
        nas_finish 20 "ERR_ENV_MISSING" "HDD_MOUNT1 and HDD_MOUNT2 must be set."
    fi

    if ! mountpoint -q "$HDD_MOUNT1"; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Primary NAS drive (${HDD_MOUNT1}) is NOT mounted — unlock it first."
    fi

    if ! mountpoint -q "$HDD_MOUNT2"; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Backup NAS drive (${HDD_MOUNT2}) is NOT mounted — unlock it first."
    fi

    local src="${HDD_MOUNT1%/}/${subdir}/"
    local dst="${HDD_MOUNT2%/}/${subdir}/"

    if [ ! -d "$src" ]; then
        nas_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Source folder does not exist: ${src}"
    fi

    mkdir -p "$dst"
    echo "Syncing ${src} -> ${dst} ..."
    local rsync_opts=(-av --delete --human-readable)
    if [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ]; then
        rsync_opts+=(--stats)
    else
        rsync_opts+=(--info=progress2)
    fi
    if rsync "${rsync_opts[@]}" "$src" "$dst"; then
        sync
        nas_finish 14 "SYNCED" "Synced '${subdir}' (${src} -> ${dst})"
    else
        local rc=$?
        nas_finish 25 "ERR_SYNC_FAILED" "rsync failed for '${subdir}' (rsync exit ${rc})"
    fi
}
