package com.earthtoernie.nas.runner.ubuntu;

import com.earthtoernie.nas.runner.config.RunnerProfileConfig;
import com.earthtoernie.nas.runner.model.ConventionToken;
import com.earthtoernie.nas.runner.model.RemoteScriptDescriptor;
import com.earthtoernie.nas.runner.model.ScriptCategory;
import com.earthtoernie.nas.runner.model.ScriptDescriptionReport;
import com.earthtoernie.nas.runner.model.TargetDrive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Parses filename convention tokens (e.g. {@code 20_isadmin_hddkey1_hddsn1_hddsn2_hddkey2__unlock-all-drives.sh}),
 * optional {@code # @name:} / {@code # @description:} header comments, and {@code @NAS_STATUS:} trailers,
 * and powers the interactive {@code Describe} filename decoder.
 */
public final class ScriptHeaderParser {

    public static final String STATUS_PREFIX = "@NAS_STATUS:";

    private ScriptHeaderParser() {}

    public record ParsedStatusLine(int code, String outcome, String message) {}

    private record ParsedFilename(
            boolean hiddenHelper,
            int order,
            List<ConventionToken> tokens,
            List<String> unknownPrefixTokens,
            String actionSlug
    ) {}

    public static Optional<RemoteScriptDescriptor> parseDescriptor(
            String remotePath,
            String fileName,
            String scriptText
    ) {
        if (fileName == null || fileName.isBlank()) {
            return Optional.empty();
        }
        String baseName = extractBaseName(fileName);
        if (baseName.startsWith("_") || !baseName.endsWith(".sh")) {
            return Optional.empty();
        }

        ParsedFilename fn = parseFilenameTokens(baseName);
        Map<String, String> commentTags = parseOptionalCommentTags(scriptText);

        // Skip non-convention scripts that neither carry filename tokens nor @name/@NAS-SCRIPT-META
        if (fn.tokens().isEmpty() && commentTags.isEmpty() && !baseName.contains("__")) {
            return Optional.empty();
        }

        List<ConventionToken> tokens = fn.tokens();
        List<ConventionToken> luksKeyOrder = new ArrayList<>(
                tokens.stream().filter(ConventionToken::isLuksKeyToken).toList());
        if (luksKeyOrder.isEmpty() && parseBool(commentTags.get("needs_luks"))) {
            luksKeyOrder.add(ConventionToken.HDDKEY1);
        }

        boolean needsSudo = tokens.contains(ConventionToken.ISADMIN) || parseBool(commentTags.get("needs_sudo"));
        boolean needsLuks = !luksKeyOrder.isEmpty();
        boolean confirm = tokens.contains(ConventionToken.CONFIRM) || parseBool(commentTags.get("confirm"));
        boolean localExec = tokens.contains(ConventionToken.LOCAL);

        int order = commentTags.containsKey("order")
                ? parseIntOr(commentTags.get("order"), fn.order())
                : fn.order();

        TargetDrive targetDrive = commentTags.containsKey("target_drive")
                ? TargetDrive.fromHeader(commentTags.get("target_drive"))
                : inferTargetDrive(tokens);

        ScriptCategory category = commentTags.containsKey("category")
                ? ScriptCategory.fromHeader(commentTags.get("category"))
                : inferCategoryFromSlug(fn.actionSlug(), tokens);

        String actionSlug = fn.actionSlug().isBlank() ? baseName.replace(".sh", "") : fn.actionSlug();
        String id = commentTags.getOrDefault("id", actionSlug.toLowerCase(Locale.ROOT).replace('_', '-'));
        String name = commentTags.getOrDefault("name", humanizeSlug(actionSlug));
        String description = commentTags.getOrDefault("description",
                autoDescribeSummary(category, tokens, localExec, actionSlug));

        Set<String> reqEnv = new LinkedHashSet<>();
        if (tokens.contains(ConventionToken.HDDSN1)) {
            reqEnv.add("HDD_SN1");
            reqEnv.add("HDD_MAPPER1");
            reqEnv.add("HDD_MOUNT1");
        }
        if (tokens.contains(ConventionToken.HDDSN2)) {
            reqEnv.add("HDD_SN2");
            reqEnv.add("HDD_MAPPER2");
            reqEnv.add("HDD_MOUNT2");
        }
        if (tokens.contains(ConventionToken.SMBUSER)) {
            reqEnv.add("SMB_USER");
        }
        String extraEnv = commentTags.getOrDefault("requires_env", "");
        if (!extraEnv.isBlank()) {
            Arrays.stream(extraEnv.split(","))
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
                localExec,
                tokens,
                luksKeyOrder,
                List.copyOf(reqEnv),
                remotePath,
                baseName
        ));
    }

    /**
     * Interactive "Describe" decoder: explains every convention token, stdin secret line,
     * environment variable, and confirmation status code for any real or user-entered filename.
     */
    public static ScriptDescriptionReport describeFilename(
            String rawFileNameOrTokenString,
            String optionalScriptText,
            RunnerProfileConfig profile
    ) {
        RunnerProfileConfig effProfile = profile != null ? profile : RunnerProfileConfig.defaults();
        String baseName = extractBaseName(rawFileNameOrTokenString == null ? "" : rawFileNameOrTokenString.trim());
        if (baseName.isEmpty()) {
            baseName = "isadmin_hddkey1_hddsn1__example-script.sh";
        }
        if (!baseName.endsWith(".sh") && !baseName.startsWith("_")) {
            baseName = baseName + ".sh";
        }

        if (baseName.startsWith("_")) {
            return new ScriptDescriptionReport(
                    baseName,
                    true,
                    100,
                    "",
                    baseName,
                    ScriptCategory.STATUS,
                    TargetDrive.NONE,
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    Map.of(),
                    List.of(),
                    "Shared bash helper library ignored by Script Runner menu."
            );
        }

        ParsedFilename fn = parseFilenameTokens(baseName);
        Map<String, String> tags = parseOptionalCommentTags(optionalScriptText);
        List<ConventionToken> tokens = fn.tokens();

        ScriptCategory category = tags.containsKey("category")
                ? ScriptCategory.fromHeader(tags.get("category"))
                : inferCategoryFromSlug(fn.actionSlug(), tokens);
        TargetDrive targetDrive = inferTargetDrive(tokens);
        boolean local = tokens.contains(ConventionToken.LOCAL);

        String slug = fn.actionSlug().isBlank() ? "custom-action" : fn.actionSlug();
        String displayName = tags.getOrDefault("name", humanizeSlug(slug));
        String summary = tags.getOrDefault("description", autoDescribeSummary(category, tokens, local, slug));

        List<String> stdinLines = new ArrayList<>();
        if (tokens.contains(ConventionToken.ISADMIN)) {
            stdinLines.add("<administrator SSH password>  (consumed by 'sudo -S -p \"\"' for root elevation)");
        }
        for (ConventionToken tok : tokens) {
            if (tok == ConventionToken.HDDKEY1) {
                stdinLines.add("<Drive 1 LUKS passphrase>     (token 'hddkey1' -> unlocks HDD_SN1 / "
                        + effProfile.dataDriveMapper() + " from GNOME Keyring)");
            } else if (tok == ConventionToken.HDDKEY2) {
                stdinLines.add("<Drive 2 LUKS passphrase>     (token 'hddkey2' -> unlocks HDD_SN2 / "
                        + effProfile.backupDriveMapper() + " from GNOME Keyring)");
            }
        }

        Map<String, String> envPreview = new LinkedHashMap<>();
        envPreview.put("NAS_RUNNER_PROTOCOL", "1");
        if (tokens.contains(ConventionToken.HDDSN1)) {
            envPreview.put("HDD_SN1 (NAS_DATA_DRIVE)", effProfile.dataDriveDevice());
            envPreview.put("HDD_MAPPER1 (NAS_DATA_MAPPER)", effProfile.dataDriveMapper());
            envPreview.put("HDD_MOUNT1 (NAS_DATA_MOUNT)", effProfile.dataDriveMount());
        }
        if (tokens.contains(ConventionToken.HDDSN2)) {
            envPreview.put("HDD_SN2 (NAS_BACKUP_DRIVE)", effProfile.backupDriveDevice());
            envPreview.put("HDD_MAPPER2 (NAS_BACKUP_MAPPER)", effProfile.backupDriveMapper());
            envPreview.put("HDD_MOUNT2 (NAS_BACKUP_MOUNT)", effProfile.backupDriveMount());
        }
        if (tokens.contains(ConventionToken.SMBUSER)) {
            envPreview.put("SMB_USER (NAS_SAMBA_USER)", effProfile.sambaUser());
        }

        List<String> expectedCodes = switch (category) {
            case UNLOCK -> List.of(
                    "Code 10 (OK_UNLOCKED)         -> Green Toast: 'Drive Unlocked & Mounted' (verified mapper + mountpoint)",
                    "Code 11 (OK_ALREADY_UNLOCKED) -> Info Toast:  'Already Unlocked & Mounted'",
                    "Code 21 / 22 / 23             -> Red Toast:   Device missing (21), LUKS key failed (22), or mount error (23)"
            );
            case LOCK -> List.of(
                    "Code 12 (OK_LOCKED)           -> Amber Toast: 'Drive Unmounted & Locked' (verified unmounted + luksClose)",
                    "Code 13 (OK_ALREADY_LOCKED)   -> Info Toast:  'Drive Already Locked'",
                    "Code 23 (ERR_MOUNT_OR_BUSY)   -> Red Toast:   Mountpoint busy (open SMB shares or shells)"
            );
            case SYNC -> List.of(
                    "Code 14 (OK_SYNCED)           -> Teal Toast:  'Rsync Backup Completed'",
                    "Code 24 (ERR_PREREQ_NOT_MOUNTED) -> Red Toast: Safety guard aborted sync because a drive is unmounted",
                    "Code 25 (ERR_SYNC_FAILED)     -> Red Toast:   rsync transfer/I/O error"
            );
            case STATUS -> List.of(
                    "Code 0 (OK_GENERIC)           -> Info Toast:  'Script Completed'",
                    "Non-zero                      -> Red Toast:   'Script Failed'"
            );
        };

        return new ScriptDescriptionReport(
                baseName,
                false,
                fn.order(),
                slug,
                displayName,
                category,
                targetDrive,
                local,
                tokens,
                fn.unknownPrefixTokens(),
                stdinLines,
                envPreview,
                expectedCodes,
                summary
        );
    }

    private static ParsedFilename parseFilenameTokens(String baseName) {
        String stem = baseName.endsWith(".sh") ? baseName.substring(0, baseName.length() - 3) : baseName;
        int order = 100;
        List<ConventionToken> tokens = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        String actionSlug;

        int dblIdx = stem.indexOf("__");
        if (dblIdx >= 0) {
            String prefixPart = stem.substring(0, dblIdx);
            actionSlug = stem.substring(dblIdx + 2);
            String[] segs = prefixPart.split("_");
            for (int i = 0; i < segs.length; i++) {
                String seg = segs[i].trim();
                if (seg.isEmpty()) continue;
                if (i == 0 && isDigits(seg)) {
                    order = parseIntOr(seg, 100);
                    continue;
                }
                Optional<ConventionToken> tok = ConventionToken.fromSegment(seg);
                if (tok.isPresent()) {
                    if (!tokens.contains(tok.get())) {
                        tokens.add(tok.get());
                    }
                } else {
                    unknown.add(seg);
                }
            }
        } else {
            String[] segs = stem.split("_");
            List<String> actionParts = new ArrayList<>();
            boolean stillInLeadingTokens = true;
            for (int i = 0; i < segs.length; i++) {
                String seg = segs[i].trim();
                if (seg.isEmpty()) continue;
                if (i == 0 && isDigits(seg)) {
                    order = parseIntOr(seg, 100);
                    continue;
                }
                Optional<ConventionToken> tok = ConventionToken.fromSegment(seg);
                if (stillInLeadingTokens && tok.isPresent()) {
                    if (!tokens.contains(tok.get())) {
                        tokens.add(tok.get());
                    }
                } else {
                    stillInLeadingTokens = false;
                    actionParts.add(seg);
                }
            }
            actionSlug = String.join("-", actionParts);
        }
        return new ParsedFilename(false, order, List.copyOf(tokens), List.copyOf(unknown), actionSlug);
    }

    private static Map<String, String> parseOptionalCommentTags(String scriptText) {
        Map<String, String> tags = new LinkedHashMap<>();
        if (scriptText == null || scriptText.isBlank()) {
            return tags;
        }
        int checked = 0;
        for (String rawLine : scriptText.lines().toList()) {
            if (++checked > 35) break;
            String line = rawLine.trim();
            if (line.startsWith("#!")) continue;
            if (!line.startsWith("#")) {
                if (!line.isEmpty()) break;
                continue;
            }
            String body = line.substring(1).trim();
            if (!body.startsWith("@")) continue;
            int colon = body.indexOf(':');
            if (colon <= 1) continue;
            String k = body.substring(1, colon).trim().toLowerCase(Locale.ROOT);
            String v = body.substring(colon + 1).trim();
            tags.put(k, v);
        }
        return tags;
    }

    private static TargetDrive inferTargetDrive(List<ConventionToken> tokens) {
        boolean d1 = tokens.contains(ConventionToken.HDDSN1) || tokens.contains(ConventionToken.HDDKEY1);
        boolean d2 = tokens.contains(ConventionToken.HDDSN2) || tokens.contains(ConventionToken.HDDKEY2);
        if (d1 && d2) return TargetDrive.ALL;
        if (d1) return TargetDrive.NAS_DATA;
        if (d2) return TargetDrive.NAS_BACKUP;
        return TargetDrive.NONE;
    }

    private static ScriptCategory inferCategoryFromSlug(String slug, List<ConventionToken> tokens) {
        String s = (slug == null ? "" : slug).toLowerCase(Locale.ROOT);
        if (s.contains("unmount") || s.contains("umount") || s.startsWith("lock") || s.contains("-lock")) {
            return ScriptCategory.LOCK;
        }
        if (s.contains("unlock") || s.startsWith("mount") || s.contains("-mount")) {
            return ScriptCategory.UNLOCK;
        }
        if (s.contains("rsync") || s.contains("sync") || s.contains("backup")) {
            return ScriptCategory.SYNC;
        }
        if (tokens.contains(ConventionToken.HDDKEY1) || tokens.contains(ConventionToken.HDDKEY2)) {
            return ScriptCategory.UNLOCK;
        }
        return ScriptCategory.STATUS;
    }

    private static String humanizeSlug(String slug) {
        if (slug == null || slug.isBlank()) {
            return "Custom Script";
        }
        String[] words = slug.replace('_', '-').split("-");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            if ("smb".equalsIgnoreCase(w) || "nas".equalsIgnoreCase(w)) {
                sb.append(w.toUpperCase(Locale.ROOT));
            } else {
                sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return sb.isEmpty() ? slug : sb.toString();
    }

    private static String autoDescribeSummary(
            ScriptCategory cat,
            List<ConventionToken> tokens,
            boolean local,
            String slug
    ) {
        String where = local ? "on local desktop workstation" : "on remote NAS host";
        String tokenList = tokens.isEmpty()
                ? "no special tokens"
                : "tokens [" + String.join(", ", tokens.stream().map(ConventionToken::token).toList()) + "]";
        return cat.getDisplayName() + " ('" + slug + "') " + where + " using " + tokenList + ".";
    }

    private static String extractBaseName(String pathOrName) {
        int slash = Math.max(pathOrName.lastIndexOf('/'), pathOrName.lastIndexOf('\\'));
        return slash >= 0 ? pathOrName.substring(slash + 1) : pathOrName;
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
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
