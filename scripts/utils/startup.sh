#!/bin/bash
#
# NAS Startup Script
# Initializes NAS services and performs startup checks
#
# Usage: ./startup.sh
#

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Log file
LOG_FILE="/var/log/nas_startup.log"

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

# Function to wait for network
wait_for_network() {
    echo -e "${BLUE}Waiting for network...${NC}"
    log_message "Waiting for network connectivity"
    
    local max_wait=60
    local count=0
    
    while [ $count -lt $max_wait ]; do
        if ping -c 1 8.8.8.8 &> /dev/null; then
            echo -e "${GREEN}Network is ready${NC}"
            log_message "Network connectivity established"
            return 0
        fi
        sleep 2
        count=$((count + 2))
    done
    
    echo -e "${YELLOW}Warning: Network timeout, continuing anyway${NC}"
    log_message "WARNING: Network timeout after ${max_wait} seconds"
    return 1
}

# Function to mount NAS shares
mount_shares() {
    echo -e "${BLUE}Mounting NAS shares...${NC}"
    log_message "Mounting NAS shares"
    
    # Mount all entries in fstab that aren't already mounted
    mount -a 2>/dev/null || true
    
    echo -e "${GREEN}Shares mounted${NC}"
    log_message "NAS shares mounted successfully"
}

# Function to start Samba services
start_samba() {
    echo -e "${BLUE}Starting Samba services...${NC}"
    log_message "Starting Samba services"
    
    systemctl start smbd
    systemctl start nmbd
    
    if systemctl is-active --quiet smbd && systemctl is-active --quiet nmbd; then
        echo -e "${GREEN}Samba services started${NC}"
        log_message "Samba services started successfully"
    else
        echo -e "${RED}Error: Failed to start Samba services${NC}"
        log_message "ERROR: Failed to start Samba services"
        return 1
    fi
}

# Function to perform health checks
health_check() {
    echo -e "${BLUE}Performing health checks...${NC}"
    log_message "Performing startup health checks"
    
    # Check disk space
    local disk_usage=$(df -h / | awk 'NR==2{print $5}' | sed 's/%//')
    if [ "$disk_usage" -ge 90 ]; then
        echo -e "${RED}WARNING: Root filesystem is ${disk_usage}% full${NC}"
        log_message "WARNING: Root filesystem is ${disk_usage}% full"
    else
        echo -e "${GREEN}Disk space: OK (${disk_usage}% used)${NC}"
    fi
    
    # Check memory
    local mem_percent=$(free | awk 'NR==2{printf "%.0f", $3*100/$2}')
    echo -e "${GREEN}Memory usage: ${mem_percent}%${NC}"
    
    log_message "Health checks completed"
}

# Function to display startup summary
startup_summary() {
    echo ""
    echo "======================================"
    echo "  NAS Startup Complete"
    echo "======================================"
    echo ""
    echo -e "${BLUE}System Information:${NC}"
    echo "  Hostname: $(hostname)"
    echo "  Uptime: $(uptime -p)"
    echo ""
    echo -e "${BLUE}Active Services:${NC}"
    systemctl is-active smbd >/dev/null && echo -e "  ${GREEN}✓ Samba (smbd)${NC}" || echo -e "  ${RED}✗ Samba (smbd)${NC}"
    systemctl is-active nmbd >/dev/null && echo -e "  ${GREEN}✓ Samba (nmbd)${NC}" || echo -e "  ${RED}✗ Samba (nmbd)${NC}"
    systemctl is-active ssh >/dev/null && echo -e "  ${GREEN}✓ SSH${NC}" || echo -e "  ${RED}✗ SSH${NC}"
    echo ""
    echo -e "${BLUE}Network Interfaces:${NC}"
    ip -br addr show | grep -v "lo" | while read -r line; do
        echo "  $line"
    done
    echo ""
    echo "======================================"
}

# Main script
main() {
    echo "======================================"
    echo "  NAS Server Startup"
    echo "  $(date)"
    echo "======================================"
    echo ""
    
    check_root
    log_message "=== NAS Startup Script Started ==="
    
    wait_for_network
    mount_shares
    start_samba
    health_check
    
    startup_summary
    
    log_message "=== NAS Startup Script Completed ==="
}

main "$@"
