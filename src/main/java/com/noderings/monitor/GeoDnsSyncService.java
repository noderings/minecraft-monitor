package com.noderings.monitor;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates public IPv4 detection and NodeRings Free GeoDNS A (+ optional SRV) upserts.
 */
public final class GeoDnsSyncService {

    public enum SyncOutcome {
        UPDATED,
        UNCHANGED,
        DISABLED,
        FAILED
    }

    public record SyncResult(SyncOutcome outcome, String detectedIp, String message) {}

    public record SyncSnapshot(
            String lastDetectedIp,
            String lastSyncedIp,
            Instant lastSyncAt,
            SyncOutcome lastOutcome,
            String lastMessage
    ) {}

    private final PluginConfig.GeoDnsConfig config;
    private final PublicIpDetector ipDetector;
    private final NodeRingsDnsClient dnsClient;

    private final AtomicReference<String> cachedZoneId = new AtomicReference<>();
    private final AtomicReference<String> lastDetectedIp = new AtomicReference<>();
    private final AtomicReference<String> lastSyncedIp = new AtomicReference<>();
    private final AtomicReference<Instant> lastSyncAt = new AtomicReference<>();
    private final AtomicReference<SyncOutcome> lastOutcome = new AtomicReference<>(SyncOutcome.DISABLED);
    private final AtomicReference<String> lastMessage = new AtomicReference<>("Not yet checked");

    public GeoDnsSyncService(
            PluginConfig.GeoDnsConfig config,
            PublicIpDetector ipDetector,
            NodeRingsDnsClient dnsClient
    ) {
        this.config = config;
        this.ipDetector = ipDetector;
        this.dnsClient = dnsClient;
    }

    public SyncSnapshot snapshot() {
        return new SyncSnapshot(
                lastDetectedIp.get(),
                lastSyncedIp.get(),
                lastSyncAt.get(),
                lastOutcome.get(),
                lastMessage.get()
        );
    }

    public String lastDetectedIp() {
        return lastDetectedIp.get();
    }

    public CompletableFuture<SyncResult> sync(boolean force, int serverEffectivePort) {
        return ipDetector.detectIpv4()
                .thenCompose(ip -> {
                    lastDetectedIp.set(ip);
                    if (!config.enabled()) {
                        return CompletableFuture.completedFuture(recordResult(
                                SyncOutcome.DISABLED, ip, "GeoDNS sync is disabled in config.yml"
                        ));
                    }
                    if (!config.isConfigured()) {
                        return CompletableFuture.completedFuture(recordResult(
                                SyncOutcome.FAILED, ip, "GeoDNS enabled but api-token or zone is missing in config.yml"
                        ));
                    }
                    if (!force && ip.equals(lastSyncedIp.get())) {
                        return CompletableFuture.completedFuture(recordResult(
                                SyncOutcome.UNCHANGED, ip, "IP unchanged (" + ip + "); skipped DNS upsert"
                        ));
                    }
                    return resolveZoneIdCached()
                            .thenCompose(zoneId -> upsertRecords(zoneId, ip, serverEffectivePort))
                            .thenApply(v -> {
                                lastSyncedIp.set(ip);
                                String detail = config.srv().enabled()
                                        ? "Updated A (" + config.fqdn() + " -> " + ip + ") and SRV ("
                                        + config.effectiveSrvRecordName() + " -> " + config.srvRdata(serverEffectivePort) + ")"
                                        : "Updated A (" + config.fqdn() + " -> " + ip + ")";
                                return recordResult(SyncOutcome.UPDATED, ip, detail);
                            });
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    return recordResult(
                            SyncOutcome.FAILED,
                            lastDetectedIp.get(),
                            cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName()
                    );
                });
    }

    private CompletableFuture<String> resolveZoneIdCached() {
        String existing = cachedZoneId.get();
        if (existing != null && !existing.isBlank()) {
            return CompletableFuture.completedFuture(existing);
        }
        return dnsClient.resolveZoneId(config.zone())
                .thenApply(zoneId -> {
                    cachedZoneId.set(zoneId);
                    return zoneId;
                });
    }

    private CompletableFuture<Void> upsertRecords(String zoneId, String ip, int serverEffectivePort) {
        NodeRingsDnsClient.DnsRecord aRecord = new NodeRingsDnsClient.DnsRecord(
                config.recordName(),
                "A",
                config.ttl(),
                List.of(ip)
        );

        CompletableFuture<Void> aFuture = dnsClient.upsertRecord(zoneId, aRecord);
        if (!config.srv().enabled()) {
            return aFuture;
        }
        NodeRingsDnsClient.DnsRecord srvRecord = new NodeRingsDnsClient.DnsRecord(
                config.effectiveSrvRecordName(),
                "SRV",
                config.ttl(),
                List.of(config.srvRdata(serverEffectivePort))
        );
        return aFuture.thenCompose(v -> dnsClient.upsertRecord(zoneId, srvRecord));
    }

    private SyncResult recordResult(SyncOutcome outcome, String ip, String message) {
        lastSyncAt.set(Instant.now());
        lastOutcome.set(outcome);
        lastMessage.set(message);
        return new SyncResult(outcome, ip, message);
    }
}
