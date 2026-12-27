package com.earthtoernie.nas.runner.model;

public record ScriptExecutionResult(
        RemoteScriptDescriptor script,
        int rawExitCode,
        ScriptExitCode status,
        String outcomeTag,
        String summaryMessage,
        String fullOutput,
        long durationMs
) {
    public boolean succeeded() {
        return status != null && status.success();
    }
}
