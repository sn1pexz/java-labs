package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class VirtualThreadsTelemetryAggregator implements NetworkTelemetryAggregator {

    private final ReplicaSimulator.BlockingReplicaClient replicaClient;

    public VirtualThreadsTelemetryAggregator() {
        this(ReplicaSimulator::queryBlocking);
    }

    VirtualThreadsTelemetryAggregator(ReplicaSimulator.BlockingReplicaClient replicaClient) {
        this.replicaClient = Objects.requireNonNull(replicaClient, "replicaClient cannot be null");
    }

    @Override
    public TelemetryReport fetchFastestMetric(SensorQuery query) {
        SensorQueryValidator.validate(query);
        long startNanos = System.nanoTime();

        List<Callable<SensorPing>> tasks = ReplicaSimulator.REPLICA_NODES.stream()
                .<Callable<SensorPing>>map(node -> () -> replicaClient.query(node, query))
                .toList();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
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
}
