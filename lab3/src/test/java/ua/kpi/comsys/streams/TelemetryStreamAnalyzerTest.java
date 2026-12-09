package ua.kpi.comsys.streams;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class TelemetryStreamAnalyzerTest {

    private static final Instant BASE_TIME = Instant.parse("2026-10-01T12:00:00Z");

    private TelemetryStreamAnalyzer analyzer;

    @BeforeEach
    void setUp() {
        analyzer = new TelemetryStreamAnalyzer();
    }

    private static SensorMetric metric(String deviceId, String metricType, double value, long offsetSeconds) {
        return new SensorMetric(deviceId, metricType, value, BASE_TIME.plusSeconds(offsetSeconds));
    }

    @Nested
    @DisplayName("findFirstAnomaly")
    class FindFirstAnomalyTests {

        @Test
        @DisplayName("null stream throws IllegalArgumentException")
        void nullStream() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.findFirstAnomaly(null, "dev-1", 50.0));
        }

        @Test
        @DisplayName("null targetDeviceId throws IllegalArgumentException")
        void nullDeviceId() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.findFirstAnomaly(Stream.empty(), null, 50.0));
        }

        @Test
        @DisplayName("blank targetDeviceId throws IllegalArgumentException")
        void blankDeviceId() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.findFirstAnomaly(Stream.empty(), "   ", 50.0));
        }

        @Test
        @DisplayName("empty targetDeviceId throws IllegalArgumentException")
        void emptyDeviceId() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.findFirstAnomaly(Stream.empty(), "", 50.0));
        }

        @Test
        @DisplayName("NaN criticalThreshold throws IllegalArgumentException")
        void nanThreshold() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.findFirstAnomaly(Stream.empty(), "dev-1", Double.NaN));
        }

        @Test
        @DisplayName("returns empty Optional for empty stream")
        void emptyStream() {
            Optional<SensorMetric> result = analyzer.findFirstAnomaly(Stream.empty(), "dev-1", 50.0);
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("returns empty Optional when no anomaly matches device and strict threshold")
        void noMatchingAnomaly() {
            Stream<SensorMetric> stream = Stream.of(
                    metric("dev-2", "temperature", 99.0, 1),
                    metric("dev-1", "temperature", 50.0, 2),
                    metric("dev-1", "temperature", 49.9, 3)
            );

            Optional<SensorMetric> result = analyzer.findFirstAnomaly(stream, "dev-1", 50.0);
            assertEquals(Optional.empty(), result);
        }

        @Test
        @DisplayName("finds first anomaly for target device ignoring others and boundary values")
        void findsFirstMatchingAnomaly() {
            SensorMetric expected = metric("dev-1", "temperature", 55.5, 4);
            Stream<SensorMetric> stream = Stream.of(
                    null,
                    metric("dev-2", "temperature", 90.0, 1),
                    metric("dev-1", "temperature", 50.0, 2),
                    metric(null, "temperature", 80.0, 3),
                    expected,
                    metric("dev-1", "temperature", 75.0, 5)
            );

            Optional<SensorMetric> result = analyzer.findFirstAnomaly(stream, "dev-1", 50.0);

            assertEquals(Optional.of(expected), result);
            assertEquals(55.5, result.map(SensorMetric::value).orElseThrow());
        }

        @Test
        @Timeout(2)
        @DisplayName("short-circuits infinite Stream.iterate without hanging")
        void infiniteStreamIterate() {
            AtomicInteger generated = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.iterate(1, i -> i + 1)
                    .map(i -> {
                        generated.incrementAndGet();
                        String device = (i % 2 == 0) ? "dev-1" : "dev-2";
                        return metric(device, "temperature", i * 10.0, i);
                    });

            Optional<SensorMetric> result = analyzer.findFirstAnomaly(infinite, "dev-1", 50.0);

            result.ifPresentOrElse(
                    found -> {
                        assertEquals("dev-1", found.deviceId());
                        assertEquals(60.0, found.value());
                    },
                    () -> fail("Expected an anomaly to be found")
            );
            assertEquals(6, generated.get());
        }

        @Test
        @Timeout(2)
        @DisplayName("short-circuits infinite Stream.generate without hanging")
        void infiniteStreamGenerate() {
            AtomicInteger counter = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.generate(() -> {
                int step = counter.incrementAndGet();
                return metric("sensor-A", "pressure", step * 5.0, step);
            });

            double foundValue = analyzer.findFirstAnomaly(infinite, "sensor-A", 22.0)
                    .filter(m -> "sensor-A".equals(m.deviceId()))
                    .map(SensorMetric::value)
                    .orElse(-1.0);

            assertEquals(25.0, foundValue);
            assertEquals(5, counter.get());
        }
    }

    @Nested
    @DisplayName("streamActiveMetrics")
    class StreamActiveMetricsTests {

        @Test
        @DisplayName("null stream throws IllegalArgumentException")
        void nullStream() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.streamActiveMetrics(null, 20.0, 3));
        }

        @Test
        @DisplayName("NaN normalThreshold throws IllegalArgumentException")
        void nanThreshold() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.streamActiveMetrics(Stream.empty(), Double.NaN, 3));
        }

        @Test
        @DisplayName("zero maxCount throws IllegalArgumentException")
        void zeroMaxCount() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.streamActiveMetrics(Stream.empty(), 20.0, 0));
        }

        @Test
        @DisplayName("negative maxCount throws IllegalArgumentException")
        void negativeMaxCount() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.streamActiveMetrics(Stream.empty(), 20.0, -2));
        }

        @Test
        @DisplayName("returns empty list for empty stream or all stable metrics")
        void allStableMetrics() {
            Stream<SensorMetric> stable = Stream.of(
                    metric("dev-1", "cpu", 10.0, 1),
                    metric("dev-1", "cpu", 20.0, 2)
            );

            assertTrue(analyzer.streamActiveMetrics(Stream.empty(), 20.0, 5).isEmpty());
            assertTrue(analyzer.streamActiveMetrics(stable, 20.0, 5).isEmpty());
        }

        @Test
        @DisplayName("drops leading metrics <= threshold and takes next maxCount including later dips")
        void dropsLeadingStableAndKeepsSubsequent() {
            SensorMetric active1 = metric("dev-1", "cpu", 25.0, 4);
            SensorMetric active2 = metric("dev-1", "cpu", 15.0, 5);
            SensorMetric active3 = metric("dev-1", "cpu", 40.0, 6);

            Stream<SensorMetric> stream = Stream.of(
                    null,
                    metric("dev-1", "cpu", 10.0, 1),
                    metric("dev-1", "cpu", 20.0, 2),
                    metric("dev-1", "cpu", 19.5, 3),
                    active1,
                    active2,
                    active3,
                    metric("dev-1", "cpu", 50.0, 7)
            );

            List<SensorMetric> result = analyzer.streamActiveMetrics(stream, 20.0, 3);

            assertEquals(List.of(active1, active2, active3), result);
        }

        @Test
        @DisplayName("returns fewer elements if finite stream ends before maxCount")
        void finiteStreamShorterThanMaxCount() {
            SensorMetric active = metric("dev-1", "cpu", 35.0, 2);
            Stream<SensorMetric> stream = Stream.of(
                    metric("dev-1", "cpu", 15.0, 1),
                    active
            );

            List<SensorMetric> result = analyzer.streamActiveMetrics(stream, 20.0, 5);

            assertEquals(List.of(active), result);
        }

        @Test
        @Timeout(2)
        @DisplayName("handles infinite Stream.iterate with dropWhile and limit without hanging")
        void infiniteStreamIterate() {
            AtomicInteger generated = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.iterate(1, i -> i + 1)
                    .map(i -> {
                        generated.incrementAndGet();
                        return metric("dev-1", "load", i * 5.0, i);
                    });

            List<SensorMetric> result = analyzer.streamActiveMetrics(infinite, 15.0, 3);

            assertEquals(3, result.size());
            assertEquals(List.of(20.0, 25.0, 30.0), result.stream().map(SensorMetric::value).toList());
            assertEquals(6, generated.get());
        }

        @Test
        @Timeout(2)
        @DisplayName("handles infinite Stream.generate without hanging")
        void infiniteStreamGenerate() {
            AtomicInteger seq = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.generate(() -> {
                int step = seq.incrementAndGet();
                double value = (step <= 4) ? 10.0 : (step == 6 ? 5.0 : 30.0);
                return metric("dev-1", "temp", value, step);
            });

            List<SensorMetric> result = analyzer.streamActiveMetrics(infinite, 10.0, 3);

            assertEquals(List.of(30.0, 5.0, 30.0), result.stream().map(SensorMetric::value).toList());
            assertEquals(7, seq.get());
        }
    }

    @Nested
    @DisplayName("calculateMovingAverages")
    class CalculateMovingAveragesTests {

        @Test
        @DisplayName("null stream throws IllegalArgumentException")
        void nullStream() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(null, "temperature", 3, 5));
        }

        @Test
        @DisplayName("null metricType throws IllegalArgumentException")
        void nullMetricType() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), null, 3, 5));
        }

        @Test
        @DisplayName("blank metricType throws IllegalArgumentException")
        void blankMetricType() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "  ", 3, 5));
        }

        @Test
        @DisplayName("empty metricType throws IllegalArgumentException")
        void emptyMetricType() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "", 3, 5));
        }

        @Test
        @DisplayName("windowSize <= 0 throws IllegalArgumentException")
        void invalidWindowSize() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "temperature", 0, 5));
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "temperature", -3, 5));
        }

        @Test
        @DisplayName("outputLimit <= 0 throws IllegalArgumentException")
        void invalidOutputLimit() {
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "temperature", 3, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> analyzer.calculateMovingAverages(Stream.empty(), "temperature", 3, -1));
        }

        @Test
        @DisplayName("returns empty list when stream is empty or metricType does not match")
        void emptyOrNoMatches() {
            Stream<SensorMetric> otherMetrics = Stream.of(
                    metric("dev-1", "humidity", 60.0, 1),
                    metric("dev-1", "pressure", 1013.0, 2)
            );

            assertTrue(analyzer.calculateMovingAverages(Stream.empty(), "temperature", 3, 5).isEmpty());
            assertTrue(analyzer.calculateMovingAverages(otherMetrics, "temperature", 3, 5).isEmpty());
        }

        @Test
        @DisplayName("computes expanding then sliding moving average for matching metricType")
        void expandingAndSlidingWindow() {
            Stream<SensorMetric> stream = Stream.of(
                    null,
                    metric("dev-1", "temperature", 10.0, 1),
                    metric("dev-1", "humidity", 999.0, 2),
                    metric("dev-2", "temperature", 20.0, 3),
                    metric("dev-1", null, 500.0, 4),
                    metric("dev-1", "temperature", 30.0, 5),
                    metric("dev-2", "temperature", 40.0, 6),
                    metric("dev-1", "temperature", 50.0, 7)
            );

            List<Double> averages = analyzer.calculateMovingAverages(stream, "temperature", 3, 5);

            assertDoubleListEquals(List.of(10.0, 15.0, 20.0, 30.0, 40.0), averages);
        }

        @Test
        @DisplayName("windowSize of 1 returns original values of matching metricType")
        void windowSizeOne() {
            Stream<SensorMetric> stream = Stream.of(
                    metric("dev-1", "voltage", 3.3, 1),
                    metric("dev-1", "voltage", 3.5, 2),
                    metric("dev-1", "voltage", 3.1, 3)
            );

            List<Double> averages = analyzer.calculateMovingAverages(stream, "voltage", 1, 10);

            assertDoubleListEquals(List.of(3.3, 3.5, 3.1), averages);
        }

        @Test
        @DisplayName("handles negative values accurately")
        void negativeValues() {
            Stream<SensorMetric> stream = Stream.of(
                    metric("dev-1", "temperature", -10.0, 1),
                    metric("dev-1", "temperature", -20.0, 2),
                    metric("dev-1", "temperature", 0.0, 3)
            );

            List<Double> averages = analyzer.calculateMovingAverages(stream, "temperature", 2, 5);

            assertDoubleListEquals(List.of(-10.0, -15.0, -10.0), averages);
        }

        @Test
        @Timeout(2)
        @DisplayName("short-circuits infinite Stream.iterate exactly at outputLimit")
        void infiniteStreamIterate() {
            AtomicInteger generated = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.iterate(1, i -> i + 1)
                    .map(i -> {
                        generated.incrementAndGet();
                        String type = (i % 2 == 1) ? "temperature" : "humidity";
                        return metric("dev-1", type, i * 10.0, i);
                    });

            // Matching temperature values: 10, 30, 50, 70 -> windowSize 3 -> [10, 20, 30, 50]
            List<Double> averages = analyzer.calculateMovingAverages(infinite, "temperature", 3, 4);

            assertDoubleListEquals(List.of(10.0, 20.0, 30.0, 50.0), averages);
            assertEquals(7, generated.get());
        }

        @Test
        @Timeout(2)
        @DisplayName("short-circuits infinite Stream.generate without hanging")
        void infiniteStreamGenerate() {
            AtomicInteger seq = new AtomicInteger();
            Stream<SensorMetric> infinite = Stream.generate(() -> {
                int step = seq.incrementAndGet();
                return metric("dev-1", "co2", step * 100.0, step);
            });

            List<Double> averages = analyzer.calculateMovingAverages(infinite, "co2", 2, 3);

            assertDoubleListEquals(List.of(100.0, 150.0, 250.0), averages);
            assertEquals(3, seq.get());
        }
    }

    private static void assertDoubleListEquals(List<Double> expected, List<Double> actual) {
        assertEquals(expected.size(), actual.size(), "List sizes differ");
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), actual.get(i), 1e-9, "Mismatch at index " + i);
        }
    }
}
