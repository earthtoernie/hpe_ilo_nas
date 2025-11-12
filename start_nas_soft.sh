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
    : # SSH password will be securely prompted inside expect (never stored in bash)
fi

: # dmcrypt password will be securely prompted inside expect (never stored in bash)

ts() { date +"[%Y-%m-%d %H:%M:%S]"; }
START_TIME=$(date +%s)

echo "$(ts) [INFO] Connecting to iLO host: $ILO_HOST"
echo "$(ts) [INFO] Attempting to power on server and attach to VSP..."

# Export only non-secret variables for expect
export VERBOSE LOGFILE USE_KEY ILO_HOST

expect <<'EOF'
    # Map environment
    set VERBOSE $env(VERBOSE)
    set LOGFILE $env(LOGFILE)
    set USE_KEY $env(USE_KEY)
    set ILO_HOST $env(ILO_HOST)

    proc ts {} { return [clock format [clock seconds] -format {[%Y-%m-%d %H:%M:%S]}] }
    proc log {level msg} { puts "[ts] \[$level] $msg" }

    # Secure no-echo prompt using /dev/tty and simple echo toggle
    proc prompt_noecho {prompt} {
        if {[catch {set tty [open "/dev/tty" "r+"]} err]} {
            return -code error "no tty available: $err"
        }
        # ensure sane channel settings
        fconfigure $tty -buffering line -translation auto -blocking 1
        puts -nonewline $tty $prompt
        flush $tty
        # disable echo on that tty; ignore errors but try to read anyway
        catch {exec stty -echo <@ $tty}
        set n [gets $tty val]
        # re-enable echo regardless
        catch {exec stty echo <@ $tty}
        puts $tty ""
        close $tty
        if {$n < 0} {
            return -code error "no input received"
        }
        return $val
    }

    if { $VERBOSE == 1 } { log_user 1 } else { log_user 0 }
    set timeout -1

    # Collect passwords only inside expect (not in shell env)
    if { $USE_KEY == 0 } {
        if {[catch {set ssh_pass [prompt_noecho "Enter SSH password: "]} perr]} {
            log ERROR "Failed to read SSH password: $perr"
            exit 6
        }
    } else {
        set ssh_pass ""
    }
    if {[catch {set dmcrypt_pass [prompt_noecho "Enter dmcrypt password: "]} perr]} {
        log ERROR "Failed to read dmcrypt password: $perr"
        set ssh_pass ""
        exit 6
    }

    spawn ssh -o StrictHostKeyChecking=no Administrator@$ILO_HOST

    if { $USE_KEY == 0 } {
        expect {
            "password:" {
                log INFO "SSH password prompt detected, sending password..."
                send "$ssh_pass\r"
            }
            timeout {
                log ERROR "Timed out waiting for SSH password prompt."
                set ssh_pass ""
                set dmcrypt_pass ""
                exit 3
            }
        }
    }

    expect {
        "/>hpiLO->" {
            log INFO "iLO prompt detected, sending power on..."
            send "power on\r"
            expect "/>hpiLO->"
            log INFO "Sending vsp to attach to console..."
            send "vsp\r"
        }
        timeout {
            log ERROR "Timed out waiting for iLO prompt."
            set ssh_pass ""
            set dmcrypt_pass ""
            exit 4
        }
    }

    expect {
        "unlock disk dm_crypt-0:" {
            log INFO "Unlock prompt detected, sending dmcrypt password..."
            send "$dmcrypt_pass\r"
            exp_continue
        }
        "login:" {
            if { "$LOGFILE" ne "" } {
                log_file -a "$LOGFILE"
                log INFO "Logging enabled: $LOGFILE"
            }
            log INFO "Login prompt detected, sending termination sequence..."
            send "\033"
            send ")\r"
            log INFO "Termination sequence sent, exiting script..."
            set ssh_pass ""
            set dmcrypt_pass ""
            exit 0
        }
        timeout {
            log ERROR "Timed out waiting for unlock or login prompt."
            set ssh_pass ""
            set dmcrypt_pass ""
            exit 5
        }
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

