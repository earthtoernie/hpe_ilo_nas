#!/bin/bash
#
# HPE iLO Health Check Script
# Monitors server health via iLO interface
#
# Usage: ./ilo_health_check.sh
#

set -e

# Source configuration file if it exists
CONFIG_FILE="${CONFIG_FILE:-$(dirname "$0")/../../config/ilo.conf}"
if [ -f "$CONFIG_FILE" ]; then
    source "$CONFIG_FILE"
fi

# Default iLO settings
ILO_HOST="${ILO_HOST:-192.168.1.100}"
ILO_USER="${ILO_USER:-Administrator}"
ILO_PASS="${ILO_PASS}"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Function to check dependencies
check_dependencies() {
    if ! command -v curl &> /dev/null; then
        echo -e "${RED}Error: curl is not installed${NC}"
        exit 1
    fi
    if ! command -v jq &> /dev/null; then
        echo -e "${YELLOW}Warning: jq is not installed, output will be raw JSON${NC}"
    fi
}

# Function to get iLO health status
get_health_status() {
    if [ -z "$ILO_PASS" ]; then
        echo -e "${RED}Error: ILO_PASS environment variable not set${NC}"
        exit 1
    fi

    echo -e "${BLUE}=== HPE Server Health Status ===${NC}"
    echo ""
    
    # Get system information
    echo -e "${BLUE}System Information:${NC}"
    response=$(curl -sk -u "${ILO_USER}:${ILO_PASS}" \
        "https://${ILO_HOST}/redfish/v1/Systems/1")
    
    if command -v jq &> /dev/null; then
        echo "$response" | jq -r '
            "Model: \(.Model)",
            "Serial Number: \(.SerialNumber)",
            "Power State: \(.PowerState)",
            "Health: \(.Status.Health)",
            "State: \(.Status.State)"
        '
    else
        echo "$response" | grep -o '"Model":"[^"]*"' || true
        echo "$response" | grep -o '"PowerState":"[^"]*"' || true
        echo "$response" | grep -o '"Health":"[^"]*"' || true
    fi
    
    echo ""
    
    # Get thermal status
    echo -e "${BLUE}Thermal Status:${NC}"
    thermal=$(curl -sk -u "${ILO_USER}:${ILO_PASS}" \
        "https://${ILO_HOST}/redfish/v1/Chassis/1/Thermal")
    
    if command -v jq &> /dev/null; then
        echo "$thermal" | jq -r '.Temperatures[]? | "\(.Name): \(.ReadingCelsius)°C (Status: \(.Status.Health // "N/A"))"' 2>/dev/null || echo "Temperature data unavailable"
    else
        echo "Install jq for formatted output"
    fi
    
    echo ""
    
    # Get power status
    echo -e "${BLUE}Power Status:${NC}"
    power=$(curl -sk -u "${ILO_USER}:${ILO_PASS}" \
        "https://${ILO_HOST}/redfish/v1/Chassis/1/Power")
    
    if command -v jq &> /dev/null; then
        echo "$power" | jq -r '.PowerSupplies[]? | "\(.Name): \(.PowerOutputWatts)W (Status: \(.Status.Health // "N/A"))"' 2>/dev/null || echo "Power supply data unavailable"
    else
        echo "Install jq for formatted output"
    fi
}

# Main script
main() {
    check_dependencies
    echo "Checking health status of server at $ILO_HOST..."
    echo ""
    get_health_status
}

main "$@"
