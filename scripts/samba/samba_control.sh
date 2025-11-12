#!/bin/bash
#
# Samba Service Control Script
# Manages Samba service on the NAS server
#
# Usage: ./samba_control.sh [start|stop|restart|status|reload]
#

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Function to print usage
usage() {
    echo "Usage: $0 [start|stop|restart|status|reload]"
    echo ""
    echo "Controls Samba service on the NAS server"
    echo ""
    echo "Commands:"
    echo "  start   - Start Samba services"
    echo "  stop    - Stop Samba services"
    echo "  restart - Restart Samba services"
    echo "  status  - Check Samba service status"
    echo "  reload  - Reload Samba configuration"
    exit 1
}

# Function to check if running as root
check_root() {
    if [ "$EUID" -ne 0 ]; then
        echo -e "${RED}Error: This script must be run as root${NC}"
        exit 1
    fi
}

# Function to start Samba
start_samba() {
    echo -e "${BLUE}Starting Samba services...${NC}"
    systemctl start smbd
    systemctl start nmbd
    
    if systemctl is-active --quiet smbd && systemctl is-active --quiet nmbd; then
        echo -e "${GREEN}Success: Samba services started${NC}"
    else
        echo -e "${RED}Error: Failed to start Samba services${NC}"
        exit 1
    fi
}

# Function to stop Samba
stop_samba() {
    echo -e "${BLUE}Stopping Samba services...${NC}"
    systemctl stop smbd
    systemctl stop nmbd
    
    if ! systemctl is-active --quiet smbd && ! systemctl is-active --quiet nmbd; then
        echo -e "${GREEN}Success: Samba services stopped${NC}"
    else
        echo -e "${RED}Error: Failed to stop Samba services${NC}"
        exit 1
    fi
}

# Function to restart Samba
restart_samba() {
    echo -e "${BLUE}Restarting Samba services...${NC}"
    systemctl restart smbd
    systemctl restart nmbd
    
    if systemctl is-active --quiet smbd && systemctl is-active --quiet nmbd; then
        echo -e "${GREEN}Success: Samba services restarted${NC}"
    else
        echo -e "${RED}Error: Failed to restart Samba services${NC}"
        exit 1
    fi
}

# Function to check Samba status
status_samba() {
    echo -e "${BLUE}=== Samba Service Status ===${NC}"
    echo ""
    echo -e "${BLUE}SMBD Status:${NC}"
    systemctl status smbd --no-pager || true
    echo ""
    echo -e "${BLUE}NMBD Status:${NC}"
    systemctl status nmbd --no-pager || true
    echo ""
    
    # Show active connections
    echo -e "${BLUE}Active Samba Connections:${NC}"
    smbstatus --brief 2>/dev/null || echo "No active connections"
}

# Function to reload Samba configuration
reload_samba() {
    echo -e "${BLUE}Reloading Samba configuration...${NC}"
    
    # Test configuration first
    testparm -s >/dev/null 2>&1
    if [ $? -ne 0 ]; then
        echo -e "${RED}Error: Samba configuration has errors${NC}"
        echo "Run 'testparm' to see details"
        exit 1
    fi
    
    systemctl reload smbd
    echo -e "${GREEN}Success: Samba configuration reloaded${NC}"
}

# Main script
main() {
    if [ $# -ne 1 ]; then
        usage
    fi

    check_root

    local command=$1

    case $command in
        start)
            start_samba
            ;;
        stop)
            stop_samba
            ;;
        restart)
            restart_samba
            ;;
        status)
            status_samba
            ;;
        reload)
            reload_samba
            ;;
        *)
            usage
            ;;
    esac
}

main "$@"
