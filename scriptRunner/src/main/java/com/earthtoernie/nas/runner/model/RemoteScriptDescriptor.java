package com.earthtoernie.nas.runner.model;

import java.util.List;

public record RemoteScriptDescriptor(
        String id,
        String name,
        ScriptCategory category,
        int order,
        TargetDrive targetDrive,
        String description,
        boolean needsSudo,
        boolean needsLuks,
        boolean confirmBeforeRun,
        List<String> requiredEnvVars,
        String remotePath,
        String fileName
) {
    public RemoteScriptDescriptor {
        requiredEnvVars = requiredEnvVars == null ? List.of() : List.copyOf(requiredEnvVars);
    }
}
