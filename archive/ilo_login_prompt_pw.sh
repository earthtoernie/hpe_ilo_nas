#!/bin/bash

# Usage: ./ilo_login.sh <ilo_host> <ssh_password>
# Example: ./ilo_login.sh 192.168.1.100 mysshpass
#
# The script will securely prompt for the dmcrypt password.

ILO_HOST="$1"
SSH_PASS="$2"

# Prompt securely for dmcrypt password
read -s -p "Enter dmcrypt password: " DMCRYPT_PASS
echo ""   # move to a new line after input

expect <<EOF
    set timeout -1

    # Start SSH session
    spawn ssh -o StrictHostKeyChecking=no Administrator@${ILO_HOST}

    # Handle SSH password prompt
    expect {
        "password:" {
            send "${SSH_PASS}\r"
        }
    }

    # At iLO prompt, power on then run vsp
    expect {
        "/>hpiLO->" {
            send "power on\r"
            expect "/>hpiLO->"
            send "vsp\r"
        }
    }

    # Now inside VSP, wait for unlock prompt
    expect {
        "unlock disk dm_crypt-0:" {
            send "${DMCRYPT_PASS}\r"
            exp_continue
        }
        "login:" {
            # Terminate by sending ESC then ')'
            send "\033"        ;# ESC
            send ")\r"         ;# Shift+9 produces ')'
            exit
        }
    }
EOF

