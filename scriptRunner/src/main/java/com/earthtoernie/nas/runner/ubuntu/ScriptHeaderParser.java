package com.earthtoernie.nas.runner.ubuntu;

import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptCategory;
import com.earthtoernie.nas.runner.model.TargetDrive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Parses {@code # --- @NAS-SCRIPT-META ---} headers and {@code @NAS_STATUS:} execution trailers.
 */
public final class ScriptHeaderParser {

    public static final String META_START = "@NAS-SCRIPT-META";
    public static final String META_END = "@END-NAS-SCRIPT-META";
    public static final String STATUS_PREFIX = "@NAS_STATUS:";

    private ScriptHeaderParser() {}

    public record ParsedStatusLine(int code, String outcome, String message) {}

    public static Optional<RemoteScriptDescriptor> parseDescriptor(
            String remotePath,
            String fileName,
            String scriptText
    ) {
        if (scriptText == null || !scriptText.contains(META_START)) {
            return Optional.empty();
        }
        Map<String, String> tags = new LinkedHashMap<>();
        boolean inBlock = false;
        for (String rawLine : scriptText.lines().toList()) {
            String line = rawLine.trim();
            if (!inBlock) {
                if (line.startsWith("#") && line.contains(META_START)) {
                    inBlock = true;
                }
                continue;
            }
            if (line.startsWith("#") && line.contains(META_END)) {
                break;
            }
            if (!line.startsWith("#")) {
                break;
            }
            String body = line.substring(1).trim();
            if (!body.startsWith("@")) {
                continue;
            }
            int colon = body.indexOf(':');
            if (colon <= 1) {
                continue;
            }
            String key = body.substring(1, colon).trim().toLowerCase(Locale.ROOT);
            String val = body.substring(colon + 1).trim();
            tags.put(key, val);
        }

        if (tags.isEmpty()) {
            return Optional.empty();
        }

        String id = tags.getOrDefault("id", fileName.replace(".sh", ""));
        String name = tags.getOrDefault("name", fileName);
        ScriptCategory category = ScriptCategory.fromHeader(tags.get("category"));
        int order = parseIntOr(tags.get("order"), 100);
        TargetDrive targetDrive = TargetDrive.fromHeader(tags.get("target_drive"));
        String description = tags.getOrDefault("description", "");
        boolean needsSudo = parseBool(tags.get("needs_sudo"));
        boolean needsLuks = parseBool(tags.get("needs_luks"));
        boolean confirm = parseBool(tags.get("confirm"));

        List<String> reqEnv = new ArrayList<>();
        String rawEnv = tags.getOrDefault("requires_env", "");
        if (!rawEnv.isBlank()) {
            Arrays.stream(rawEnv.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(reqEnv::add);
        }

        return Optional.of(new RemoteScriptDescriptor(
                id,
                name,
                category,
                order,
                targetDrive,
                description,
                needsSudo,
                needsLuks,
                confirm,
                reqEnv,
                remotePath,
                fileName
        ));
    }

    public static Optional<ParsedStatusLine> parseStatusTrailer(String output) {
        if (output == null || !output.contains(STATUS_PREFIX)) {
            return Optional.empty();
        }
        ParsedStatusLine last = null;
        for (String rawLine : output.lines().toList()) {
            int idx = rawLine.indexOf(STATUS_PREFIX);
            if (idx < 0) {
                continue;
            }
            String payload = rawLine.substring(idx + STATUS_PREFIX.length()).trim();
            int code = -1;
            String outcome = "";
            String message = "";
            for (String part : payload.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();
                switch (k) {
                    case "code" -> code = parseIntOr(v, -1);
                    case "outcome" -> outcome = v;
                    case "message" -> message = v;
                }
            }
            if (code >= 0) {
                last = new ParsedStatusLine(code, outcome, message);
            }
        }
        return Optional.ofNullable(last);
    }

    private static int parseIntOr(String s, int fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean parseBool(String s) {
        return s != null && ("true".equalsIgnoreCase(s.trim()) || "yes".equalsIgnoreCase(s.trim()) || "1".equals(s.trim()));
    }
}
