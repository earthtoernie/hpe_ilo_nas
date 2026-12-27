# hpe_ilo_nas
Repo of general bash scripts to run a server that runs on a hpe server and starts stuff with ilo control.

## Manual iLO console workflow (SSH + power on + boot messages)

These scripts automate the same steps below. If you want to do it manually, this is the flow.

### 1) SSH to iLO

Connect to iLO over SSH:

```bash
ssh Administrator@ilo.cocaldomain
```

If prompted, enter the iLO SSH password (or configure SSH keys for the Administrator account).

### 2) Power on the server

At the iLO CLI prompt (typically looks like `/>hpiLO->`), run:

```text
power on
```

If the server is already on, iLO will report that and you can continue.

### 3) Attach to the host console (VSP)

From the same `/>hpiLO->` prompt:

```text
vsp
```

This drops you into the Virtual Serial Port (console). Once you’re in VSP, you should start seeing the host’s boot output (BIOS/UEFI, bootloader, kernel messages, etc.).

### 4) Watch boot output / unlock dmcrypt (if applicable)

If the OS volume is encrypted, you may see a prompt like:

```text
unlock disk dm_crypt-0:
```

Type the dmcrypt passphrase and press Enter. After unlock, boot continues. When you eventually see something like:

```text
login:
```

the OS has booted to a login prompt.

### 5) Exit the VSP console

To exit VSP back to the iLO prompt, the scripts use the standard escape sequence:

- Press `Esc`
- Then type `)` (Shift+9) and press Enter

That returns you from VSP to the `/>hpiLO->` prompt.
