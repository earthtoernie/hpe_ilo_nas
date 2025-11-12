#!/bin/bash
#
# Disk Usage Monitor Script
# Monitors disk usage and sends alerts if thresholds are exceeded
#
# Usage: ./disk_usage.sh [threshold_percentage]
#

# Default warning threshold (percentage)
THRESHOLD="${1:-85}"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Log file
LOG_FILE="/var/log/nas_disk_usage.log"

# Function to log messages
log_message() {
    local message="$1"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $message" | tee -a "$LOG_FILE"
}

# Function to check disk usage
check_disk_usage() {
    echo -e "${BLUE}=== Disk Usage Report ===${NC}"
    echo "Threshold: ${THRESHOLD}%"
    echo ""
    
    local alert=0
    
    # Get disk usage for all mounted filesystems
    df -h | grep -vE '^Filesystem|tmpfs|cdrom|loop' | while read -r line; do
        filesystem=$(echo "$line" | awk '{print $1}')
        size=$(echo "$line" | awk '{print $2}')
        used=$(echo "$line" | awk '{print $3}')
        avail=$(echo "$line" | awk '{print $4}')
        use_pct=$(echo "$line" | awk '{print $5}' | sed 's/%//')
        mount=$(echo "$line" | awk '{print $6}')
        
        if [ "$use_pct" -ge "$THRESHOLD" ]; then
            echo -e "${RED}WARNING: $mount is at ${use_pct}% capacity${NC}"
            echo "  Filesystem: $filesystem"
            echo "  Size: $size, Used: $used, Available: $avail"
            log_message "WARNING: $mount ($filesystem) at ${use_pct}% capacity"
            alert=1
        elif [ "$use_pct" -ge $((THRESHOLD - 10)) ]; then
            echo -e "${YELLOW}CAUTION: $mount is at ${use_pct}% capacity${NC}"
            echo "  Filesystem: $filesystem"
            echo "  Size: $size, Used: $used, Available: $avail"
        else
            echo -e "${GREEN}OK: $mount is at ${use_pct}% capacity${NC}"
            echo "  Filesystem: $filesystem"
            echo "  Size: $size, Used: $used, Available: $avail"
        fi
        echo ""
    done
    
    # Show top disk space consumers
    echo -e "${BLUE}=== Top Disk Space Consumers ===${NC}"
    echo ""
    
    # Check common NAS directories
    for dir in /home /srv /mnt /data; do
        if [ -d "$dir" ]; then
            echo -e "${BLUE}Top 5 directories in $dir:${NC}"
            du -h "$dir" --max-depth=1 2>/dev/null | sort -rh | head -6 | tail -5 || echo "  Cannot access $dir"
            echo ""
        fi
    done
}

# Function to check inode usage
check_inode_usage() {
    echo -e "${BLUE}=== Inode Usage Report ===${NC}"
    echo ""
    
    df -i | grep -vE '^Filesystem|tmpfs|cdrom|loop' | while read -r line; do
        filesystem=$(echo "$line" | awk '{print $1}')
        inodes=$(echo "$line" | awk '{print $2}')
        iused=$(echo "$line" | awk '{print $3}')
        ifree=$(echo "$line" | awk '{print $4}')
        iuse_pct=$(echo "$line" | awk '{print $5}' | sed 's/%//')
        mount=$(echo "$line" | awk '{print $6}')
        
        if [ "$iuse_pct" -ge "$THRESHOLD" ]; then
            echo -e "${RED}WARNING: $mount inodes at ${iuse_pct}% capacity${NC}"
            log_message "WARNING: $mount inodes at ${iuse_pct}% capacity"
        elif [ "$iuse_pct" -ge $((THRESHOLD - 10)) ]; then
            echo -e "${YELLOW}CAUTION: $mount inodes at ${iuse_pct}% capacity${NC}"
        else
            echo -e "${GREEN}OK: $mount inodes at ${iuse_pct}% capacity${NC}"
        fi
    done
}

# Main script
main() {
    echo "Disk Usage Monitor - $(date)"
    echo ""
    
    check_disk_usage
    echo ""
    check_inode_usage
}

main "$@"
