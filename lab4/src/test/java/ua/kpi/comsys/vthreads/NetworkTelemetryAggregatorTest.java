package ua.kpi.comsys.vthreads;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NetworkTelemetryAggregatorTest {

    private static final SensorQuery VALID_TEMP_QUERY = new SensorQuery("DEV-IOT01", "TEMPERATURE");

    private static void assertValidReport(TelemetryReport report, SensorQuery expectedQuery, double minVal, double maxVal) {
        assertNotNull(report);
        assertNotNull(report.traceId());
        assertTrue(report.traceId().startsWith("TRACE-IOT-"), "traceId should start with TRACE-IOT-");
        assertDoesNotThrow(() -> UUID.fromString(report.traceId().substring("TRACE-IOT-".length())));
        assertEquals(expectedQuery, report.query());
        assertNotNull(report.fastestPing());
        assertEquals(expectedQuery.deviceId(), report.fastestPing().deviceId());
        assertTrue(ReplicaSimulator.REPLICA_NODES.contains(report.fastestPing().replicaNode()));
        assertTrue(report.fastestPing().metricValue() >= minVal && report.fastestPing().metricValue() <= maxVal,
                "metricValue out of expected range: " + report.fastestPing().metricValue());
        assertNotNull(report.fastestPing().timestamp());
        assertTrue(report.totalLatencyMs() >= 0);
    }

    @Nested
    @DisplayName("SensorQueryValidator")
    class ValidatorTests {

        @Test
        @DisplayName("null query throws IllegalArgumentException")
        void nullQuery() {
            assertThrows(IllegalArgumentException.class, () -> SensorQueryValidator.validate(null));
        }

        @Test
        @DisplayName("invalid deviceId formats throw IllegalArgumentException")
        void invalidDeviceIds() {
            List<String> invalidIds = List.of(
                    "", "   ", "IOT01", "DEV-", "DEV-123", "DEV-123456789", "DEV-iot01", "DEV-AB_1"
            );
            assertThrows(IllegalArgumentException.class,
                    () -> SensorQueryValidator.validate(new SensorQuery(null, "TEMPERATURE")));
            for (String id : invalidIds) {
                assertThrows(IllegalArgumentException.class,
                        () -> SensorQueryValidator.validate(new SensorQuery(id, "TEMPERATURE")),
                        "Expected failure for deviceId: " + id);
            }
        }

        @Test
        @DisplayName("valid deviceId boundary lengths pass validation")
        void validDeviceIds() {
            assertDoesNotThrow(() -> SensorQueryValidator.validate(new SensorQuery("DEV-AB12", "TEMPERATURE")));
            assertDoesNotThrow(() -> SensorQueryValidator.validate(new SensorQuery("DEV-SENSOR99", "VOLTAGE")));
        }

        @Test
        @DisplayName("invalid metricType throws IllegalArgumentException")
        void invalidMetricTypes() {
            assertThrows(IllegalArgumentException.class,
                    () -> SensorQueryValidator.validate(new SensorQuery("DEV-IOT01", null)));
            assertThrows(IllegalArgumentException.class,
                    () -> SensorQueryValidator.validate(new SensorQuery("DEV-IOT01", "")));
            assertThrows(IllegalArgumentException.class,
                    () -> SensorQueryValidator.validate(new SensorQuery("DEV-IOT01", "temperature")));
            assertThrows(IllegalArgumentException.class,
                    () -> SensorQueryValidator.validate(new SensorQuery("DEV-IOT01", "CO2")));
        }

        @Test
        @DisplayName("all four allowed metricTypes pass validation")
        void allowedMetricTypes() {
            for (String type : List.of("TEMPERATURE", "HUMIDITY", "PRESSURE", "VOLTAGE")) {
                assertDoesNotThrow(() -> SensorQueryValidator.validate(new SensorQuery("DEV-IOT01", type)));
            }
        }
    }

    @Nested
    @DisplayName("ReplicaSimulator")
    class SimulatorTests {

        @Test
        @DisplayName("generated metric values stay within documented bounds")
        void metricValueRanges() {
            for (int i = 0; i < 100; i++) {
                double temp = ReplicaSimulator.generateMetricValue("TEMPERATURE");
                assertTrue(temp >= -40.0 && temp <= 85.0);

                double hum = ReplicaSimulator.generateMetricValue("HUMIDITY");
                assertTrue(hum >= 0.0 && hum <= 100.0);

                double press = ReplicaSimulator.generateMetricValue("PRESSURE");
                assertTrue(press >= 900.0 && press <= 1100.0);

                double volt = ReplicaSimulator.generateMetricValue("VOLTAGE");
                assertTrue(volt >= 3.0 && volt <= 24.0);
            }
        }

        @Test
        @DisplayName("randomDelayMs stays within 100..600 ms")
        void delayRange() {
            for (int i = 0; i < 100; i++) {
                long delay = ReplicaSimulator.randomDelayMs();
                assertTrue(delay >= 100 && delay <= 600);
            }
        }
    }

    @Nested
    @DisplayName("ThreadPoolTelemetryAggregator")
    class ThreadPoolTests {

        @Test
        @DisplayName("invalid poolSize throws IllegalArgumentException")
        void invalidPoolSize() {
            assertThrows(IllegalArgumentException.class, () -> new ThreadPoolTelemetryAggregator(0));
            assertThrows(IllegalArgumentException.class, () -> new ThreadPoolTelemetryAggregator(-4));
        }

        @Test
        @DisplayName("default constructor uses pool size of 10")
        void defaultPoolSize() {
            try (var aggregator = new ThreadPoolTelemetryAggregator()) {
                assertEquals(10, aggregator.getPoolSize());
            }
        }

        @Test
        @DisplayName("rejects invalid query with IllegalArgumentException")
        void invalidQueryThrows() {
            try (var aggregator = new ThreadPoolTelemetryAggregator(4)) {
                assertThrows(IllegalArgumentException.class, () -> aggregator.fetchFastestMetric(null));
                assertThrows(IllegalArgumentException.class,
                        () -> aggregator.fetchFastestMetric(new SensorQuery("BAD", "TEMPERATURE")));
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("returns fastest replica and cancels the other two immediately")
        void fastestWinsAndCancelsSlowerReplicas() throws InterruptedException {
            CountDownLatch cancelledLatch = new CountDownLatch(2);
            CountDownLatch slowStarted = new CountDownLatch(2);

            ReplicaSimulator.BlockingReplicaClient client = (node, query) -> {
                if ("Replica-B".equals(node)) {
                    slowStarted.await(500, TimeUnit.MILLISECONDS);
                    Thread.sleep(20);
                    return new SensorPing(query.deviceId(), node, 22.5, Instant.now());
                }
                slowStarted.countDown();
                try {
                    Thread.sleep(5_000);
                    return new SensorPing(query.deviceId(), node, 99.0, Instant.now());
                } catch (InterruptedException ex) {
                    cancelledLatch.countDown();
                    throw ex;
                }
            };

            try (var aggregator = new ThreadPoolTelemetryAggregator(6, client)) {
                TelemetryReport report = aggregator.fetchFastestMetric(VALID_TEMP_QUERY);

                assertEquals("Replica-B", report.fastestPing().replicaNode());
                assertEquals(22.5, report.fastestPing().metricValue());
                assertTrue(cancelledLatch.await(1, TimeUnit.SECONDS),
                        "Other 2 replicas should be cancelled immediately");
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("recovers when two replicas fail with I/O errors and one succeeds")
        void toleratesPartialReplicaFailures() {
            ReplicaSimulator.BlockingReplicaClient client = (node, query) -> {
                if ("Replica-C".equals(node)) {
                    Thread.sleep(30);
                    return new SensorPing(query.deviceId(), node, 1012.5, Instant.now());
                }
                throw new RuntimeException("Simulated I/O failure on " + node);
            };

            try (var aggregator = new ThreadPoolTelemetryAggregator(6, client)) {
                SensorQuery query = new SensorQuery("DEV-SENSOR99", "PRESSURE");
                TelemetryReport report = aggregator.fetchFastestMetric(query);

                assertEquals("Replica-C", report.fastestPing().replicaNode());
                assertEquals(1012.5, report.fastestPing().metricValue());
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("throws TelemetryAggregationException when all replicas fail")
        void allReplicasFail() {
            ReplicaSimulator.BlockingReplicaClient failingClient = (node, query) -> {
                throw new RuntimeException("Replica down: " + node);
            };

            try (var aggregator = new ThreadPoolTelemetryAggregator(4, failingClient)) {
                assertThrows(TelemetryAggregationException.class,
                        () -> aggregator.fetchFastestMetric(VALID_TEMP_QUERY));
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("fetches valid TelemetryReport using default simulated replicas")
        void defaultSimulatedQuery() {
            try (var aggregator = new ThreadPoolTelemetryAggregator()) {
                TelemetryReport report = aggregator.fetchFastestMetric(VALID_TEMP_QUERY);
                assertValidReport(report, VALID_TEMP_QUERY, -40.0, 85.0);
            }
        }
    }

    @Nested
    @DisplayName("CompletableFutureTelemetryAggregator")
    class CompletableFutureTests {

        @Test
        @DisplayName("invalid schedulerThreads throws IllegalArgumentException")
        void invalidSchedulerThreads() {
            assertThrows(IllegalArgumentException.class, () -> new CompletableFutureTelemetryAggregator(0));
            assertThrows(IllegalArgumentException.class, () -> new CompletableFutureTelemetryAggregator(-1));
        }

        @Test
        @DisplayName("rejects invalid query with IllegalArgumentException")
        void invalidQueryThrows() {
            try (var aggregator = new CompletableFutureTelemetryAggregator(2)) {
                assertThrows(IllegalArgumentException.class, () -> aggregator.fetchFastestMetric(null));
                assertThrows(IllegalArgumentException.class,
                        () -> aggregator.fetchFastestMetric(new SensorQuery("DEV-IOT01", "UNKNOWN")));
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("returns fastest replica and cancels the other two futures immediately")
        void fastestWinsAndCancelsSlowerFutures() {
            AtomicInteger cancelledCount = new AtomicInteger();

            ReplicaSimulator.AsyncReplicaClient client = (node, query, scheduler) -> {
                CompletableFuture<SensorPing> cf = new CompletableFuture<>();
                if ("Replica-A".equals(node)) {
                    scheduler.schedule(
                            () -> cf.complete(new SensorPing(query.deviceId(), node, 55.0, Instant.now())),
                            20, TimeUnit.MILLISECONDS);
                } else {
                    var scheduled = scheduler.schedule(
                            () -> cf.complete(new SensorPing(query.deviceId(), node, 99.0, Instant.now())),
                            5_000, TimeUnit.MILLISECONDS);
                    cf.whenComplete((r, ex) -> {
                        if (cf.isCancelled()) {
                            scheduled.cancel(false);
                            cancelledCount.incrementAndGet();
                        }
                    });
                }
                return cf;
            };

            try (var aggregator = new CompletableFutureTelemetryAggregator(2, client)) {
                SensorQuery query = new SensorQuery("DEV-HUM01", "HUMIDITY");
                TelemetryReport report = aggregator.fetchFastestMetric(query);

                assertEquals("Replica-A", report.fastestPing().replicaNode());
                assertEquals(55.0, report.fastestPing().metricValue());
                assertEquals(2, cancelledCount.get(), "Other 2 replica futures should be cancelled");
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("ignores fast failing replicas and completes with healthy replica")
        void toleratesPartialReplicaFailures() {
            ReplicaSimulator.AsyncReplicaClient client = (node, query, scheduler) -> {
                if ("Replica-B".equals(node)) {
                    CompletableFuture<SensorPing> cf = new CompletableFuture<>();
                    scheduler.schedule(
                            () -> cf.complete(new SensorPing(query.deviceId(), node, 12.4, Instant.now())),
                            30, TimeUnit.MILLISECONDS);
                    return cf;
                }
                return CompletableFuture.failedFuture(new RuntimeException("Simulated network error on " + node));
            };

            try (var aggregator = new CompletableFutureTelemetryAggregator(2, client)) {
                SensorQuery query = new SensorQuery("DEV-VOLT1", "VOLTAGE");
                TelemetryReport report = aggregator.fetchFastestMetric(query);

                assertEquals("Replica-B", report.fastestPing().replicaNode());
                assertEquals(12.4, report.fastestPing().metricValue());
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("throws TelemetryAggregationException when all replicas fail")
        void allReplicasFail() {
            ReplicaSimulator.AsyncReplicaClient failingClient = (node, query, scheduler) ->
                    CompletableFuture.failedFuture(new RuntimeException("Down: " + node));

            try (var aggregator = new CompletableFutureTelemetryAggregator(2, failingClient)) {
                assertThrows(TelemetryAggregationException.class,
                        () -> aggregator.fetchFastestMetric(VALID_TEMP_QUERY));
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("fetches valid TelemetryReport using default simulated replicas")
        void defaultSimulatedQuery() {
            try (var aggregator = new CompletableFutureTelemetryAggregator()) {
                SensorQuery query = new SensorQuery("DEV-IOT02", "HUMIDITY");
                TelemetryReport report = aggregator.fetchFastestMetric(query);
                assertValidReport(report, query, 0.0, 100.0);
            }
        }
    }

    @Nested
    @DisplayName("VirtualThreadsTelemetryAggregator")
    class VirtualThreadsTests {

        @Test
        @DisplayName("rejects invalid query with IllegalArgumentException")
        void invalidQueryThrows() {
            var aggregator = new VirtualThreadsTelemetryAggregator();
            assertThrows(IllegalArgumentException.class, () -> aggregator.fetchFastestMetric(null));
            assertThrows(IllegalArgumentException.class,
                    () -> aggregator.fetchFastestMetric(new SensorQuery("INVALID", "TEMPERATURE")));
        }

        @Test
        @Timeout(2)
        @DisplayName("executes replica queries on virtual threads and cancels slower replicas")
        void executesOnVirtualThreadsAndCancelsSlower() throws InterruptedException {
            AtomicBoolean ranOnVirtualThread = new AtomicBoolean(false);
            CountDownLatch slowStarted = new CountDownLatch(2);
            CountDownLatch cancelledLatch = new CountDownLatch(2);

            ReplicaSimulator.BlockingReplicaClient client = (node, query) -> {
                if (Thread.currentThread().isVirtual()) {
                    ranOnVirtualThread.set(true);
                }
                if ("Replica-C".equals(node)) {
                    slowStarted.await(500, TimeUnit.MILLISECONDS);
                    Thread.sleep(20);
                    return new SensorPing(query.deviceId(), node, 21.0, Instant.now());
                }
                slowStarted.countDown();
                try {
                    Thread.sleep(5_000);
                    return new SensorPing(query.deviceId(), node, 80.0, Instant.now());
                } catch (InterruptedException ex) {
                    cancelledLatch.countDown();
                    throw ex;
                }
            };

            var aggregator = new VirtualThreadsTelemetryAggregator(client);
            TelemetryReport report = aggregator.fetchFastestMetric(VALID_TEMP_QUERY);

            assertTrue(ranOnVirtualThread.get(), "Replica tasks must execute on virtual threads");
            assertEquals("Replica-C", report.fastestPing().replicaNode());
            assertEquals(21.0, report.fastestPing().metricValue());
            assertTrue(cancelledLatch.await(1, TimeUnit.SECONDS),
                    "Other 2 virtual threads must be cancelled immediately");
        }

        @Test
        @Timeout(2)
        @DisplayName("recovers when two replicas fail and one succeeds")
        void toleratesPartialReplicaFailures() {
            ReplicaSimulator.BlockingReplicaClient client = (node, query) -> {
                if ("Replica-A".equals(node)) {
                    Thread.sleep(20);
                    return new SensorPing(query.deviceId(), node, 18.7, Instant.now());
                }
                throw new RuntimeException("Simulated I/O error on " + node);
            };

            var aggregator = new VirtualThreadsTelemetryAggregator(client);
            TelemetryReport report = aggregator.fetchFastestMetric(VALID_TEMP_QUERY);

            assertEquals("Replica-A", report.fastestPing().replicaNode());
            assertEquals(18.7, report.fastestPing().metricValue());
        }

        @Test
        @Timeout(2)
        @DisplayName("throws TelemetryAggregationException when all replicas fail")
        void allReplicasFail() {
            ReplicaSimulator.BlockingReplicaClient failingClient = (node, query) -> {
                throw new RuntimeException("Replica unreachable: " + node);
            };

            var aggregator = new VirtualThreadsTelemetryAggregator(failingClient);
            assertThrows(TelemetryAggregationException.class,
                    () -> aggregator.fetchFastestMetric(VALID_TEMP_QUERY));
        }

        @Test
        @Timeout(3)
        @DisplayName("handles 500 concurrent requests efficiently without thread exhaustion")
        void highConcurrencySmokeTest() throws Exception {
            ReplicaSimulator.BlockingReplicaClient fastClient = (node, query) -> {
                Thread.sleep("Replica-A".equals(node) ? 30 : 200);
                return new SensorPing(query.deviceId(), node, 24.0, Instant.now());
            };
            var aggregator = new VirtualThreadsTelemetryAggregator(fastClient);

            try (ExecutorService caller = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<TelemetryReport>> futures = PerformanceBenchmarkMain.generateQueries(500).stream()
                        .map(q -> caller.submit(() -> aggregator.fetchFastestMetric(q)))
                        .toList();

                for (Future<TelemetryReport> future : futures) {
                    TelemetryReport report = future.get();
                    assertEquals("Replica-A", report.fastestPing().replicaNode());
                }
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("fetches valid TelemetryReport using default simulated replicas")
        void defaultSimulatedQuery() {
            var aggregator = new VirtualThreadsTelemetryAggregator();
            SensorQuery query = new SensorQuery("DEV-VOLT99", "VOLTAGE");
            TelemetryReport report = aggregator.fetchFastestMetric(query);
            assertValidReport(report, query, 3.0, 24.0);
        }
    }

    @Nested
    @DisplayName("PerformanceBenchmarkMain helpers")
    class BenchmarkHelperTests {

        @Test
        @DisplayName("generateQueries produces valid SensorQuery objects")
        void generatedQueriesAreValid() {
            List<SensorQuery> queries = PerformanceBenchmarkMain.generateQueries(25);
            assertEquals(25, queries.size());
            for (SensorQuery query : queries) {
                assertDoesNotThrow(() -> SensorQueryValidator.validate(query));
            }
        }

        @Test
        @DisplayName("percentile computes p50, p95, p99 accurately")
        void percentileCalculation() {
            double[] values = new double[100];
            for (int i = 0; i < 100; i++) {
                values[i] = i + 1;
            }
            assertEquals(50.0, PerformanceBenchmarkMain.percentile(values, 50));
            assertEquals(95.0, PerformanceBenchmarkMain.percentile(values, 95));
            assertEquals(99.0, PerformanceBenchmarkMain.percentile(values, 99));
        }
    }
}
