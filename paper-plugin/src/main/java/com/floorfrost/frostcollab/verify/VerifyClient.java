package com.floorfrost.frostcollab.verify;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Asynchronous client for querying the Frost Verify API without blocking the server main thread.
 */
public final class VerifyClient {
    public record VerifyResult(boolean verified, String launcherVersion) {
        public static final VerifyResult UNVERIFIED = new VerifyResult(false, "");
    }

    private final HttpClient httpClient;
    private final Logger logger;
    private volatile String apiUrl;
    private volatile String serverApiKey;
    private volatile String ipHashSalt;
    private volatile boolean sendIpHashOnly;
    private volatile int timeoutMs;

    public VerifyClient(
        Logger logger,
        String apiUrl,
        String serverApiKey,
        String ipHashSalt,
        boolean sendIpHashOnly,
        int timeoutMs
    ) {
        this.logger = logger;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
            .build();
        configure(apiUrl, serverApiKey, ipHashSalt, sendIpHashOnly, timeoutMs);
    }

    public void configure(
        String apiUrl,
        String serverApiKey,
        String ipHashSalt,
        boolean sendIpHashOnly,
        int timeoutMs
    ) {
        this.apiUrl = (apiUrl == null ? "" : apiUrl.trim()).replaceAll("/+$", "");
        this.serverApiKey = serverApiKey == null ? "" : serverApiKey.trim();
        this.ipHashSalt = ipHashSalt == null ? "" : ipHashSalt.trim();
        this.sendIpHashOnly = sendIpHashOnly;
        this.timeoutMs = Math.max(1000, timeoutMs);
    }

    public boolean isConfigured() {
        return !apiUrl.isEmpty()
            && !apiUrl.contains("your-verify-api.example.com");
    }

    private boolean hasServerApiKey() {
        return !serverApiKey.isEmpty() && !serverApiKey.startsWith("change-me");
    }

    public CompletableFuture<VerifyResult> verifyAsync(String username, InetSocketAddress remoteAddress) {
        if (!isConfigured() || username == null || username.isBlank() || remoteAddress == null) {
            return CompletableFuture.completedFuture(VerifyResult.UNVERIFIED);
        }

        String normalizedIp = normalizeIp(remoteAddress.getAddress());
        if (normalizedIp.isEmpty()) {
            return CompletableFuture.completedFuture(VerifyResult.UNVERIFIED);
        }

        JsonObject body = new JsonObject();
        body.addProperty("username", username.trim());
        if (sendIpHashOnly) {
            body.addProperty("ipHash", hashIp(normalizedIp, ipHashSalt));
        } else {
            body.addProperty("ip", normalizedIp);
        }

        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(apiUrl + "/api/verify"))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            if (hasServerApiKey()) {
                builder.header("Authorization", "Bearer " + serverApiKey);
            }
            request = builder.build();
        } catch (IllegalArgumentException ex) {
            logger.warning("Invalid verify-api.url configured: " + ex.getMessage());
            return CompletableFuture.completedFuture(VerifyResult.UNVERIFIED);
        }

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            .thenApply(response -> {
                if (response.statusCode() != 200) {
                    if (response.statusCode() == 401) {
                        logger.warning("Frost verify API rejected server-api-key (HTTP 401).");
                    }
                    return VerifyResult.UNVERIFIED;
                }
                JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                boolean verified = json.has("verified") && json.get("verified").getAsBoolean();
                if (!verified) {
                    return VerifyResult.UNVERIFIED;
                }
                String launcherVersion = json.has("launcherVersion") && !json.get("launcherVersion").isJsonNull()
                    ? json.get("launcherVersion").getAsString()
                    : "";
                return new VerifyResult(true, launcherVersion);
            })
            .exceptionally(ex -> {
                logger.fine("Frost verify check failed for " + username + ": " + ex.getMessage());
                return VerifyResult.UNVERIFIED;
            });
    }

    public static String normalizeIp(InetAddress address) {
        if (address == null) {
            return "";
        }
        String raw = address.getHostAddress();
        if (raw == null) {
            return "";
        }
        int zoneIdx = raw.indexOf('%');
        if (zoneIdx >= 0) {
            raw = raw.substring(0, zoneIdx);
        }
        if (raw.startsWith("::ffff:")) {
            raw = raw.substring(7);
        }
        if ("0:0:0:0:0:0:0:1".equals(raw) || "::1".equals(raw)) {
            raw = "127.0.0.1";
        }
        return raw.toLowerCase(Locale.ROOT);
    }

    public static String hashIp(String normalizedIp, String salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((normalizedIp + ":" + salt).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
