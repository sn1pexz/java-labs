package ua.kpi.comsys.streams;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Gatherer;
import java.util.stream.Stream;

public class TelemetryStreamAnalyzer {

    public Optional<SensorMetric> findFirstAnomaly(
            Stream<SensorMetric> stream,
            String targetDeviceId,
            double criticalThreshold
    ) {
        Stream<SensorMetric> validStream = requireNonNull(stream, "stream cannot be null");
        String validDeviceId = requireNonBlank(targetDeviceId, "targetDeviceId cannot be null or blank");
        requireNotNaN(criticalThreshold, "criticalThreshold cannot be NaN");

        return validStream
                .filter(Objects::nonNull)
                .filter(metric -> validDeviceId.equals(metric.deviceId()))
                .filter(metric -> metric.value() > criticalThreshold)
                .findFirst();
    }

    public List<SensorMetric> streamActiveMetrics(
            Stream<SensorMetric> stream,
            double normalThreshold,
            int maxCount
    ) {
        Stream<SensorMetric> validStream = requireNonNull(stream, "stream cannot be null");
        requireNotNaN(normalThreshold, "normalThreshold cannot be NaN");
        requirePositive(maxCount, "maxCount must be greater than 0");

        return validStream
                .filter(Objects::nonNull)
                .dropWhile(metric -> metric.value() <= normalThreshold)
                .limit(maxCount)
                .toList();
    }

    public List<Double> calculateMovingAverages(
            Stream<SensorMetric> stream,
            String metricType,
            int windowSize,
            int outputLimit
    ) {
        Stream<SensorMetric> validStream = requireNonNull(stream, "stream cannot be null");
        String validMetricType = requireNonBlank(metricType, "metricType cannot be null or blank");
        requirePositive(windowSize, "windowSize must be greater than 0");
        requirePositive(outputLimit, "outputLimit must be greater than 0");

        return validStream
                .gather(movingAverageGatherer(validMetricType, windowSize, outputLimit))
                .toList();
    }

    private Gatherer<SensorMetric, MovingAverageState, Double> movingAverageGatherer(
            String metricType,
            int windowSize,
            int outputLimit
    ) {
        return Gatherer.ofSequential(
                () -> new MovingAverageState(windowSize),
                Gatherer.Integrator.of((state, metric, downstream) -> {
                    if (state.emitted >= outputLimit || downstream.isRejecting()) {
                        return false;
                    }
                    if (metric == null || !metricType.equals(metric.metricType())) {
                        return true;
                    }
                    double average = state.addAndAverage(metric.value());
                    state.emitted++;
                    return downstream.push(average) && state.emitted < outputLimit;
                })
        );
    }

    private static <T> T requireNonNull(T value, String message) {
        return Optional.ofNullable(value)
                .orElseThrow(() -> new IllegalArgumentException(message));
    }

    private static String requireNonBlank(String value, String message) {
        return Optional.ofNullable(value)
                .filter(str -> !str.isBlank())
                .orElseThrow(() -> new IllegalArgumentException(message));
    }

    private static void requireNotNaN(double value, String message) {
        if (Double.isNaN(value)) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositive(int value, String message) {
        if (value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }

    private static final class MovingAverageState {
        private final Deque<Double> window;
        private final int windowSize;
        private double sum;
        private int emitted;

        private MovingAverageState(int windowSize) {
            this.windowSize = windowSize;
            this.window = new ArrayDeque<>(windowSize);
        }

        private double addAndAverage(double value) {
            if (window.size() == windowSize) {
                sum -= window.removeFirst();
            }
            window.addLast(value);
            sum += value;
            return sum / window.size();
        }
    }
}
