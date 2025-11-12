#!/bin/bash

# Usage: ./ilo_login.sh [-v] [-l logfile] [-k] <ilo_host>
# Example (password): ./ilo_login.sh -v -l /tmp/ilo.log ilo.localdomain
# Example (ssh key):  ./ilo_login.sh -k ilo.localdomain

VERBOSE=0
LOGFILE=""
USE_KEY=0

# Parse options
while [[ "$1" =~ ^- ]]; do
    case "$1" in
        -v|--verbose) VERBOSE=1 ;;
        -l|--log)
            shift
            LOGFILE="$1"
            ;;
        -k|--key) USE_KEY=1 ;;
        -h|--help)
            echo "Usage: $0 [-v] [-l logfile] [-k] <ilo_host>"
            exit 0
            ;;
        *) echo "[ERROR] Unknown option: $1"; exit 2 ;;
    esac
    shift
done

ILO_HOST="$1"

if [ -z "$ILO_HOST" ]; then
    echo "Usage: $0 [-v] [-l logfile] [-k] <ilo_host>"
    exit 2
fi

# If using key, check for available private key
if [ $USE_KEY -eq 1 ]; then
    if ! ssh -o BatchMode=yes -o ConnectTimeout=5 Administrator@"$ILO_HOST" exit 2>/dev/null; then
        echo "[ERROR] No usable SSH key found for Administrator@$ILO_HOST."
        exit 7
    fi
else
    read -s -p "Enter SSH password: " SSH_PASS
    echo ""
fi

read -s -p "Enter dmcrypt password: " DMCRYPT_PASS
echo ""

ts() { date +"[%Y-%m-%d %H:%M:%S]"; }
START_TIME=$(date +%s)

echo "$(ts) [INFO] Connecting to iLO host: $ILO_HOST"
echo "$(ts) [INFO] Attempting to power on server and attach to VSP..."

expect <<EOF
    if { $VERBOSE == 1 } {
        log_user 1
    } else {
        log_user 0
    }

    if { "$LOGFILE" ne "" } {
        log_file "$LOGFILE"
        puts "[ts] 

\[INFO] Logging enabled: $LOGFILE"
    }

    proc ts {} {
        return [clock format [clock seconds] -format {[%Y-%m-%d %H:%M:%S]}]
    }

    set timeout -1
    set success 0

    spawn ssh -o StrictHostKeyChecking=no Administrator@${ILO_HOST}

    if { $USE_KEY == 0 } {
        expect {
            "password:" {
                puts "[ts] 

\[INFO] SSH password prompt detected, sending password..."
                send "${SSH_PASS}\r"
            }
            timeout {
                puts "[ts] 

\[ERROR] Timed out waiting for SSH password prompt."
                exit 3
            }
        }
    }

    expect {
        "/>hpiLO->" {
            puts "[ts] 

\[INFO] iLO prompt detected, sending power on..."
            send "power on\r"
            expect "/>hpiLO->"
            puts "[ts] 

\[INFO] Sending vsp to attach to console..."
            send "vsp\r"
        }
        timeout {
            puts "[ts] 

\[ERROR] Timed out waiting for iLO prompt."
            exit 4
        }
    }

    expect {
        "unlock disk dm_crypt-0:" {
            puts "[ts] 

\[INFO] Unlock prompt detected, sending dmcrypt password..."
            send "${DMCRYPT_PASS}\r"
            exp_continue
        }
        "login:" {
            puts "[ts] 

\[INFO] Login prompt detected, sending termination sequence..."
            send "\033"
            send ")\r"
            set success 1
        }
        timeout {
            puts "[ts] 

\[ERROR] Timed out waiting for unlock or login prompt."
            exit 5
        }
    }

    expect eof
    if { $success == 1 } {
        puts "[ts] 

\[INFO] Operation completed successfully."
        exit 0
    } else {
        puts "[ts] 

\[ERROR] Operation did not complete successfully."
        exit 6
    }
EOF

RESULT=$?
END_TIME=$(date +%s)
DURATION=$((END_TIME - START_TIME))

if [ $RESULT -eq 0 ]; then
    echo "$(ts) [INFO] Script finished successfully."
    echo "$(ts) [INFO] Total runtime: ${DURATION} seconds."
else
    echo "$(ts) [ERROR] Script failed with code $RESULT."
    echo "$(ts) [INFO] Total runtime: ${DURATION} seconds."
    echo ""
    echo "Exit Code Legend:"
    echo "  0 = Success"
    echo "  2 = Usage error"
    echo "  3 = SSH password prompt timeout"
    echo "  4 = iLO prompt timeout"
    echo "  5 = Unlock/login prompt timeout"
    echo "  6 = Generic failure"
    echo "  7 = SSH key not available"
fi

if [ -n "$LOGFILE" ]; then
    {
        echo "$(ts) [INFO] Final summary:"
        if [ $RESULT -eq 0 ]; then
            echo "$(ts) [INFO] Script finished successfully."
        else
            echo "$(ts) [ERROR] Script failed with code $RESULT."
            echo "Exit Code Legend:"
            echo "  0 = Success"
            echo "  2 = Usage error"
            echo "  3 = SSH password prompt timeout"
            echo "  4 = iLO prompt timeout"
            echo "  5 = Unlock/login prompt timeout"
            echo "  6 = Generic failure"
            echo "  7 = SSH key not available"
        fi
        echo "$(ts) [INFO] Total runtime: ${DURATION} seconds."
    } >> "$LOGFILE"
fi

exit $RESULT

