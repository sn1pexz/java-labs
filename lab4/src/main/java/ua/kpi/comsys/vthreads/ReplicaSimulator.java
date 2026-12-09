package ua.kpi.comsys.vthreads;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

public final class ReplicaSimulator {

    public static final List<String> REPLICA_NODES = List.of("Replica-A", "Replica-B", "Replica-C");
    public static final long MIN_DELAY_MS = 100L;
    public static final long MAX_DELAY_MS = 600L;

    @FunctionalInterface
    public interface BlockingReplicaClient {
        SensorPing query(String replicaNode, SensorQuery query) throws InterruptedException;
    }

    @FunctionalInterface
    public interface AsyncReplicaClient {
        CompletableFuture<SensorPing> queryAsync(
                String replicaNode,
                SensorQuery query,
                ScheduledExecutorService scheduler
        );
    }

    private ReplicaSimulator() {
    }

    public static String generateTraceId() {
        return "TRACE-IOT-" + UUID.randomUUID();
    }

    public static long randomDelayMs() {
        return ThreadLocalRandom.current().nextLong(MIN_DELAY_MS, MAX_DELAY_MS + 1);
    }

    public static double generateMetricValue(String metricType) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return switch (metricType) {
            case "TEMPERATURE" -> random.nextDouble(-40.0, 85.0);
            case "HUMIDITY" -> random.nextDouble(0.0, 100.0);
            case "PRESSURE" -> random.nextDouble(900.0, 1100.0);
            case "VOLTAGE" -> random.nextDouble(3.0, 24.0);
            default -> throw new IllegalArgumentException("Unsupported metricType: " + metricType);
        };
    }

    public static SensorPing queryBlocking(String replicaNode, SensorQuery query) throws InterruptedException {
        Thread.sleep(randomDelayMs());
        return new SensorPing(
                query.deviceId(),
                replicaNode,
                generateMetricValue(query.metricType()),
                Instant.now()
        );
    }

    public static CompletableFuture<SensorPing> queryAsync(
            String replicaNode,
            SensorQuery query,
            ScheduledExecutorService scheduler
    ) {
        CompletableFuture<SensorPing> future = new CompletableFuture<>();
        ScheduledFuture<?> scheduled = scheduler.schedule(() -> {
            if (!future.isDone()) {
                try {
                    SensorPing ping = new SensorPing(
                            query.deviceId(),
                            replicaNode,
                            generateMetricValue(query.metricType()),
                            Instant.now()
                    );
                    future.complete(ping);
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        }, randomDelayMs(), TimeUnit.MILLISECONDS);

        future.whenComplete((result, ex) -> {
            if (future.isCancelled()) {
                scheduled.cancel(false);
            }
        });
        return future;
    }
}
