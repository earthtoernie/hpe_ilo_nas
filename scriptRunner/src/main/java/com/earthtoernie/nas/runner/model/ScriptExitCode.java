package com.earthtoernie.nas.runner.model;

/**
 * Standardized confirmation & error status codes defined by {@code internal/SCRIPT_CONVENTION.md}.
 */
public enum ScriptExitCode {
    OK_GENERIC(0, true, "Script Completed", "Command finished successfully."),
    OK_UNLOCKED(10, true, "Drive Unlocked & Mounted", "Confirmed LUKS mapper active and filesystem mounted."),
    OK_ALREADY_UNLOCKED(11, true, "Already Unlocked & Mounted", "Drive was already unlocked and mounted."),
    OK_LOCKED(12, true, "Drive Unmounted & Locked", "Confirmed filesystem unmounted and LUKS mapper closed."),
    OK_ALREADY_LOCKED(13, true, "Drive Already Locked", "Drive was already unmounted and locked."),
    OK_SYNCED(14, true, "Rsync Backup Completed", "Confirmed rsync mirror transfer completed cleanly."),

    ERR_ENV_MISSING(20, false, "Missing Drive Env Var", "A required NAS_* drive environment variable is unset."),
    ERR_DEVICE_NOT_FOUND(21, false, "Drive Device Not Found", "Configured /dev/disk/by-id/... device is missing."),
    ERR_LUKS_UNLOCK_FAILED(22, false, "LUKS Unlock Failed", "cryptsetup luksOpen failed — verify LUKS passphrase."),
    ERR_MOUNT_OR_BUSY(23, false, "Mount / Unmount Busy", "Mount failed or unmount blocked by active SMB/shell files."),
    ERR_PREREQ_NOT_MOUNTED(24, false, "Drives Not Mounted", "Unlock and mount both NAS and Backup drives before syncing."),
    ERR_SYNC_FAILED(25, false, "Rsync Transfer Failed", "rsync returned a non-zero transfer error."),
    ERR_CANCELLED(130, false, "Script Cancelled", "Execution was cancelled by user."),
    ERR_UNKNOWN(-1, false, "Script Failed", "Script exited with a non-zero status code.");

    private final int code;
    private final boolean success;
    private final String headline;
    private final String defaultDescription;

    ScriptExitCode(int code, boolean success, String headline, String defaultDescription) {
        this.code = code;
        this.success = success;
        this.headline = headline;
        this.defaultDescription = defaultDescription;
    }

    public int code() {
        return code;
    }

    public boolean success() {
        return success;
    }

    public String headline() {
        return headline;
    }

    public String defaultDescription() {
        return defaultDescription;
    }

    public static ScriptExitCode fromExitCode(int exitCode) {
        for (ScriptExitCode c : values()) {
            if (c.code == exitCode) {
                return c;
            }
        }
        return ERR_UNKNOWN;
    }
}
