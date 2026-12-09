package ua.kpi.comsys.vthreads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class PerformanceBenchmarkMain {

    public static final int DEFAULT_WARMUP_REQUESTS = 1_000;
    public static final int DEFAULT_BENCHMARK_REQUESTS = 10_000;
    public static final int DEFAULT_BENCHMARK_POOL_SIZE = 200;

    private static final List<String> METRIC_TYPES = List.of(
            "TEMPERATURE",
            "HUMIDITY",
            "PRESSURE",
            "VOLTAGE"
    );

    public record BenchmarkResult(
            String strategyName,
            int requestCount,
            long totalTimeMs,
            double throughputOpsPerSec,
            double p50LatencyMs,
            double p95LatencyMs,
            double p99LatencyMs,
            int peakPlatformThreads,
            long heapUsageMb
    ) {
    }

    public static void main(String[] args) throws Exception {
        int poolSize = (args.length >= 1) ? Integer.parseInt(args[0]) : DEFAULT_BENCHMARK_POOL_SIZE;
        int warmupRequests = (args.length >= 2) ? Integer.parseInt(args[1]) : DEFAULT_WARMUP_REQUESTS;
        int benchmarkRequests = (args.length >= 3) ? Integer.parseInt(args[2]) : DEFAULT_BENCHMARK_REQUESTS;

        System.out.printf(Locale.US,
                "=== IoT Network Telemetry Benchmark (Warm-up: %,d | Execution: %,d | ThreadPool size: %d) ===%n%n",
                warmupRequests, benchmarkRequests, poolSize);

        List<SensorQuery> warmupQueries = generateQueries(warmupRequests);
        List<SensorQuery> benchmarkQueries = generateQueries(benchmarkRequests);

        List<BenchmarkResult> results = new ArrayList<>();

        //Virtual Threads
        VirtualThreadsTelemetryAggregator vtAggregator = new VirtualThreadsTelemetryAggregator();
        results.add(benchmarkBlocking(
                "Virtual Threads",
                vtAggregator,
                warmupQueries,
                benchmarkQueries
        ));

        //CompletableFuture (non-blocking reactive chains)
        try (CompletableFutureTelemetryAggregator cfAggregator = new CompletableFutureTelemetryAggregator()) {
            results.add(benchmarkAsync(
                    "CompletableFuture (Async)",
                    cfAggregator,
                    warmupQueries,
                    benchmarkQueries
            ));
        }

        //Classic ThreadPoolExecutor (bounded platform thread pool)
        try (ThreadPoolTelemetryAggregator tpAggregator = new ThreadPoolTelemetryAggregator(poolSize)) {
            results.add(benchmarkBlocking(
                    "ThreadPoolExecutor (" + poolSize + ")",
                    tpAggregator,
                    warmupQueries,
                    benchmarkQueries
            ));
        }

        printSummaryTable(results);
    }

    static BenchmarkResult benchmarkBlocking(
            String name,
            NetworkTelemetryAggregator aggregator,
            List<SensorQuery> warmupQueries,
            List<SensorQuery> benchmarkQueries
    ) throws Exception {
        System.out.printf(Locale.US, "Running [%s] warm-up (%,d requests)...%n", name, warmupQueries.size());
        executeBlockingBatch(aggregator, warmupQueries);

        prepareEnvironmentForMeasurement();
        ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean();
        threadMXBean.resetPeakThreadCount();

        System.out.printf(Locale.US, "Running [%s] benchmark (%,d requests)...%n", name, benchmarkQueries.size());
        long startNanos = System.nanoTime();
        double[] latenciesMs = executeBlockingBatch(aggregator, benchmarkQueries);
        long totalNanos = System.nanoTime() - startNanos;

        long heapUsageMb = currentHeapUsageMb();
        int peakThreads = threadMXBean.getPeakThreadCount();

        BenchmarkResult result = buildResult(name, latenciesMs, totalNanos, peakThreads, heapUsageMb);
        printSingleResult(result);
        return result;
    }

    static BenchmarkResult benchmarkAsync(
            String name,
            CompletableFutureTelemetryAggregator aggregator,
            List<SensorQuery> warmupQueries,
            List<SensorQuery> benchmarkQueries
    ) {
        System.out.printf(Locale.US, "Running [%s] warm-up (%,d requests)...%n", name, warmupQueries.size());
        executeAsyncBatch(aggregator, warmupQueries);

        prepareEnvironmentForMeasurement();
        ThreadMXBean threadMXBean = ManagementFactory.getThreadMXBean();
        threadMXBean.resetPeakThreadCount();

        System.out.printf(Locale.US, "Running [%s] benchmark (%,d requests)...%n", name, benchmarkQueries.size());
        long startNanos = System.nanoTime();
        double[] latenciesMs = executeAsyncBatch(aggregator, benchmarkQueries);
        long totalNanos = System.nanoTime() - startNanos;

        long heapUsageMb = currentHeapUsageMb();
        int peakThreads = threadMXBean.getPeakThreadCount();

        BenchmarkResult result = buildResult(name, latenciesMs, totalNanos, peakThreads, heapUsageMb);
        printSingleResult(result);
        return result;
    }

    private static double[] executeBlockingBatch(
            NetworkTelemetryAggregator aggregator,
            List<SensorQuery> queries
    ) throws InterruptedException, ExecutionException {
        int count = queries.size();
        double[] latenciesMs = new double[count];

        try (ExecutorService driver = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                final int idx = i;
                final SensorQuery query = queries.get(i);
                futures.add(driver.submit(() -> {
                    long reqStart = System.nanoTime();
                    aggregator.fetchFastestMetric(query);
                    latenciesMs[idx] = (System.nanoTime() - reqStart) / 1_000_000.0;
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }
        return latenciesMs;
    }

    private static double[] executeAsyncBatch(
            CompletableFutureTelemetryAggregator aggregator,
            List<SensorQuery> queries
    ) {
        int count = queries.size();
        double[] latenciesMs = new double[count];
        List<CompletableFuture<Void>> futures = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            final int idx = i;
            final long reqStart = System.nanoTime();
            CompletableFuture<Void> future = aggregator.fetchFastestMetricAsync(queries.get(i))
                    .thenAccept(report -> latenciesMs[idx] = (System.nanoTime() - reqStart) / 1_000_000.0);
            futures.add(future);
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return latenciesMs;
    }

    static List<SensorQuery> generateQueries(int count) {
        List<SensorQuery> queries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String deviceId = String.format("DEV-IOT%04d", (i % 1000) + 1);
            String metricType = METRIC_TYPES.get(i % METRIC_TYPES.size());
            queries.add(new SensorQuery(deviceId, metricType));
        }
        return queries;
    }

    static double percentile(double[] sortedValues, double percentile) {
        if (sortedValues.length == 0) {
            return 0.0;
        }
        int index = (int) Math.ceil((percentile / 100.0) * sortedValues.length) - 1;
        int clampedIndex = Math.max(0, Math.min(sortedValues.length - 1, index));
        return sortedValues[clampedIndex];
    }

    private static BenchmarkResult buildResult(
            String name,
            double[] latenciesMs,
            long totalNanos,
            int peakThreads,
            long heapUsageMb
    ) {
        Arrays.sort(latenciesMs);
        long totalTimeMs = totalNanos / 1_000_000L;
        double seconds = Math.max(totalNanos / 1_000_000_000.0, 1e-9);
        double throughput = latenciesMs.length / seconds;

        return new BenchmarkResult(
                name,
                latenciesMs.length,
                totalTimeMs,
                throughput,
                percentile(latenciesMs, 50),
                percentile(latenciesMs, 95),
                percentile(latenciesMs, 99),
                peakThreads,
                heapUsageMb
        );
    }

    private static long currentHeapUsageMb() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
    }

    private static void prepareEnvironmentForMeasurement() {
        System.gc();
        try {
            Thread.sleep(200);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void printSingleResult(BenchmarkResult r) {
        System.out.printf(Locale.US,
                "  -> Done in %,d ms | Throughput: %,.1f ops/sec | p50: %.1f ms | p95: %.1f ms | p99: %.1f ms | Peak OS Threads: %d | Heap: %d MB%n%n",
                r.totalTimeMs(), r.throughputOpsPerSec(),
                r.p50LatencyMs(), r.p95LatencyMs(), r.p99LatencyMs(),
                r.peakPlatformThreads(), r.heapUsageMb());
    }

    private static void printSummaryTable(List<BenchmarkResult> results) {
        System.out.println("=== Comparative Benchmark Report ===");
        System.out.printf(Locale.US,
                "%-28s | %10s | %11s | %8s | %8s | %8s | %12s | %9s%n",
                "Strategy", "Total (ms)", "Throughput", "p50 (ms)", "p95 (ms)", "p99 (ms)", "Peak Threads", "Heap (MB)");
        System.out.println("-".repeat(113));
        for (BenchmarkResult r : results) {
            System.out.printf(Locale.US,
                    "%-28s | %,10d | %,9.1f/s | %8.1f | %8.1f | %8.1f | %12d | %9d%n",
                    r.strategyName(),
                    r.totalTimeMs(),
                    r.throughputOpsPerSec(),
                    r.p50LatencyMs(),
                    r.p95LatencyMs(),
                    r.p99LatencyMs(),
                    r.peakPlatformThreads(),
                    r.heapUsageMb());
        }
    }
}
