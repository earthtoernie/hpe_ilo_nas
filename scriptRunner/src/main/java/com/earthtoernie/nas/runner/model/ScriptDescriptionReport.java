package com.earthtoernie.nas.runner.model;

import java.util.List;
import java.util.Map;

/**
 * Human- and machine-readable breakdown produced by the interactive "Describe" engine
 * for any real or hypothetical script filename.
 */
public record ScriptDescriptionReport(
        String fileName,
        boolean hiddenHelper,
        int sortOrder,
        String actionSlug,
        String displayName,
        ScriptCategory category,
        TargetDrive targetDrive,
        boolean localDesktopScript,
        List<ConventionToken> recognizedTokens,
        List<String> unrecognizedSegments,
        List<String> stdinLinesInOrder,
        Map<String, String> injectedEnvironment,
        List<String> expectedStatusCodesAndToasts,
        String summaryDescription
) {
    public String formatFullExplanation() {
        StringBuilder sb = new StringBuilder();
        sb.append("Filename: ").append(fileName).append('\n');
        if (hiddenHelper) {
            sb.append("Visibility: Hidden helper/library file (starts with '_') — omitted from runner menu.\n");
            return sb.toString();
        }

        sb.append("Display Title: ").append(displayName).append('\n');
        sb.append("Menu Sort Order: ").append(sortOrder)
                .append("  |  Category: ").append(category.getCode()).append(" (").append(category.getDisplayName()).append(")")
                .append("  |  Target: ").append(localDesktopScript ? "Local Ubuntu Desktop Workstation" : "Remote NAS Host over SSH (administrator)")
                .append('\n');
        if (summaryDescription != null && !summaryDescription.isBlank()) {
            sb.append("Summary: ").append(summaryDescription).append('\n');
        }

        sb.append("\n1. Parsed Filename Convention Tokens (left-to-right):\n");
        if (recognizedTokens.isEmpty()) {
            sb.append("   • (none — runs as unprivileged user with no stdin secrets)\n");
        } else {
            for (ConventionToken tok : recognizedTokens) {
                sb.append("   • ").append(String.format("%-9s", tok.token()))
                        .append(" [").append(tok.shortCategory()).append("] — ")
                        .append(tok.explanation()).append('\n');
            }
        }
        if (!unrecognizedSegments.isEmpty()) {
            sb.append("   • Action / Custom Segments: ").append(String.join(", ", unrecognizedSegments)).append('\n');
        }

        sb.append("\n2. Non-Echoed Stdin Credential Pipeline (setPty=false):\n");
        if (stdinLinesInOrder.isEmpty()) {
            sb.append("   • Stdin closed immediately (EOF) — script requires no piped passwords or LUKS keys.\n");
        } else {
            for (int i = 0; i < stdinLinesInOrder.size(); i++) {
                sb.append("   • Line ").append(i + 1).append(": ").append(stdinLinesInOrder.get(i)).append('\n');
            }
        }

        sb.append("\n3. Injected Universal Environment Variables:\n");
        for (Map.Entry<String, String> entry : injectedEnvironment.entrySet()) {
            sb.append("   • ").append(entry.getKey()).append(" = ").append(entry.getValue()).append('\n');
        }

        sb.append("\n4. Expected Exit Status Codes & Toast Feedback:\n");
        for (String line : expectedStatusCodesAndToasts) {
            sb.append("   • ").append(line).append('\n');
        }
        return sb.toString();
    }
}
