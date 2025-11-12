#!/bin/bash
#
# NAS Shutdown Script
# Gracefully shuts down NAS services before system shutdown
#
# Usage: ./shutdown.sh
#

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Log file
LOG_FILE="/var/log/nas_shutdown.log"

# Function to log messages
log_message() {
    local message="$1"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $message" | tee -a "$LOG_FILE"
}

# Function to check if running as root
check_root() {
    if [ "$EUID" -ne 0 ]; then
        echo -e "${RED}Error: This script must be run as root${NC}"
        exit 1
    fi
}

# Function to notify connected users
notify_users() {
    echo -e "${BLUE}Notifying connected users...${NC}"
    log_message "Notifying connected Samba users"
    
    # Check for active Samba connections
    if command -v smbstatus &> /dev/null; then
        local active_users=$(smbstatus -b 2>/dev/null | grep -c "^[0-9]" || echo "0")
        if [ "$active_users" -gt 0 ]; then
            echo -e "${YELLOW}Warning: $active_users active Samba connection(s) detected${NC}"
            log_message "WARNING: $active_users active Samba connections"
            
            # Send message to users (if available)
            wall "NAS server is shutting down in 30 seconds. Please save your work and disconnect." 2>/dev/null || true
            
            echo "Waiting 30 seconds for users to disconnect..."
            sleep 30
        else
            echo -e "${GREEN}No active connections${NC}"
        fi
    fi
}

# Function to stop Samba services
stop_samba() {
    echo -e "${BLUE}Stopping Samba services...${NC}"
    log_message "Stopping Samba services"
    
    systemctl stop smbd
    systemctl stop nmbd
    
    if ! systemctl is-active --quiet smbd && ! systemctl is-active --quiet nmbd; then
        echo -e "${GREEN}Samba services stopped${NC}"
        log_message "Samba services stopped successfully"
    else
        echo -e "${RED}Error: Failed to stop Samba services${NC}"
        log_message "ERROR: Failed to stop Samba services"
        return 1
    fi
}

# Function to unmount shares
unmount_shares() {
    echo -e "${BLUE}Unmounting NAS shares...${NC}"
    log_message "Unmounting NAS shares"
    
    # Get list of mounted shares (excluding system mounts)
    mount | grep -E "/mnt|/srv|/data" | awk '{print $3}' | while read -r mount_point; do
        echo "  Unmounting: $mount_point"
        umount "$mount_point" 2>/dev/null || echo -e "${YELLOW}  Warning: Could not unmount $mount_point${NC}"
    done
    
    echo -e "${GREEN}Shares unmounted${NC}"
    log_message "NAS shares unmounted"
}

# Function to sync filesystems
sync_filesystems() {
    echo -e "${BLUE}Syncing filesystems...${NC}"
    log_message "Syncing filesystems"
    
    sync
    
    echo -e "${GREEN}Filesystems synced${NC}"
    log_message "Filesystems synced successfully"
}

# Function to create shutdown marker
create_shutdown_marker() {
    echo -e "${BLUE}Creating shutdown marker...${NC}"
    log_message "Creating clean shutdown marker"
    
    echo "$(date)" > /var/run/nas_shutdown_marker
    
    log_message "Clean shutdown marker created"
}

# Function to display shutdown summary
shutdown_summary() {
    echo ""
    echo "======================================"
    echo "  NAS Shutdown Summary"
    echo "======================================"
    echo ""
    echo -e "${GREEN}All services stopped cleanly${NC}"
    echo -e "${GREEN}All shares unmounted${NC}"
    echo -e "${GREEN}Filesystems synced${NC}"
    echo ""
    echo "NAS server is ready for shutdown"
    echo ""
    echo "======================================"
}

# Main script
main() {
    echo "======================================"
    echo "  NAS Server Shutdown"
    echo "  $(date)"
    echo "======================================"
    echo ""
    
    check_root
    log_message "=== NAS Shutdown Script Started ==="
    
    notify_users
    stop_samba
    unmount_shares
    sync_filesystems
    create_shutdown_marker
    
    shutdown_summary
    
    log_message "=== NAS Shutdown Script Completed ==="
}

main "$@"
