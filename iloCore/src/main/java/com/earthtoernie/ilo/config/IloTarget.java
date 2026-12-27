package com.earthtoernie.ilo.config;

import java.net.URI;

/**
 * Parses and normalizes a user-supplied HPE iLO Connection URL or hostname so that
 * Redfish HTTPS requests get a clean {@code https://host[:port]} base URL while
 * SSH VSP connections always receive a bare hostname or IP address.
 */
public record IloTarget(
        String rawInput,
        String redfishBaseUrl,
        String sshHost,
        int httpsPort
) {
    public static IloTarget parse(String input) {
        String trimmed = input == null ? "" : input.trim();
        if (trimmed.isEmpty()) {
            return new IloTarget("", "", "", 443);
        }

        String withScheme = trimmed;
        if (!trimmed.contains("://")) {
            withScheme = "https://" + trimmed;
        } else if (trimmed.regionMatches(true, 0, "http://", 0, "http://".length())) {
            // HPE iLO Redfish API requires HTTPS; upgrade http:// inputs transparently
            withScheme = "https://" + trimmed.substring("http://".length());
        } else if (trimmed.regionMatches(true, 0, "ssh://", 0, "ssh://".length())) {
            withScheme = "https://" + trimmed.substring("ssh://".length());
        }

        // Strip any URL fragment or query before URI parsing
        int hashIdx = withScheme.indexOf('#');
        if (hashIdx >= 0) {
            withScheme = withScheme.substring(0, hashIdx);
        }
        int queryIdx = withScheme.indexOf('?');
        if (queryIdx >= 0) {
            withScheme = withScheme.substring(0, queryIdx);
        }

        try {
            URI uri = URI.create(withScheme);
            String host = uri.getHost();
            int port = uri.getPort();

            if (host != null && !host.isBlank()) {
                // JSch expects IPv6 literals without brackets, while URLs require brackets
                String cleanSshHost = (host.startsWith("[") && host.endsWith("]"))
                        ? host.substring(1, host.length() - 1)
                        : host;
                String urlHost = cleanSshHost.contains(":") ? "[" + cleanSshHost + "]" : cleanSshHost;
                String baseUrl = (port > 0 && port != 443)
                        ? "https://" + urlHost + ":" + port
                        : "https://" + urlHost;
                return new IloTarget(trimmed, baseUrl, cleanSshHost, port > 0 ? port : 443);
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to manual cleanup below
        }

        // Fallback cleanup for unusual host strings (e.g. underscores in local DNS names)
        String rest = withScheme;
        int schemeSep = rest.indexOf("://");
        if (schemeSep >= 0) {
            rest = rest.substring(schemeSep + 3);
        }
        int slashIdx = rest.indexOf('/');
        if (slashIdx >= 0) {
            rest = rest.substring(0, slashIdx);
        }
        int atIdx = rest.lastIndexOf('@');
        if (atIdx >= 0) {
            rest = rest.substring(atIdx + 1);
        }

        String hostPart = rest;
        int port = 443;
        if (rest.startsWith("[")) {
            int closeBracket = rest.indexOf(']');
            if (closeBracket > 0) {
                hostPart = rest.substring(1, closeBracket);
                if (closeBracket + 1 < rest.length() && rest.charAt(closeBracket + 1) == ':') {
                    port = parsePortOrDefault(rest.substring(closeBracket + 2), 443);
                }
            }
        } else {
            int firstColon = rest.indexOf(':');
            int lastColon = rest.lastIndexOf(':');
            if (firstColon > 0 && firstColon == lastColon) {
                hostPart = rest.substring(0, firstColon);
                port = parsePortOrDefault(rest.substring(firstColon + 1), 443);
            }
        }

        String urlHost = hostPart.contains(":") ? "[" + hostPart + "]" : hostPart;
        String baseUrl = (port > 0 && port != 443)
                ? "https://" + urlHost + ":" + port
                : "https://" + urlHost;
        return new IloTarget(trimmed, baseUrl, hostPart, port);
    }

    public boolean isEmpty() {
        return sshHost == null || sshHost.isBlank();
    }

    private static int parsePortOrDefault(String portText, int fallback) {
        try {
            int parsed = Integer.parseInt(portText.trim());
            return (parsed > 0 && parsed <= 65535) ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
