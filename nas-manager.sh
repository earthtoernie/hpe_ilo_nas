#!/bin/bash
#
# HPE iLO NAS Manager
# Main entry point for NAS management scripts
#
# Usage: ./nas-manager.sh [command] [options]
#

# Get the directory where this script is located
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

# Function to print usage
usage() {
    echo -e "${CYAN}HPE iLO NAS Manager${NC}"
    echo ""
    echo "Usage: $0 [command] [options]"
    echo ""
    echo -e "${BLUE}iLO Commands:${NC}"
    echo "  ilo power [on|off|reset|status]  - Control server power via iLO"
    echo "  ilo health                        - Check server health via iLO"
    echo ""
    echo -e "${BLUE}Samba Commands:${NC}"
    echo "  samba [start|stop|restart|status|reload] - Control Samba service"
    echo "  samba adduser <username>          - Add a new Samba user"
    echo ""
    echo -e "${BLUE}Monitoring Commands:${NC}"
    echo "  monitor disk [threshold]          - Check disk usage (default threshold: 85%)"
    echo "  monitor health                    - Check overall system health"
    echo ""
    echo -e "${BLUE}Maintenance Commands:${NC}"
    echo "  backup [directory]                - Backup system configuration"
    echo "  startup                           - Run startup procedures"
    echo "  shutdown                          - Run shutdown procedures"
    echo ""
    echo -e "${BLUE}Other Commands:${NC}"
    echo "  help                              - Show this help message"
    echo "  version                           - Show version information"
    exit 1
}

# Function to show version
show_version() {
    echo "HPE iLO NAS Manager v1.0.0"
    echo "Repository: https://github.com/earthtoernie/hpe_ilo_nas"
}

# Main command dispatcher
main() {
    if [ $# -eq 0 ]; then
        usage
    fi

    local command=$1
    shift

    case $command in
        ilo)
            if [ $# -eq 0 ]; then
                echo -e "${RED}Error: iLO subcommand required${NC}"
                usage
            fi
            
            local subcommand=$1
            shift
            
            case $subcommand in
                power)
                    if [ $# -eq 0 ]; then
                        echo -e "${RED}Error: Power action required${NC}"
                        echo "Usage: $0 ilo power [on|off|reset|status]"
                        exit 1
                    fi
                    "${SCRIPT_DIR}/scripts/ilo/ilo_power_control.sh" "$@"
                    ;;
                health)
                    "${SCRIPT_DIR}/scripts/ilo/ilo_health_check.sh" "$@"
                    ;;
                *)
                    echo -e "${RED}Error: Unknown iLO subcommand '$subcommand'${NC}"
                    usage
                    ;;
            esac
            ;;
        
        samba)
            if [ $# -eq 0 ]; then
                echo -e "${RED}Error: Samba subcommand required${NC}"
                usage
            fi
            
            local subcommand=$1
            shift
            
            case $subcommand in
                start|stop|restart|status|reload)
                    "${SCRIPT_DIR}/scripts/samba/samba_control.sh" "$subcommand" "$@"
                    ;;
                adduser)
                    if [ $# -eq 0 ]; then
                        echo -e "${RED}Error: Username required${NC}"
                        echo "Usage: $0 samba adduser <username>"
                        exit 1
                    fi
                    "${SCRIPT_DIR}/scripts/samba/add_samba_user.sh" "$@"
                    ;;
                *)
                    echo -e "${RED}Error: Unknown Samba subcommand '$subcommand'${NC}"
                    usage
                    ;;
            esac
            ;;
        
        monitor)
            if [ $# -eq 0 ]; then
                echo -e "${RED}Error: Monitor subcommand required${NC}"
                usage
            fi
            
            local subcommand=$1
            shift
            
            case $subcommand in
                disk)
                    "${SCRIPT_DIR}/scripts/monitoring/disk_usage.sh" "$@"
                    ;;
                health)
                    "${SCRIPT_DIR}/scripts/monitoring/system_health.sh" "$@"
                    ;;
                *)
                    echo -e "${RED}Error: Unknown monitor subcommand '$subcommand'${NC}"
                    usage
                    ;;
            esac
            ;;
        
        backup)
            "${SCRIPT_DIR}/scripts/backup/backup_config.sh" "$@"
            ;;
        
        startup)
            "${SCRIPT_DIR}/scripts/utils/startup.sh" "$@"
            ;;
        
        shutdown)
            "${SCRIPT_DIR}/scripts/utils/shutdown.sh" "$@"
            ;;
        
        help|--help|-h)
            usage
            ;;
        
        version|--version|-v)
            show_version
            ;;
        
        *)
            echo -e "${RED}Error: Unknown command '$command'${NC}"
            usage
            ;;
    esac
}

main "$@"
