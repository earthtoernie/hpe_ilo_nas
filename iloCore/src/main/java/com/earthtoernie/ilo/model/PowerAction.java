package com.earthtoernie.ilo.model;

public enum PowerAction {
    ON("On", "Power On", false),
    GRACEFUL_SHUTDOWN("GracefulShutdown", "Graceful Shutdown", true),
    FORCE_RESTART("ForceRestart", "Force Restart", true),
    FORCE_OFF("ForceOff", "Force Power Off", true),
    PUSH_POWER_BUTTON("PushPowerButton", "Press Power Button", true);

    private final String redfishResetType;
    private final String displayName;
    private final boolean destructive;

    PowerAction(String redfishResetType, String displayName, boolean destructive) {
        this.redfishResetType = redfishResetType;
        this.displayName = displayName;
        this.destructive = destructive;
    }

    public String getRedfishResetType() {
        return redfishResetType;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isDestructive() {
        return destructive;
    }
}
