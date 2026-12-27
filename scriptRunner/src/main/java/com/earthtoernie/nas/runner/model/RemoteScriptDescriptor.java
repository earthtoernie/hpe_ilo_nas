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
        boolean localExecution,
        List<ConventionToken> conventionTokens,
        List<ConventionToken> luksKeyOrder,
        List<String> requiredEnvVars,
        String remotePath,
        String fileName
) {
    public RemoteScriptDescriptor {
        conventionTokens = conventionTokens == null ? List.of() : List.copyOf(conventionTokens);
        luksKeyOrder = luksKeyOrder == null ? List.of() : List.copyOf(luksKeyOrder);
        requiredEnvVars = requiredEnvVars == null ? List.of() : List.copyOf(requiredEnvVars);
    }

    public String tokenSummaryBadge() {
        if (conventionTokens.isEmpty()) {
            return "standard";
        }
        return String.join("_", conventionTokens.stream().map(ConventionToken::token).toList());
    }
}
