#!/bin/bash
#
# System Health Monitor Script
# Monitors overall system health including CPU, memory, and services
#
# Usage: ./system_health.sh
#

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Thresholds
CPU_THRESHOLD=80
MEM_THRESHOLD=90
LOAD_THRESHOLD=4

# Function to check CPU usage
check_cpu() {
    echo -e "${BLUE}=== CPU Usage ===${NC}"
    
    # Get CPU usage (average over 1 second)
    cpu_usage=$(top -bn2 -d 1 | grep "Cpu(s)" | tail -1 | awk '{print $2}' | cut -d'%' -f1)
    cpu_int=$(printf "%.0f" "$cpu_usage")
    
    if [ "$cpu_int" -ge "$CPU_THRESHOLD" ]; then
        echo -e "${RED}WARNING: CPU usage is ${cpu_usage}%${NC}"
    elif [ "$cpu_int" -ge $((CPU_THRESHOLD - 20)) ]; then
        echo -e "${YELLOW}CAUTION: CPU usage is ${cpu_usage}%${NC}"
    else
        echo -e "${GREEN}OK: CPU usage is ${cpu_usage}%${NC}"
    fi
    
    echo ""
    echo "Load Average:"
    uptime | awk -F'load average:' '{print $2}'
}

# Function to check memory usage
check_memory() {
    echo -e "${BLUE}=== Memory Usage ===${NC}"
    
    # Get memory info
    mem_total=$(free -m | awk 'NR==2{print $2}')
    mem_used=$(free -m | awk 'NR==2{print $3}')
    mem_free=$(free -m | awk 'NR==2{print $4}')
    mem_percent=$((mem_used * 100 / mem_total))
    
    if [ "$mem_percent" -ge "$MEM_THRESHOLD" ]; then
        echo -e "${RED}WARNING: Memory usage is ${mem_percent}%${NC}"
    elif [ "$mem_percent" -ge $((MEM_THRESHOLD - 20)) ]; then
        echo -e "${YELLOW}CAUTION: Memory usage is ${mem_percent}%${NC}"
    else
        echo -e "${GREEN}OK: Memory usage is ${mem_percent}%${NC}"
    fi
    
    echo "Total: ${mem_total}MB, Used: ${mem_used}MB, Free: ${mem_free}MB"
    
    # Show swap usage
    swap_total=$(free -m | awk 'NR==3{print $2}')
    swap_used=$(free -m | awk 'NR==3{print $3}')
    
    if [ "$swap_total" -gt 0 ]; then
        swap_percent=$((swap_used * 100 / swap_total))
        echo "Swap: ${swap_used}MB / ${swap_total}MB (${swap_percent}%)"
    fi
}

# Function to check critical services
check_services() {
    echo -e "${BLUE}=== Critical Services ===${NC}"
    
    local services=("smbd" "nmbd" "ssh")
    
    for service in "${services[@]}"; do
        if systemctl is-active --quiet "$service"; then
            echo -e "${GREEN}✓ $service is running${NC}"
        else
            echo -e "${RED}✗ $service is NOT running${NC}"
        fi
    done
}

# Function to check disk health
check_disk_health() {
    echo -e "${BLUE}=== Disk Health (SMART) ===${NC}"
    
    if command -v smartctl &> /dev/null; then
        # Get all physical disks
        for disk in /dev/sd?; do
            if [ -b "$disk" ]; then
                health=$(smartctl -H "$disk" 2>/dev/null | grep "SMART overall-health" | awk '{print $NF}')
                if [ "$health" = "PASSED" ]; then
                    echo -e "${GREEN}✓ $disk: $health${NC}"
                else
                    echo -e "${RED}✗ $disk: $health${NC}"
                fi
            fi
        done
    else
        echo -e "${YELLOW}smartctl not installed, skipping SMART check${NC}"
    fi
}

# Function to check network connectivity
check_network() {
    echo -e "${BLUE}=== Network Status ===${NC}"
    
    # Show active network interfaces
    ip -br link show | grep -v "lo" | while read -r line; do
        interface=$(echo "$line" | awk '{print $1}')
        state=$(echo "$line" | awk '{print $2}')
        
        if [ "$state" = "UP" ]; then
            echo -e "${GREEN}✓ $interface is UP${NC}"
            # Get IP address
            ip_addr=$(ip -4 addr show "$interface" | grep inet | awk '{print $2}')
            if [ -n "$ip_addr" ]; then
                echo "  IP: $ip_addr"
            fi
        else
            echo -e "${YELLOW}✗ $interface is $state${NC}"
        fi
    done
}

# Function to show system uptime
show_uptime() {
    echo -e "${BLUE}=== System Uptime ===${NC}"
    uptime -p
    echo "Since: $(uptime -s)"
}

# Main script
main() {
    echo "======================================"
    echo "  NAS System Health Report"
    echo "  $(date)"
    echo "======================================"
    echo ""
    
    check_cpu
    echo ""
    check_memory
    echo ""
    check_services
    echo ""
    check_disk_health
    echo ""
    check_network
    echo ""
    show_uptime
    echo ""
    echo "======================================"
}

main "$@"
