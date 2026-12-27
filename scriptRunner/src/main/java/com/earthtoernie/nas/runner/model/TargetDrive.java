package com.earthtoernie.nas.runner.model;

import java.util.Locale;

public enum TargetDrive {
    NAS_DATA,
    NAS_BACKUP,
    ALL,
    NONE;

    public static TargetDrive fromHeader(String value) {
        if (value == null || value.isBlank()) {
            return NONE;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT);
        for (TargetDrive t : values()) {
            if (t.name().equals(norm)) {
                return t;
            }
        }
        return NONE;
    }
}
