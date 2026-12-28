package com.earthtoernie.ilo.redfish;

import com.earthtoernie.ilo.config.IloTarget;
import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.PowerAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * HPE iLO 5 Redfish HTTPS REST client using Java 25's built-in {@link HttpClient}.
 * Uses Redfish session tokens ({@code X-Auth-Token}) and deletes the session on {@link #close()}.
 */
public class RedfishClient implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(RedfishClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(12);

    private static volatile HttpClient sharedStrictClient;
    private static volatile HttpClient sharedTrustAllClient;

    private final String baseUrl;
    private final HttpClient httpClient;
    private String authToken;
    private String sessionUri;

    public RedfishClient(String host, boolean trustSelfSignedTls) throws RedfishException {
        IloTarget target = IloTarget.parse(host);
        if (target.isEmpty()) {
            throw new RedfishException("iLO Connection URL / Host is empty.");
        }
        this.baseUrl = target.redfishBaseUrl();
        this.httpClient = sharedHttpClient(trustSelfSignedTls);
    }

    public RedfishParser.ServiceRootInfo probeServiceRoot() throws RedfishException {
        String body = get("/redfish/v1/", false);
        try {
            return RedfishParser.parseServiceRoot(body);
        } catch (IOException e) {
            throw new RedfishException("Invalid Redfish service root JSON: " + e.getMessage(), e);
        }
    }

    public void login(String username, String password) throws RedfishException {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new RedfishException("Redfish requires iLO username and password.");
        }
        try {
            String payload = MAPPER.writeValueAsString(Map.of(
                    "UserName", username,
                    "Password", password
            ));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/redfish/v1/SessionService/Sessions/"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("OData-Version", "4.0")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code == 401 || code == 403) {
                throw new RedfishException("iLO Redfish authentication failed (HTTP " + code + "). Check username/password.", code);
            }
            if (code < 200 || code >= 300) {
                String detail = RedfishParser.parseErrorMessage(response.body());
                throw new RedfishException("iLO Redfish login failed (HTTP " + code + ")" + (detail.isEmpty() ? "" : ": " + detail), code);
            }

            this.authToken = response.headers().firstValue("X-Auth-Token")
                    .orElseThrow(() -> new RedfishException("iLO login succeeded but no X-Auth-Token header was returned."));
            this.sessionUri = response.headers().firstValue("Location").orElse(null);
            log.debug("Created Redfish session at {}", sessionUri);
        } catch (RedfishException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RedfishException("Interrupted while connecting to iLO Redfish.", e);
        } catch (IOException e) {
            throw new RedfishException("Unable to reach iLO at " + baseUrl + ": " + e.getMessage(), e);
        }
    }

    public NasStatus fetchStatus() throws RedfishException {
        requireSession();

        CompletableFuture<String> rootFuture = getAsync("/redfish/v1/", false);
        CompletableFuture<String> systemFuture = getAsync("/redfish/v1/Systems/1/", true);
        CompletableFuture<String> thermalFuture = getAsync("/redfish/v1/Chassis/1/Thermal/", true)
                .exceptionally(ex -> {
                    log.debug("Thermal endpoint unavailable: {}", ex.getMessage());
                    return null;
                });
        CompletableFuture<String> powerFuture = getAsync("/redfish/v1/Chassis/1/Power/", true)
                .exceptionally(ex -> {
                    log.debug("Power endpoint unavailable: {}", ex.getMessage());
                    return null;
                });

        String rootBody = unwrapFuture(rootFuture);
        String systemJson = unwrapFuture(systemFuture);
        String thermalJson = thermalFuture.join();
        String powerJson = powerFuture.join();

        try {
            RedfishParser.ServiceRootInfo rootInfo = RedfishParser.parseServiceRoot(rootBody);
            return RedfishParser.parseStatus(rootInfo, systemJson, thermalJson, powerJson, Instant.now());
        } catch (IOException e) {
            throw new RedfishException("Failed to parse iLO Redfish status payload: " + e.getMessage(), e);
        }
    }

    public void sendPowerAction(PowerAction action) throws RedfishException {
        requireSession();
        try {
            String payload = MAPPER.writeValueAsString(Map.of(
                    "ResetType", action.getRedfishResetType()
            ));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/redfish/v1/Systems/1/Actions/ComputerSystem.Reset/"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("OData-Version", "4.0")
                    .header("X-Auth-Token", authToken)
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                String detail = RedfishParser.parseErrorMessage(response.body());
                throw new RedfishException(
                        "Power action '" + action.getDisplayName() + "' failed (HTTP " + code + ")"
                                + (detail.isEmpty() ? "" : ": " + detail),
                        code
                );
            }
            log.info("Redfish power action {} accepted (HTTP {})", action.getRedfishResetType(), code);
        } catch (RedfishException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RedfishException("Interrupted while sending power action.", e);
        } catch (IOException e) {
            throw new RedfishException("Network error sending power action: " + e.getMessage(), e);
        }
    }

    private String get(String path, boolean authenticated) throws RedfishException {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(TIMEOUT)
                    .header("Accept", "application/json")
                    .header("OData-Version", "4.0")
                    .GET();
            if (authenticated) {
                builder.header("X-Auth-Token", authToken);
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                String detail = RedfishParser.parseErrorMessage(response.body());
                throw new RedfishException("GET " + path + " failed (HTTP " + code + ")" + (detail.isEmpty() ? "" : ": " + detail), code);
            }
            return response.body();
        } catch (RedfishException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RedfishException("Interrupted during Redfish request " + path, e);
        } catch (IOException e) {
            throw new RedfishException("Unable to reach " + baseUrl + path + ": " + e.getMessage(), e);
        }
    }

    private CompletableFuture<String> getAsync(String path, boolean authenticated) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(TIMEOUT)
                .header("Accept", "application/json")
                .header("OData-Version", "4.0")
                .GET();
        if (authenticated) {
            builder.header("X-Auth-Token", authToken);
        }
        return httpClient.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    int code = response.statusCode();
                    if (code < 200 || code >= 300) {
                        String detail = RedfishParser.parseErrorMessage(response.body());
                        throw new CompletionException(new RedfishException(
                                "GET " + path + " failed (HTTP " + code + ")" + (detail.isEmpty() ? "" : ": " + detail),
                                code
                        ));
                    }
                    return response.body();
                });
    }

    private String unwrapFuture(CompletableFuture<String> future) throws RedfishException {
        try {
            return future.join();
        } catch (CompletionException ce) {
            Throwable cause = ce.getCause();
            if (cause instanceof RedfishException re) {
                throw re;
            }
            throw new RedfishException("Unable to reach " + baseUrl + ": "
                    + (cause != null ? cause.getMessage() : ce.getMessage()), cause);
        }
    }

    private void requireSession() throws RedfishException {
        if (authToken == null || authToken.isBlank()) {
            throw new RedfishException("No active Redfish session. Call login() first.");
        }
    }

    @Override
    public void close() {
        if (authToken != null && sessionUri != null && !sessionUri.isBlank()) {
            try {
                URI target = sessionUri.startsWith("http")
                        ? URI.create(sessionUri)
                        : URI.create(baseUrl + sessionUri);
                HttpRequest deleteReq = HttpRequest.newBuilder()
                        .uri(target)
                        .timeout(Duration.ofSeconds(5))
                        .header("X-Auth-Token", authToken)
                        .DELETE()
                        .build();
                httpClient.send(deleteReq, HttpResponse.BodyHandlers.discarding());
                log.debug("Closed Redfish session {}", target);
            } catch (Exception e) {
                log.debug("Ignoring error closing Redfish session: {}", e.getMessage());
            } finally {
                authToken = null;
                sessionUri = null;
            }
        }
    }

    private static HttpClient sharedHttpClient(boolean trustSelfSignedTls) throws RedfishException {
        if (trustSelfSignedTls) {
            HttpClient existing = sharedTrustAllClient;
            if (existing != null) {
                return existing;
            }
            synchronized (RedfishClient.class) {
                if (sharedTrustAllClient == null) {
                    sharedTrustAllClient = buildHttpClient(true);
                }
                return sharedTrustAllClient;
            }
        } else {
            HttpClient existing = sharedStrictClient;
            if (existing != null) {
                return existing;
            }
            synchronized (RedfishClient.class) {
                if (sharedStrictClient == null) {
                    sharedStrictClient = buildHttpClient(false);
                }
                return sharedStrictClient;
            }
        }
    }

    private static HttpClient buildHttpClient(boolean trustSelfSignedTls) throws RedfishException {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL);

        if (trustSelfSignedTls) {
            try {
                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, new TrustManager[]{new TrustAllExtendedManager()}, new SecureRandom());
                builder.sslContext(sslContext);
            } catch (GeneralSecurityException e) {
                throw new RedfishException("Failed to initialize TLS context: " + e.getMessage(), e);
            }
        }
        return builder.build();
    }

    private static final class TrustAllExtendedManager extends X509ExtendedTrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {}
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
