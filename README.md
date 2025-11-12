# HPE iLO NAS Server Scripts

A collection of bash scripts for managing a Network Attached Storage (NAS) fileserver running on an HPE server with iLO (Integrated Lights-Out) control capabilities. This server runs Ubuntu and uses Samba for file sharing.

## Overview

This repository contains scripts for:
- HPE iLO power management and health monitoring
- Samba service control and user management
- System health and disk usage monitoring
- Configuration backups
- Automated startup and shutdown procedures

## Quick Start

Use the main `nas-manager.sh` script as a convenient entry point:

```bash
# Show help
./nas-manager.sh help

# Control server power via iLO
export ILO_PASS="your_password"
./nas-manager.sh ilo power status

# Monitor disk usage
./nas-manager.sh monitor disk

# Check system health
./nas-manager.sh monitor health

# Control Samba service (requires root)
sudo ./nas-manager.sh samba restart
```

## Directory Structure

```
.
├── nas-manager.sh        # Main entry point script
├── scripts/
│   ├── ilo/              # HPE iLO control scripts
│   ├── samba/            # Samba service management
│   ├── monitoring/       # System monitoring scripts
│   ├── backup/           # Backup scripts
│   └── utils/            # Utility scripts
├── config/               # Configuration files
└── examples/             # Example configuration files
```

## Prerequisites

### Required Packages
```bash
sudo apt-get update
sudo apt-get install -y curl samba smartmontools
```

### Optional Packages (for enhanced functionality)
```bash
sudo apt-get install -y jq           # For JSON parsing in health checks
```

## Setup

1. Clone this repository:
```bash
git clone https://github.com/earthtoernie/hpe_ilo_nas.git
cd hpe_ilo_nas
chmod +x nas-manager.sh
```

2. Configure iLO credentials:
```bash
cp config/ilo.conf.example config/ilo.conf
nano config/ilo.conf
# Set your ILO_HOST, ILO_USER, and ILO_PASS
```

3. Set up Samba configuration:
```bash
sudo cp examples/smb.conf.example /etc/samba/smb.conf
sudo nano /etc/samba/smb.conf
# Adjust settings for your environment
```

4. Create Samba share directories:
```bash
sudo mkdir -p /srv/samba/{public,private}
sudo mkdir -p /backup
sudo chown -R root:sambausers /srv/samba/private
sudo chmod -R 0770 /srv/samba/private
```

## Script Documentation

### Main Manager Script

#### `nas-manager.sh`
Unified entry point for all NAS management operations. This script provides a convenient interface to all other scripts.

**Usage:**
```bash
./nas-manager.sh [command] [options]
```

**Commands:**

iLO Operations:
```bash
./nas-manager.sh ilo power [on|off|reset|status]
./nas-manager.sh ilo health
```

Samba Management:
```bash
sudo ./nas-manager.sh samba [start|stop|restart|status|reload]
sudo ./nas-manager.sh samba adduser <username>
```

Monitoring:
```bash
./nas-manager.sh monitor disk [threshold]
./nas-manager.sh monitor health
```

Maintenance:
```bash
sudo ./nas-manager.sh backup [directory]
sudo ./nas-manager.sh startup
sudo ./nas-manager.sh shutdown
```

**Examples:**
```bash
# Check server power status
export ILO_PASS="your_password"
./nas-manager.sh ilo power status

# Add a new Samba user
sudo ./nas-manager.sh samba adduser john

# Monitor disk usage with 90% threshold
./nas-manager.sh monitor disk 90

# Backup configuration
sudo ./nas-manager.sh backup /mnt/external/backups
```

### iLO Control Scripts

#### `scripts/ilo/ilo_power_control.sh`
Controls server power state via iLO interface.

**Usage:**
```bash
./scripts/ilo/ilo_power_control.sh [on|off|reset|status]
```

**Environment Variables:**
- `ILO_HOST` - iLO IP address
- `ILO_USER` - iLO username
- `ILO_PASS` - iLO password (required)

**Examples:**
```bash
# Power on the server
export ILO_PASS="your_password"
./scripts/ilo/ilo_power_control.sh on

# Check power status
./scripts/ilo/ilo_power_control.sh status

# Reset the server
./scripts/ilo/ilo_power_control.sh reset
```

#### `scripts/ilo/ilo_health_check.sh`
Monitors server health via iLO interface, including temperature, power supplies, and system status.

**Usage:**
```bash
export ILO_PASS="your_password"
./scripts/ilo/ilo_health_check.sh
```

### Samba Management Scripts

#### `scripts/samba/samba_control.sh`
Manages Samba service (start, stop, restart, status, reload).

**Usage:**
```bash
sudo ./scripts/samba/samba_control.sh [start|stop|restart|status|reload]
```

**Examples:**
```bash
# Start Samba services
sudo ./scripts/samba/samba_control.sh start

# Check status
sudo ./scripts/samba/samba_control.sh status

# Reload configuration after changes
sudo ./scripts/samba/samba_control.sh reload
```

#### `scripts/samba/add_samba_user.sh`
Creates a new Samba user on the NAS server.

**Usage:**
```bash
sudo ./scripts/samba/add_samba_user.sh <username>
```

**Example:**
```bash
sudo ./scripts/samba/add_samba_user.sh john
```

### Monitoring Scripts

#### `scripts/monitoring/disk_usage.sh`
Monitors disk usage and alerts if thresholds are exceeded.

**Usage:**
```bash
./scripts/monitoring/disk_usage.sh [threshold_percentage]
```

**Examples:**
```bash
# Check disk usage with default 85% threshold
./scripts/monitoring/disk_usage.sh

# Check with custom 90% threshold
./scripts/monitoring/disk_usage.sh 90
```

#### `scripts/monitoring/system_health.sh`
Comprehensive system health check including CPU, memory, services, disk health, and network status.

**Usage:**
```bash
./scripts/monitoring/system_health.sh
```

### Backup Scripts

#### `scripts/backup/backup_config.sh`
Backs up important system and Samba configuration files.

**Usage:**
```bash
sudo ./scripts/backup/backup_config.sh [backup_directory]
```

**Example:**
```bash
# Backup to default location (/backup/config)
sudo ./scripts/backup/backup_config.sh

# Backup to custom location
sudo ./scripts/backup/backup_config.sh /mnt/external/backups
```

**Environment Variables:**
- `BACKUP_KEEP` - Number of backups to retain (default: 7)

### Utility Scripts

#### `scripts/utils/startup.sh`
Initializes NAS services and performs startup checks. Should be run at system boot.

**Usage:**
```bash
sudo ./scripts/utils/startup.sh
```

#### `scripts/utils/shutdown.sh`
Gracefully shuts down NAS services before system shutdown.

**Usage:**
```bash
sudo ./scripts/utils/shutdown.sh
```

## Automation with Cron

Set up automated tasks using cron. Example crontab entries are provided in `examples/crontab.example`.

**Install crontab:**
```bash
# Edit crontab
crontab -e

# Add entries from examples/crontab.example
# Adjust paths to match your installation
```

## Systemd Integration

To run startup and shutdown scripts automatically:

1. Create systemd service file:
```bash
sudo nano /etc/systemd/system/nas-startup.service
```

2. Add the following content:
```ini
[Unit]
Description=NAS Startup Service
After=network.target

[Service]
Type=oneshot
ExecStart=/path/to/hpe_ilo_nas/scripts/utils/startup.sh
RemainAfterExit=yes
ExecStop=/path/to/hpe_ilo_nas/scripts/utils/shutdown.sh

[Install]
WantedBy=multi-user.target
```

3. Enable the service:
```bash
sudo systemctl daemon-reload
sudo systemctl enable nas-startup.service
```

## Security Considerations

1. **Never commit credentials to version control**
   - Keep `config/ilo.conf` out of git (it's in `.gitignore`)
   - Use environment variables for passwords when possible

2. **Restrict script permissions**
   ```bash
   chmod 700 config/ilo.conf
   chown root:root config/ilo.conf
   ```

3. **Use HTTPS for iLO communication**
   - Scripts use HTTPS by default
   - Verify iLO SSL certificates in production

4. **Regular security updates**
   ```bash
   sudo apt-get update
   sudo apt-get upgrade
   ```

## Troubleshooting

### iLO Scripts Not Working

1. Check network connectivity to iLO:
   ```bash
   ping $ILO_HOST
   ```

2. Verify credentials:
   ```bash
   curl -sk -u "$ILO_USER:$ILO_PASS" "https://$ILO_HOST/redfish/v1/Systems/1"
   ```

3. Check iLO firmware version (Redfish API requires iLO 4 or later)

### Samba Issues

1. Test configuration:
   ```bash
   sudo testparm
   ```

2. Check service status:
   ```bash
   sudo systemctl status smbd nmbd
   ```

3. View logs:
   ```bash
   sudo tail -f /var/log/samba/log.smbd
   ```

## Contributing

Contributions are welcome! Please feel free to submit pull requests or open issues.

## License

This project is provided as-is for managing HPE iLO-based NAS servers.

## Author

earthtoernie

## Acknowledgments

- HPE for iLO Redfish API documentation
- Samba project for file sharing capabilities
- Ubuntu community for system administration tools
