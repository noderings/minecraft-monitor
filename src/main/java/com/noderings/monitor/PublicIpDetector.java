package com.noderings.monitor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * Detects the server's public IPv4 address asynchronously using java.net.http.HttpClient.
 */
public final class PublicIpDetector {

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$"
    );

    private final HttpClient httpClient;
    private final List<String> endpoints;
    private final String userAgent;

    public PublicIpDetector(HttpClient httpClient, List<String> endpoints, String userAgent) {
        this.httpClient = httpClient;
        this.endpoints = (endpoints == null || endpoints.isEmpty())
                ? PluginConfig.DEFAULT_IP_ENDPOINTS
                : List.copyOf(endpoints);
        this.userAgent = userAgent;
    }

    public static boolean isValidIpv4(String value) {
        return value != null && IPV4_PATTERN.matcher(value.trim()).matches();
    }

    public CompletableFuture<String> detectIpv4() {
        return tryEndpoint(0);
    }

    private CompletableFuture<String> tryEndpoint(int index) {
        if (index >= endpoints.size()) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Could not detect public IPv4 from any configured endpoint.")
            );
        }
        String endpoint = endpoints.get(index);
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(5))
                    .header("User-Agent", userAgent)
                    .header("Accept", "text/plain")
                    .GET()
                    .build();
        } catch (IllegalArgumentException ex) {
            return tryEndpoint(index + 1);
        }

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() >= 200 && response.statusCode() < 300) {
                        String candidate = response.body() == null ? "" : response.body().trim();
                        if (isValidIpv4(candidate)) {
                            return CompletableFuture.completedFuture(candidate);
                        }
                    }
                    return tryEndpoint(index + 1);
                })
                .exceptionallyCompose(err -> tryEndpoint(index + 1));
    }
}
