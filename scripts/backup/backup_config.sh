#!/bin/bash
#
# Configuration Backup Script
# Backs up important system and Samba configuration files
#
# Usage: ./backup_config.sh [backup_directory]
#

set -e

# Default backup directory
BACKUP_DIR="${1:-/backup/config}"
TIMESTAMP=$(date +%Y%m%d_%H%M%S)
BACKUP_NAME="nas_config_${TIMESTAMP}"
BACKUP_PATH="${BACKUP_DIR}/${BACKUP_NAME}"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration files to backup
CONFIG_FILES=(
    "/etc/samba/smb.conf"
    "/etc/fstab"
    "/etc/network/interfaces"
    "/etc/netplan"
    "/etc/hosts"
    "/etc/hostname"
    "/etc/ssh/sshd_config"
    "/etc/cron.d"
    "/etc/crontab"
)

# Function to check if running as root
check_root() {
    if [ "$EUID" -ne 0 ]; then
        echo -e "${YELLOW}Warning: Running without root privileges${NC}"
        echo "Some configuration files may not be accessible"
    fi
}

# Function to create backup directory
create_backup_dir() {
    if [ ! -d "$BACKUP_DIR" ]; then
        echo -e "${BLUE}Creating backup directory: $BACKUP_DIR${NC}"
        mkdir -p "$BACKUP_DIR"
    fi
    
    mkdir -p "$BACKUP_PATH"
}

# Function to backup configuration files
backup_configs() {
    echo -e "${BLUE}Backing up configuration files...${NC}"
    
    for config in "${CONFIG_FILES[@]}"; do
        if [ -e "$config" ]; then
            # Create directory structure in backup
            config_dir=$(dirname "$config")
            mkdir -p "${BACKUP_PATH}${config_dir}"
            
            # Copy file or directory
            if [ -d "$config" ]; then
                cp -r "$config" "${BACKUP_PATH}${config_dir}/" 2>/dev/null || echo -e "${YELLOW}Warning: Could not backup $config${NC}"
            else
                cp "$config" "${BACKUP_PATH}${config}" 2>/dev/null || echo -e "${YELLOW}Warning: Could not backup $config${NC}"
            fi
            
            echo "  ✓ Backed up: $config"
        else
            echo -e "${YELLOW}  - Skipped (not found): $config${NC}"
        fi
    done
}

# Function to backup Samba user database
backup_samba_users() {
    echo -e "${BLUE}Backing up Samba user database...${NC}"
    
    if [ -f "/var/lib/samba/private/passdb.tdb" ]; then
        mkdir -p "${BACKUP_PATH}/var/lib/samba/private"
        cp /var/lib/samba/private/passdb.tdb "${BACKUP_PATH}/var/lib/samba/private/" 2>/dev/null || echo -e "${YELLOW}Warning: Could not backup Samba user database${NC}"
        echo "  ✓ Backed up: Samba user database"
    else
        echo -e "${YELLOW}  - Samba user database not found${NC}"
    fi
}

# Function to save package list
save_package_list() {
    echo -e "${BLUE}Saving installed package list...${NC}"
    
    dpkg -l > "${BACKUP_PATH}/installed_packages.txt" 2>/dev/null || echo -e "${YELLOW}Warning: Could not save package list${NC}"
    echo "  ✓ Saved: Package list"
}

# Function to save system information
save_system_info() {
    echo -e "${BLUE}Saving system information...${NC}"
    
    {
        echo "=== System Information ==="
        echo "Hostname: $(hostname)"
        echo "Date: $(date)"
        echo "Kernel: $(uname -r)"
        echo "Distribution: $(lsb_release -d 2>/dev/null | cut -f2 || cat /etc/os-release | grep PRETTY_NAME | cut -d'"' -f2)"
        echo ""
        echo "=== Network Configuration ==="
        ip addr show
        echo ""
        echo "=== Disk Configuration ==="
        lsblk
        echo ""
        echo "=== Mount Points ==="
        mount
    } > "${BACKUP_PATH}/system_info.txt"
    
    echo "  ✓ Saved: System information"
}

# Function to create archive
create_archive() {
    echo -e "${BLUE}Creating compressed archive...${NC}"
    
    cd "$BACKUP_DIR"
    tar -czf "${BACKUP_NAME}.tar.gz" "$BACKUP_NAME" 2>/dev/null
    
    if [ $? -eq 0 ]; then
        rm -rf "$BACKUP_NAME"
        echo -e "${GREEN}  ✓ Archive created: ${BACKUP_NAME}.tar.gz${NC}"
        
        # Show archive size
        archive_size=$(du -h "${BACKUP_NAME}.tar.gz" | cut -f1)
        echo "  Archive size: $archive_size"
    else
        echo -e "${RED}Error: Failed to create archive${NC}"
        exit 1
    fi
}

# Function to cleanup old backups
cleanup_old_backups() {
    local keep_count=${BACKUP_KEEP:-7}
    
    echo -e "${BLUE}Cleaning up old backups (keeping last $keep_count)...${NC}"
    
    cd "$BACKUP_DIR"
    ls -t nas_config_*.tar.gz 2>/dev/null | tail -n +$((keep_count + 1)) | while read -r old_backup; do
        rm -f "$old_backup"
        echo "  ✓ Removed: $old_backup"
    done
}

# Main script
main() {
    echo "======================================"
    echo "  NAS Configuration Backup"
    echo "  $(date)"
    echo "======================================"
    echo ""
    
    check_root
    create_backup_dir
    
    backup_configs
    backup_samba_users
    save_package_list
    save_system_info
    
    create_archive
    cleanup_old_backups
    
    echo ""
    echo -e "${GREEN}Backup completed successfully!${NC}"
    echo "Backup location: ${BACKUP_DIR}/${BACKUP_NAME}.tar.gz"
}

main "$@"
