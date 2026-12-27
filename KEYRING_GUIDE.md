# Ubuntu Keyring, `libsecret`, `secret-tool`, and Java Integration Guide

This guide explains how Ubuntu's built-in system keyring works, gives a hands-on tutorial for storing and retrieving a dummy password using both the CLI (`secret-tool`) and GUI (*Passwords and Keys* / Seahorse), and finishes with an appendix explaining how Java—and this project specifically—talks to `libsecret` and what Java libraries are used.

---

## 1. How Ubuntu's System Keyring Works

On Ubuntu Desktop (GNOME), passwords and secrets are managed by a standard four-layer stack:

```text
Your App / CLI / GUI
   │  (HPE iLO NAS Manager via Java FFM, secret-tool CLI, or Seahorse GUI)
   ▼
libsecret-1.so.0        (Standard GNOME C client library, pre-installed on Ubuntu)
   │  (D-Bus: org.freedesktop.secrets)
   ▼
gnome-keyring-daemon    (System daemon unlocked automatically when you log into Ubuntu)
   │
   ▼
~/.local/share/keyrings/login.keyring   (Encrypted on disk with your Ubuntu login password)
```

Key concepts:
- **Collections**: Keyrings that hold items. The `"default"` collection is normally your **Login** keyring, which unlocks automatically when you sign into Ubuntu.
- **Attributes (Key–Value Pairs)**: Every stored secret is tagged with metadata attributes (for example: `application`, `host`, `username`, `secret_type`). You look up or delete secrets by matching those attributes—not by a single flat filename.
- **Label**: A human-readable name displayed in the GUI (e.g., `HPE iLO NAS — iLO Login / Redfish Password`).
- **Schema**: A namespace string (e.g., `com.earthtoernie.hpeilonas`) declaring the attribute names an application uses.

---

## 2. CLI Tutorial: Using `secret-tool` with a Dummy Password

Ubuntu ships `gnome-keyring` and `libsecret-1.so.0` out of the box, but the CLI utility `secret-tool` lives in a small optional package (`libsecret-tools`).

### Step 0: Install `secret-tool` (if not already installed)

```bash
which secret-tool || (sudo apt update && sudo apt install -y libsecret-tools)
```

### Step 1: Store a Dummy Password

Use `secret-tool store` with a `--label` and one or more `key value` attribute pairs:

```bash
secret-tool store --label="Dummy NAS Demo Password" \
  application demo-tutorial \
  host nas-demo.local \
  username testuser
```

`secret-tool` will interactively prompt:

```text
Password:
```

Type a dummy value such as `MyDummyPass123!` and press **Enter** (characters are hidden and never saved in `~/.bash_history`).

> **Tip (non-interactive scripting):** You can pipe a value on stdin (`printf '%s' 'MyDummyPass123!' | secret-tool store ...`), but interactive entry is safer because it avoids putting secrets in your shell history or process arguments.

### Step 2: Retrieve the Dummy Password

Pass the same `key value` attribute pairs to `secret-tool lookup`:

```bash
secret-tool lookup application demo-tutorial host nas-demo.local username testuser
```

Expected output:

```text
MyDummyPass123!
```

You can also capture it safely in a shell variable when scripting:

```bash
DEMO_PASS="$(secret-tool lookup application demo-tutorial host nas-demo.local username testuser)"
echo "Retrieved length: ${#DEMO_PASS} characters"
```

### Step 3: Search and Inspect Stored Attributes

To inspect metadata (label, schema, attributes, creation time) for matching entries:

```bash
secret-tool search --all application demo-tutorial
```

Example output:

```text
[/org/freedesktop/secrets/collection/login/42]
label = Dummy NAS Demo Password
secret = MyDummyPass123!
created = 2026-12-27 00:30:00
modified = 2026-12-27 00:30:00
schema = org.freedesktop.Secret.Generic
attribute.application = demo-tutorial
attribute.host = nas-demo.local
attribute.username = testuser
```

### Step 4: Delete (Clear) the Dummy Password

Remove the dummy entry cleanly with `secret-tool clear`:

```bash
secret-tool clear application demo-tutorial host nas-demo.local username testuser
```

Verify it is gone (exit code will be `1` with no output):

```bash
secret-tool lookup application demo-tutorial host nas-demo.local username testuser || echo "Not found (deleted successfully)"
```

### Bonus: Inspecting This App's Real Keyring Entries via CLI

The **HPE iLO NAS Manager** stores profile credentials under `application hpe-ilo-nas`, `host profile:default`, `username default` (with automatic migration from legacy `<host>` / `<username>` items), and `secret_type` set to one of:
- `connection-url`
- `ilo-username`
- `ilo-password`
- `ssh-private-key`
- `ssh-key-passphrase`
- `ssh-password`
- `dmcrypt-passphrase`
- `nas-ssh-host`
- `nas-ssh-username`
- `nas-ssh-password`

For example, to check or remove your saved iLO password from the terminal (or inspect all items inside the app via **`Secrets → Keyring Storage Inspector...`**):

```bash
# Inspect all secrets saved by HPE iLO NAS Manager
secret-tool search --all application hpe-ilo-nas

# Look up one specific secret
secret-tool lookup application hpe-ilo-nas host profile:default username default secret_type ilo-password

# Delete one specific secret
secret-tool clear application hpe-ilo-nas host profile:default username default secret_type ilo-password
```

---

## 3. GUI Tutorial: Managing Secrets in *Passwords and Keys* (Seahorse)

If you prefer a graphical manager for Ubuntu's keyring, use GNOME's **Passwords and Keys** app (`seahorse`).

### Step 0: Install & Open *Passwords and Keys*

```bash
which seahorse || (sudo apt update && sudo apt install -y seahorse)
seahorse &
```

(Or press the **Super** key and search for **Passwords and Keys**.)

### Viewing, Editing, or Deleting Secrets
1. In the left sidebar under **Passwords**, click **Login**.
2. Use the search bar (top right) to filter for `Dummy NAS Demo` or `HPE iLO`.
3. **Double-click** an entry to open its properties:
   - Click the eye icon / **Show password** to view or edit the stored secret.
   - Expand **Details** to inspect the exact `libsecret` attributes (`application`, `host`, `username`, `secret_type`).
4. Right-click an entry and select **Delete** to remove it permanently.

### Adding a Dummy Password in the GUI
1. Click the **`+`** button in the top-left header bar and choose **Password**.
2. Select the **Login** keyring.
3. Enter a **Description** (e.g., `Dummy GUI Secret`) and a **Password**, then click **Add**.

> **Note:** Items created manually in the Seahorse GUI get a generic note schema without custom lookup attributes, so they are best for human reference—whereas CLI `secret-tool store` or app code sets structured `key=value` attributes so programs can reliably query them.

### Troubleshooting & Restarting GNOME Keyring

- **Items missing in Seahorse / `secret-tool` after saving:** If `gnome-keyring-daemon` gets an out-of-sync item reference in memory, restart the user service so it reloads `login.keyring` cleanly from disk:
  ```bash
  systemctl --user restart gnome-keyring-daemon.service
  ```
  *(You can inspect daemon/Seahorse errors anytime with `journalctl --user -u gnome-keyring-daemon.service -n 20`.)*
- **What password unlocks the `Login` keyring?** It is created automatically on first sign-in using your **Ubuntu user login password** (or your previous login password if you later changed it with `passwd`). After restarting the daemon mid-session, Seahorse will prompt once to unlock `Login` (or log out and back in to let PAM auto-unlock it). Once unlocked, right-click **Login** → **Change Password** if you ever need to resync it to your current Ubuntu password.
- **What else uses `Login`?** Chromium-based browsers (`Chrome Safe Storage`), VS Code / Electron apps, Ubuntu NetworkManager Wi-Fi/VPN credentials, SSH keys, `secret-tool`, and this app — avoid deleting `~/.local/share/keyrings/login.keyring` unless you're okay signing back into those apps.
- **Quick D-Bus check (`gdbus`):** To verify an item exists directly on the D-Bus Secret Service (`org.freedesktop.secrets`):
  ```bash
  gdbus call --session --dest org.freedesktop.secrets --object-path /org/freedesktop/secrets \
    --method org.freedesktop.Secret.Service.SearchItems "{'application': 'demo-tutorial'}"
  ```

---

## 4. Appendix: How Java Uses `libsecret` & Libraries Used in This Project

### How This App Talks to `libsecret` (Zero Third-Party Keyring JARs)

Java does not include a built-in `java.security` API for OS desktop keyrings, **but Java 25 includes the standard Foreign Function & Memory (FFM) API (`java.lang.foreign`)**.

Instead of pulling in an extra native JNI/JNA wrapper dependency or spawning `secret-tool` subprocesses, [`LibSecretStore.java`](iloCore/src/main/java/com/earthtoernie/ilo/secrets/LibSecretStore.java) binds directly to Ubuntu's pre-installed shared libraries:
- `libsecret-1.so.0`
- `libglib-2.0.so.0` (only for `g_error_free` when cleaning up error structs)

#### Exact C Functions Bound via Java 25 FFM

| Native C Function | Purpose in `LibSecretStore` |
| --- | --- |
| `secret_schema_new(...)` | Defines the schema `com.earthtoernie.hpeilonas` with four string attributes: `application`, `host`, `username`, `secret_type`. |
| `secret_password_store_sync(...)` | Encrypts and saves a secret into the `"default"` (Login) GNOME Keyring collection. |
| `secret_password_lookup_sync(...)` | Queries GNOME Keyring by the 4 attributes and returns a UTF-8 `char*` pointer. |
| `secret_password_free(...)` | Securely frees the memory returned by `secret_password_lookup_sync` (wipes before freeing). |
| `secret_password_clear_sync(...)` | Deletes matching secrets from the keyring. |
| `secret_schema_unref(...)` | Releases the schema handle on application shutdown (`AutoCloseable`). |
| `g_error_free(...)` | Frees any `GError*` allocated if a `libsecret` call reports an error. |

#### Key Implementation Details
- **Variadic C calls (`...`)**: `libsecret`'s sync functions accept variadic `(key, value)` pairs ending with a `NULL` sentinel. Java 25's `Linker.Option.firstVariadicArg(index)` declares where the variadic arguments start so the x86-64 / ARM64 calling convention is handled safely by the JVM.
- **Native Access Flag**: Java 25 requires explicit opt-in for native FFM calls. We grant this cleanly in [`application/build.gradle.kts`](application/build.gradle.kts):
  ```kotlin
  applicationDefaultJvmArgs = listOf(
      "--enable-native-access=com.earthtoernie.ilocore,javafx.graphics,ALL-UNNAMED"
  )
  ```
- **Graceful Fallback**: [`SecretStoreFactory.java`](iloCore/src/main/java/com/earthtoernie/ilo/secrets/SecretStoreFactory.java) calls `LibSecretStore.tryCreate()`. If `libsecret-1.so.0` isn't available (e.g., on macOS, Windows, or a headless Linux server without GNOME Keyring), it falls back transparently to [`InMemorySecretStore.java`](iloCore/src/main/java/com/earthtoernie/ilo/secrets/InMemorySecretStore.java) (session-only memory).
- **Live Verification**: [`LibSecretStoreTest.java`](iloCore/src/test/java/com/earthtoernie/ilo/secrets/LibSecretStoreTest.java) runs a live round-trip test against Ubuntu's GNOME Keyring (store → lookup → assert match → delete → assert empty) using a random test host so no dummy data is left behind.

---

### Alternative Ways to Use System Keyrings in Java

If you build other Java apps (especially cross-platform apps), here are the main options:

| Approach / Library | Coordinates / Mechanism | Platforms | Pros & Cons |
| --- | --- | --- | --- |
| **Java 25 FFM → `libsecret`** *(used in this repo)* | Built-in `java.lang.foreign` | Linux (GNOME / KDE Secret Service) | Zero extra dependencies, JPMS-clean, fast, uses Ubuntu's pre-installed `libsecret-1.so.0`. Linux-specific. |
| **`java-keyring`** | `com.github.javakeyring:java-keyring` | Linux, macOS, Windows | Good choice for cross-platform apps (Keychain + Credential Manager + Secret Service), uses JNA/native bindings under the hood. |
| **`secret-service`** | `de.swiesend:secret-service` | Linux (FreeDesktop D-Bus) | Pure Java talking directly over D-Bus (`org.freedesktop.secrets`) via `dbus-java`—no native C library calls, though pulls in D-Bus dependencies. |
| **Subprocess `secret-tool`** | JDK `ProcessBuilder` | Linux (requires `libsecret-tools`) | Simple to prototype, but requires `apt install libsecret-tools` and spawns a process per lookup. |

---

### Full List of Java Libraries Used in This Project

All dependency versions are declared in [`gradle/libs.versions.toml`](gradle/libs.versions.toml):

| Library / JDK Module | Version | Role in HPE iLO NAS Manager |
| --- | --- | --- |
| **JDK `java.lang.foreign` (FFM API)** | Java 25 (built-in) | Calls Ubuntu's `libsecret-1.so.0` natively for GNOME Keyring storage. |
| **JDK `java.net.http.HttpClient`** | Java 25 (built-in) | Sends Redfish HTTPS REST requests (`/redfish/v1/Systems/1`, Thermal, Power, Reset) with `X-Auth-Token` sessions. |
| **`com.fasterxml.jackson.core:jackson-databind`** | `2.19.0` | Parses HPE iLO 5 Redfish JSON payloads and error responses. |
| **`com.github.mwiede:jsch`** | `0.2.25` | Pure-Java SSH client for iLO VSP pre-boot OS LUKS unlock & post-boot NAS OS SSH terminal; supports **in-keyring SSH private keys**, key files, Ubuntu `ssh-agent` (`UnixDomainSocketFactory` + `SSHAgentConnector`), HPE iLO 5 `ssh-rsa` compatibility, and password auth. |
| **`org.openjfx:javafx-*`** (`base`, `controls`, `graphics`, `fxml`) | `25.0.5.1` | Desktop UI (4-step sequential pipeline status bar, Connection & Secrets manager, Keyring Storage Inspector, VSP console, and interactive NAS SSH terminal). |
| **`org.slf4j:slf4j-api`** & **`ch.qos.logback:logback-classic`** | `2.0.17` / `1.6.10` | Structured application and test logging. |
| **`org.junit.jupiter:junit-jupiter-*`** | `6.1.3` | Unit tests for Redfish parsing, VSP unlock automation, config persistence, and live GNOME Keyring round-trips. |
