package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class ThreadPoolTelemetryAggregator implements NetworkTelemetryAggregator, AutoCloseable {

    public static final int DEFAULT_POOL_SIZE = 10;

    private final ThreadPoolExecutor executor;
    private final ReplicaSimulator.BlockingReplicaClient replicaClient;

    public ThreadPoolTelemetryAggregator() {
        this(DEFAULT_POOL_SIZE, ReplicaSimulator::queryBlocking);
    }

    public ThreadPoolTelemetryAggregator(int poolSize) {
        this(poolSize, ReplicaSimulator::queryBlocking);
    }

    ThreadPoolTelemetryAggregator(int poolSize, ReplicaSimulator.BlockingReplicaClient replicaClient) {
        if (poolSize <= 0) {
            throw new IllegalArgumentException("poolSize must be greater than 0");
        }
        this.replicaClient = Objects.requireNonNull(replicaClient, "replicaClient cannot be null");
        this.executor = new ThreadPoolExecutor(
                poolSize,
                poolSize,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                namedDaemonThreadFactory("platform-telemetry-")
        );
    }

    @Override
    public TelemetryReport fetchFastestMetric(SensorQuery query) {
        SensorQueryValidator.validate(query);
        long startNanos = System.nanoTime();

        List<Callable<SensorPing>> tasks = ReplicaSimulator.REPLICA_NODES.stream()
                .<Callable<SensorPing>>map(node -> () -> replicaClient.query(node, query))
                .toList();

        try {
            SensorPing fastest = executor.invokeAny(tasks);
            long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            return new TelemetryReport(ReplicaSimulator.generateTraceId(), query, fastest, latencyMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TelemetryAggregationException("Interrupted while querying replicas for " + query.deviceId(), ex);
        } catch (ExecutionException ex) {
            throw new TelemetryAggregationException("All replicas failed for device " + query.deviceId(), ex.getCause());
        }
    }

    public int getPoolSize() {
        return executor.getCorePoolSize();
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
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
