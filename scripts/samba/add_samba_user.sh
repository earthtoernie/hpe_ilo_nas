#!/bin/bash
#
# Add Samba User Script
# Creates a new Samba user on the NAS server
#
# Usage: ./add_samba_user.sh <username>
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
    echo "Usage: $0 <username>"
    echo ""
    echo "Creates a new Samba user on the NAS server"
    echo ""
    echo "This script will:"
    echo "  1. Check if system user exists (create if needed)"
    echo "  2. Add user to Samba database"
    echo "  3. Set Samba password"
    exit 1
}

# Function to check if running as root
check_root() {
    if [ "$EUID" -ne 0 ]; then
        echo -e "${RED}Error: This script must be run as root${NC}"
        exit 1
    fi
}

# Function to add Samba user
add_samba_user() {
    local username=$1
    
    # Check if user exists in system
    if ! id "$username" &>/dev/null; then
        echo -e "${YELLOW}System user '$username' does not exist${NC}"
        read -p "Create system user? (y/n): " create_user
        
        if [ "$create_user" = "y" ] || [ "$create_user" = "Y" ]; then
            echo -e "${BLUE}Creating system user '$username'...${NC}"
            useradd -m -s /bin/bash "$username"
            echo -e "${GREEN}System user created${NC}"
        else
            echo -e "${RED}Cannot create Samba user without system user${NC}"
            exit 1
        fi
    else
        echo -e "${GREEN}System user '$username' exists${NC}"
    fi
    
    # Check if already a Samba user
    if pdbedit -L | grep -q "^${username}:"; then
        echo -e "${YELLOW}Warning: User '$username' already exists in Samba${NC}"
        read -p "Update password? (y/n): " update_pass
        
        if [ "$update_pass" != "y" ] && [ "$update_pass" != "Y" ]; then
            exit 0
        fi
    fi
    
    # Add to Samba
    echo -e "${BLUE}Adding '$username' to Samba...${NC}"
    smbpasswd -a "$username"
    
    # Enable the user
    smbpasswd -e "$username"
    
    echo -e "${GREEN}Success: Samba user '$username' added and enabled${NC}"
    
    # Show user info
    echo ""
    echo -e "${BLUE}User Information:${NC}"
    pdbedit -L -v "$username" | grep -E "^(Unix username|Account Flags|User SID)"
}

# Main script
main() {
    if [ $# -ne 1 ]; then
        usage
    fi

    check_root

    local username=$1
    
    # Validate username
    if ! [[ "$username" =~ ^[a-z_][a-z0-9_-]*$ ]]; then
        echo -e "${RED}Error: Invalid username format${NC}"
        echo "Username must start with a letter or underscore and contain only lowercase letters, numbers, hyphens, and underscores"
        exit 1
    fi

    add_samba_user "$username"
}

main "$@"
