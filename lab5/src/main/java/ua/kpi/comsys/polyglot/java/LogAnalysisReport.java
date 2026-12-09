package ua.kpi.comsys.polyglot.java;

public record LogAnalysisReport(String serverId, int totalErrors, int totalWarnings, long durationMs) {
}
