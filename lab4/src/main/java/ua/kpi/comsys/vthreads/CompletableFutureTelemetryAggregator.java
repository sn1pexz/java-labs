package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class CompletableFutureTelemetryAggregator implements NetworkTelemetryAggregator, AutoCloseable {

    private final ScheduledThreadPoolExecutor scheduler;
    private final ReplicaSimulator.AsyncReplicaClient replicaClient;

    public CompletableFutureTelemetryAggregator() {
        this(Math.max(2, Runtime.getRuntime().availableProcessors()), ReplicaSimulator::queryAsync);
    }

    public CompletableFutureTelemetryAggregator(int schedulerThreads) {
        this(schedulerThreads, ReplicaSimulator::queryAsync);
    }

    CompletableFutureTelemetryAggregator(int schedulerThreads, ReplicaSimulator.AsyncReplicaClient replicaClient) {
        if (schedulerThreads <= 0) {
            throw new IllegalArgumentException("schedulerThreads must be greater than 0");
        }
        this.replicaClient = Objects.requireNonNull(replicaClient, "replicaClient cannot be null");
        this.scheduler = new ScheduledThreadPoolExecutor(
                schedulerThreads,
                namedDaemonThreadFactory("cf-telemetry-scheduler-")
        );
        this.scheduler.setRemoveOnCancelPolicy(true);
    }

    @Override
    public TelemetryReport fetchFastestMetric(SensorQuery query) {
        try {
            return fetchFastestMetricAsync(query).join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof TelemetryAggregationException aggregationException) {
                throw aggregationException;
            }
            if (cause instanceof IllegalArgumentException illegalArgumentException) {
                throw illegalArgumentException;
            }
            throw new TelemetryAggregationException("Failed to fetch telemetry for " + query.deviceId(), cause);
        }
    }

    public CompletableFuture<TelemetryReport> fetchFastestMetricAsync(SensorQuery query) {
        SensorQueryValidator.validate(query);
        long startNanos = System.nanoTime();

        CompletableFuture<SensorPing> fastestFuture = new CompletableFuture<>();
        List<CompletableFuture<SensorPing>> replicaFutures = ReplicaSimulator.REPLICA_NODES.stream()
                .map(node -> launchReplicaSafely(node, query))
                .toList();

        AtomicBoolean won = new AtomicBoolean(false);
        AtomicInteger remaining = new AtomicInteger(replicaFutures.size());
        AtomicReference<Throwable> lastError = new AtomicReference<>();

        for (CompletableFuture<SensorPing> future : replicaFutures) {
            future.whenComplete((ping, ex) -> {
                if (ex == null && ping != null) {
                    if (won.compareAndSet(false, true)) {
                        for (CompletableFuture<SensorPing> other : replicaFutures) {
                            if (other != future) {
                                other.cancel(true);
                            }
                        }
                        fastestFuture.complete(ping);
                    }
                } else {
                    Throwable cause = (ex instanceof CompletionException ce && ce.getCause() != null)
                            ? ce.getCause()
                            : ex;
                    lastError.set(cause);
                    if (remaining.decrementAndGet() == 0 && won.compareAndSet(false, true)) {
                        fastestFuture.completeExceptionally(
                                new TelemetryAggregationException(
                                        "All replicas failed for device " + query.deviceId(), lastError.get()));
                    }
                }
            });
        }

        return fastestFuture.thenApply(fastest -> {
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new TelemetryReport(ReplicaSimulator.generateTraceId(), query, fastest, latencyMs);
        });
    }

    private CompletableFuture<SensorPing> launchReplicaSafely(String node, SensorQuery query) {
        try {
            return replicaClient.queryAsync(node, query, scheduler);
        } catch (Throwable ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static ThreadFactory namedDaemonThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}
