package ua.kpi.comsys.vthreads;

public class TelemetryAggregationException extends RuntimeException {
    public TelemetryAggregationException(String message, Throwable cause) {
        super(message, cause);
    }

    public TelemetryAggregationException(String message) {
        super(message);
    }
}
