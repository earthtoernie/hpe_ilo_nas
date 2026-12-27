package com.earthtoernie.nas.runner.model;

public record DriveLockStatus(
        String roleLabel,
        String envVarName,
        String devicePath,
        String mapperName,
        String mountPoint,
        boolean devicePresent,
        boolean luksUnlocked,
        boolean mounted,
        String usageSummary
) {
    public boolean isUnlockedAndMounted() {
        return luksUnlocked && mounted;
    }

    public boolean isFullyLocked() {
        return !luksUnlocked && !mounted;
    }

    public String badgeText() {
        if (luksUnlocked && mounted) {
            return "UNLOCKED · MOUNTED";
        }
        if (luksUnlocked) {
            return "UNLOCKED (UNMOUNTED)";
        }
        if (!devicePresent) {
            return "DEVICE MISSING";
        }
        return "LOCKED";
    }
}
