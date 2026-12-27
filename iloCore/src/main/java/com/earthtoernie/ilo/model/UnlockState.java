package com.earthtoernie.ilo.model;

public enum UnlockState {
    IDLE("Idle"),
    CHECKING_STATUS("Checking iLO status..."),
    POWERING_ON("Powering on server via Redfish..."),
    CONNECTING_SSH("Connecting to iLO SSH..."),
    ATTACHING_VSP("Attaching to Virtual Serial Port (VSP)..."),
    WAITING_UNLOCK_PROMPT("Watching boot console for dm_crypt prompt..."),
    SENDING_PASSPHRASE("Unlock prompt detected — sending passphrase..."),
    WAITING_LOGIN("Passphrase sent — waiting for OS login prompt..."),
    DETACHING_VSP("Login prompt detected — detaching VSP cleanly..."),
    UNLOCKED("NAS booted and unlocked"),
    FAILED("Failed"),
    CANCELLED("Cancelled");

    private final String label;

    UnlockState(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
