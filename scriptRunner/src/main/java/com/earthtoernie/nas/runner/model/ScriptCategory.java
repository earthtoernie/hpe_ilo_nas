package com.earthtoernie.nas.runner.model;

import java.util.Locale;

public enum ScriptCategory {
    UNLOCK("UNLOCK", "Unlock & Mount"),
    SYNC("SYNC", "Rsync Backup"),
    LOCK("LOCK", "Unmount & Lock"),
    STATUS("STATUS", "Status & Tools");

    private final String code;
    private final String displayName;

    ScriptCategory(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode() {
        return code;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static ScriptCategory fromHeader(String value) {
        if (value == null || value.isBlank()) {
            return STATUS;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT);
        for (ScriptCategory cat : values()) {
            if (cat.code.equals(norm) || cat.name().equals(norm)) {
                return cat;
            }
        }
        return STATUS;
    }
}
