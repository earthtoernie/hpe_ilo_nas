#!/bin/bash
#
# HPE iLO Power Control Script
# Controls server power state via iLO interface
#
# Usage: ./ilo_power_control.sh [on|off|reset|status]
#

set -e

# Source configuration file if it exists
CONFIG_FILE="${CONFIG_FILE:-$(dirname "$0")/../../config/ilo.conf}"
if [ -f "$CONFIG_FILE" ]; then
    source "$CONFIG_FILE"
fi

# Default iLO settings (override in config file)
ILO_HOST="${ILO_HOST:-192.168.1.100}"
ILO_USER="${ILO_USER:-Administrator}"
ILO_PASS="${ILO_PASS}"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

# Function to print usage
usage() {
    echo "Usage: $0 [on|off|reset|status]"
    echo ""
    echo "Controls HPE server power via iLO interface"
    echo ""
    echo "Commands:"
    echo "  on      - Power on the server"
    echo "  off     - Power off the server (graceful)"
    echo "  reset   - Reset the server"
    echo "  status  - Check current power status"
    echo ""
    echo "Environment variables:"
    echo "  ILO_HOST - iLO IP address (default: 192.168.1.100)"
    echo "  ILO_USER - iLO username (default: Administrator)"
    echo "  ILO_PASS - iLO password (required)"
    exit 1
}

# Function to check dependencies
check_dependencies() {
    if ! command -v curl &> /dev/null; then
        echo -e "${RED}Error: curl is not installed${NC}"
        exit 1
    fi
}

# Function to execute iLO command via REST API
ilo_command() {
    local action=$1
    local endpoint=""
    local data=""

    case $action in
        on)
            endpoint="/redfish/v1/Systems/1/Actions/ComputerSystem.Reset"
            data='{"ResetType": "On"}'
            ;;
        off)
            endpoint="/redfish/v1/Systems/1/Actions/ComputerSystem.Reset"
            data='{"ResetType": "GracefulShutdown"}'
            ;;
        reset)
            endpoint="/redfish/v1/Systems/1/Actions/ComputerSystem.Reset"
            data='{"ResetType": "ForceRestart"}'
            ;;
        status)
            endpoint="/redfish/v1/Systems/1"
            ;;
        *)
            echo -e "${RED}Error: Unknown action '$action'${NC}"
            exit 1
            ;;
    esac

    if [ -z "$ILO_PASS" ]; then
        echo -e "${RED}Error: ILO_PASS environment variable not set${NC}"
        exit 1
    fi

    if [ "$action" = "status" ]; then
        curl -sk -u "${ILO_USER}:${ILO_PASS}" \
            "https://${ILO_HOST}${endpoint}" | grep -o '"PowerState":"[^"]*"' || echo "Unable to get status"
    else
        response=$(curl -sk -u "${ILO_USER}:${ILO_PASS}" \
            -H "Content-Type: application/json" \
            -X POST \
            -d "$data" \
            "https://${ILO_HOST}${endpoint}" \
            -w "\n%{http_code}")
        
        http_code=$(echo "$response" | tail -n1)
        
        if [ "$http_code" = "200" ] || [ "$http_code" = "204" ]; then
            echo -e "${GREEN}Success: Power $action command sent${NC}"
        else
            echo -e "${RED}Error: Failed to send power $action command (HTTP $http_code)${NC}"
            exit 1
        fi
    fi
}

# Main script
main() {
    if [ $# -ne 1 ]; then
        usage
    fi

    check_dependencies

    local command=$1

    echo "Sending power $command to iLO at $ILO_HOST..."
    ilo_command "$command"
}

main "$@"
