#!/usr/bin/env bash
# Shared helper library for local Ubuntu desktop SMB mount/unmount scripts ('_' -> hidden from menu).
set -uo pipefail

desktop_finish() {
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

desktop_find_gvfs_dir() {
    local host="$1"
    local share="$2"
    local _smb_user="$3"
    local uid
    uid="$(id -u)"
    local base="/run/user/${uid}/gvfs"
    [ -d "$base" ] || return 1

    # Enumerate via readdir globbing (never direct [ -d "$base/smb-share:..." ], which triggers gvfsd-fuse lookup!)
    local nullglob_was_set=0
    shopt -q nullglob && nullglob_was_set=1
    shopt -s nullglob
    local entries=( "${base}"/smb-share:* )
    [ "$nullglob_was_set" -eq 0 ] && shopt -u nullglob

    local cand bname
    for cand in "${entries[@]}"; do
        bname="$(basename "$cand"),"
        if [[ "$bname" == *"server=${host},"* && "$bname" == *"share=${share},"* ]]; then
            if ls "$cand" >/dev/null 2>&1; then
                printf '%s' "$cand"
                return 0
            fi
        fi
    done
    return 1
}

desktop_mount_share() {
    local share="$1"
    local mode="${2:-gio}"
    local host="${NAS_SMB_HOST:-nas.localdomain}"
    local smb_user="${SMB_USER:-${NAS_SAMBA_USER:-nasuser}}"
    local link_root="${NAS_LOCAL_SYMLINK_ROOT:-${HOME}/nas}"
    local link_path="${link_root}/${share}"

    # Optional kernel CIFS mode (--cifs) for /mnt/<share>
    if [ "$mode" = "--cifs" ] || [ "${NAS_DESKTOP_MOUNT_MODE:-gio}" = "cifs" ]; then
        local cifs_mnt="/mnt/${share}"
        local creds="${NAS_SMB_CREDS:-${HOME}/.smbcreds}"
        if ! command -v mount.cifs >/dev/null 2>&1 && [ ! -x /sbin/mount.cifs ] && [ ! -x /usr/sbin/mount.cifs ]; then
            desktop_finish 21 "ERR_DEVICE_NOT_FOUND" "cifs-utils is not installed on this PC (run: sudo apt install -y cifs-utils, or use default rootless gio mount)."
        fi
        if [ ! -f "$creds" ]; then
            desktop_finish 20 "ERR_ENV_MISSING" "Missing ${creds} (create with username=${smb_user} and chmod 600)."
        fi
        if mountpoint -q "$cifs_mnt" 2>/dev/null; then
            desktop_finish 11 "ALREADY_UNLOCKED" "//${host}/${share} is already mounted at ${cifs_mnt}"
        fi
        sudo mkdir -p "$cifs_mnt"
        if sudo mount -t cifs "//${host}/${share}" "$cifs_mnt" \
            -o "credentials=${creds},uid=$(id -u),gid=$(id -g),vers=3.1.1,file_mode=0770,dir_mode=0770"; then
            desktop_finish 10 "UNLOCKED" "Mounted //${host}/${share} at ${cifs_mnt} (CIFS SMB 3.1.1)"
        else
            desktop_finish 23 "ERR_MOUNT_OR_BUSY" "Failed to mount //${host}/${share} at ${cifs_mnt} (ensure Primary NAS Drive is unlocked first)."
        fi
    fi

    # Default rootless Ubuntu Desktop GVFS/FUSE mount (zero sudo, zero .smbcreds file!)
    if ! command -v gio >/dev/null 2>&1; then
        desktop_finish 21 "ERR_DEVICE_NOT_FOUND" "'gio' (gvfs-backends) is not installed on this desktop."
    fi

    local existing_dir=""
    if existing_dir="$(desktop_find_gvfs_dir "$host" "$share" "$smb_user")"; then
        mkdir -p "$link_root"
        ln -sfn "$existing_dir" "$link_path"
        desktop_finish 11 "ALREADY_UNLOCKED" "//${host}/${share} is already mounted on this PC at ${link_path}"
    fi

    local uri="smb://${smb_user}@${host}/${share}"
    echo "Mounting ${uri} on this desktop..."

    local gio_out=""
    local gio_rc=0
    if [ "${NAS_RUNNER_PROTOCOL:-0}" = "1" ]; then
        local smb_pw=""
        IFS= read -r smb_pw || true
        if [ -n "$smb_pw" ]; then
            gio_out="$(printf 'WORKGROUP\n%s\n' "$smb_pw" | gio mount "$uri" 2>&1)" || gio_rc=$?
        else
            gio_out="$(gio mount "$uri" 2>&1)" || gio_rc=$?
        fi
    else
        gio mount "$uri" || gio_rc=$?
    fi

    local mounted_dir=""
    if mounted_dir="$(desktop_find_gvfs_dir "$host" "$share" "$smb_user")"; then
        mkdir -p "$link_root"
        ln -sfn "$mounted_dir" "$link_path"
        echo "Symlinked ${link_path} -> ${mounted_dir}"
        ls -la "$mounted_dir" | head -n 12 || true
        desktop_finish 10 "UNLOCKED" "Mounted //${host}/${share} on this PC at ${link_path}"
    fi

    if printf '%s' "$gio_out" | grep -qiE "No such file or directory|BAD_NETWORK_NAME|does not exist"; then
        desktop_finish 24 "ERR_PREREQ_NOT_MOUNTED" "Primary NAS drive (/mnt/nasdrive) is locked on ${host} — unlock Primary NAS Drive first!"
    fi
    if [ -n "$gio_out" ]; then
        echo "$gio_out" >&2
    fi
    desktop_finish 23 "ERR_MOUNT_OR_BUSY" "Could not mount ${uri} (exit ${gio_rc}). Verify NAS is online and Primary NAS Drive is unlocked."
}

desktop_unmount_one() {
    local share="$1"
    local host="${NAS_SMB_HOST:-nas.localdomain}"
    local smb_user="${SMB_USER:-${NAS_SAMBA_USER:-nasuser}}"
    local link_root="${NAS_LOCAL_SYMLINK_ROOT:-${HOME}/nas}"
    local link_path="${link_root}/${share}"
    local did_unmount=0

    local existing_dir=""
    if existing_dir="$(desktop_find_gvfs_dir "$host" "$share" "$smb_user")"; then
        echo "Unmounting ${existing_dir}..."
        if gio mount -u "$existing_dir" 2>/dev/null || gio mount -u "smb://${smb_user}@${host}/${share}" 2>/dev/null; then
            did_unmount=1
        else
            return 23
        fi
    fi

    if [ -L "$link_path" ]; then
        rm -f "$link_path"
    fi

    if [ "$did_unmount" -eq 1 ]; then
        return 12
    fi
    return 13
}
