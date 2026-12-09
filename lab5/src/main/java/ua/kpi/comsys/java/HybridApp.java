package ua.kpi.comsys.java;

import ua.kpi.comsys.polyglot.java.JavaServerLogRepository;
import ua.kpi.comsys.polyglot.java.LogAnalysisReport;
import ua.kpi.comsys.polyglot.kotlin.ServerLogExtensionsKt;
import ua.kpi.comsys.polyglot.kotlin.ServerTelemetryProcessor;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public class HybridApp {
    public static void main(String[] args) throws IOException {
        System.out.println("=== Java 25 - Kotlin Polyglot Interop Application ===");

        var repo = new JavaServerLogRepository();

        String badge = ServerLogExtensionsKt.clusterBadge(repo);
        System.out.println("Extension Result: " + badge);

        try (var service = ServerTelemetryProcessor.create(repo)) {
            CompletableFuture<LogAnalysisReport> future = service.analyzeLogsAsync("srv-node-01");

            var result = future.join();
            System.out.println("Processed result: " + result);
        }
    }
}
