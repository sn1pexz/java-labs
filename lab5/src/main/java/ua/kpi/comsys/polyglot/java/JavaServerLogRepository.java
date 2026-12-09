package ua.kpi.comsys.polyglot.java;

import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

public class JavaServerLogRepository {

    public static final long MIN_DELAY_MS = 150L;
    public static final long MAX_DELAY_MS = 250L;

    private final Map<String, Map<Integer, String>> logStore;
    private final long minDelayMs;
    private final long maxDelayMs;

    public JavaServerLogRepository() {
        this(defaultLogStore(), MIN_DELAY_MS, MAX_DELAY_MS);
    }

    public JavaServerLogRepository(Map<String, Map<Integer, String>> logStore, long minDelayMs, long maxDelayMs) {
        Objects.requireNonNull(logStore, "Log store required");
        if (minDelayMs < 0 || maxDelayMs < minDelayMs) {
            throw new IllegalArgumentException("Invalid delay range");
        }
        this.logStore = logStore;
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = maxDelayMs;
    }

    public @Nullable String fetchLogChunk(String serverId, int chunkIndex) {
        Objects.requireNonNull(serverId, "Server ID required");
        simulateIoDelay();
        Map<Integer, String> serverChunks = logStore.get(serverId);
        if (serverChunks == null) {
            return null;
        }
        return serverChunks.get(chunkIndex);
    }

    public String getClusterRegion() {
        return "EU-WEST-COMSYS";
    }

    private void simulateIoDelay() {
        if (maxDelayMs == 0) {
            return;
        }
        long delayMs = (minDelayMs == maxDelayMs)
                ? minDelayMs
                : ThreadLocalRandom.current().nextLong(minDelayMs, maxDelayMs + 1);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static Map<String, Map<Integer, String>> defaultLogStore() {
        return Map.of(
                "srv-node-01", Map.of(
                        0, "INFO Boot complete\nWARN Cache miss on node-01\nERROR Timeout connecting to replica",
                        1, "INFO Healthcheck OK\nINFO Request processed",
                        2, "ERROR Disk I/O failure\nERROR Retry failed\nWARN High latency detected",
                        3, "WARN Memory usage at 85%\nWARN GC pause 320ms",
                        4, "INFO Rebalanced partitions\nERROR Socket closed unexpectedly"
                ),
                "srv-node-02", Map.of(
                        0, "INFO Node ready\nWARN Slow query detected",
                        1, "ERROR Connection refused"
                )
        );
    }
}
