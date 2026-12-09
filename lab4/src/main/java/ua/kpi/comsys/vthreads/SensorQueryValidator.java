package ua.kpi.comsys.vthreads;

import java.util.Set;
import java.util.regex.Pattern;

public final class SensorQueryValidator {

    private static final Pattern DEVICE_ID_PATTERN = Pattern.compile("^DEV-[A-Z0-9]{4,8}$");
    private static final Set<String> ALLOWED_METRIC_TYPES = Set.of(
            "TEMPERATURE",
            "HUMIDITY",
            "PRESSURE",
            "VOLTAGE"
    );

    private SensorQueryValidator() {
    }

    public static void validate(SensorQuery query) {
        if (query == null) {
            throw new IllegalArgumentException("SensorQuery cannot be null");
        }
        if (query.deviceId() == null || !DEVICE_ID_PATTERN.matcher(query.deviceId()).matches()) {
            throw new IllegalArgumentException(
                    "deviceId must match pattern DEV-[A-Z0-9]{4,8}, got: " + query.deviceId());
        }
        if (query.metricType() == null || !ALLOWED_METRIC_TYPES.contains(query.metricType())) {
            throw new IllegalArgumentException(
                    "metricType must be one of " + ALLOWED_METRIC_TYPES + ", got: " + query.metricType());
        }
    }
}
