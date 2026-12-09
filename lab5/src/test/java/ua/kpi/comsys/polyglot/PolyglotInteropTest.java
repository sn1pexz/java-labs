package ua.kpi.comsys.polyglot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import ua.kpi.comsys.polyglot.java.JavaServerLogRepository;
import ua.kpi.comsys.polyglot.java.LogAnalysisReport;
import ua.kpi.comsys.polyglot.java.LogChunkRequest;
import ua.kpi.comsys.polyglot.kotlin.ServerLogExtensionsKt;
import ua.kpi.comsys.polyglot.kotlin.ServerTelemetryProcessor;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class PolyglotInteropTest {

    @Nested
    @DisplayName("LogChunkRequest")
    class LogChunkRequestTests {

        @Test
        @DisplayName("valid request stores fields correctly")
        void validRequest() {
            var req = new LogChunkRequest("srv-node-01", 0, 5);
            assertEquals("srv-node-01", req.serverId());
            assertEquals(0, req.startChunk());
            assertEquals(5, req.endChunk());
        }

        @Test
        @DisplayName("single chunk range where startChunk == endChunk is valid")
        void singleChunkRange() {
            assertDoesNotThrow(() -> new LogChunkRequest("srv-node-01", 3, 3));
        }

        @Test
        @DisplayName("null serverId throws NullPointerException")
        void nullServerId() {
            assertThrows(NullPointerException.class, () -> new LogChunkRequest(null, 0, 5));
        }

        @Test
        @DisplayName("negative startChunk throws IllegalArgumentException")
        void negativeStartChunk() {
            assertThrows(IllegalArgumentException.class, () -> new LogChunkRequest("srv-node-01", -1, 5));
        }

        @Test
        @DisplayName("endChunk < startChunk throws IllegalArgumentException")
        void invertedBounds() {
            assertThrows(IllegalArgumentException.class, () -> new LogChunkRequest("srv-node-01", 4, 2));
        }
    }

    @Nested
    @DisplayName("JavaServerLogRepository")
    class RepositoryTests {

        @Test
        @DisplayName("getClusterRegion returns EU-WEST-COMSYS")
        void clusterRegion() {
            var repo = new JavaServerLogRepository(Map.of(), 0, 0);
            assertEquals("EU-WEST-COMSYS", repo.getClusterRegion());
        }

        @Test
        @DisplayName("fetchLogChunk returns chunk for known key and null for unknown server or chunk")
        void fetchKnownAndUnknown() {
            var repo = new JavaServerLogRepository(
                    Map.of("srv-1", Map.of(0, "INFO ok")),
                    0, 0
            );
            assertEquals("INFO ok", repo.fetchLogChunk("srv-1", 0));
            assertNull(repo.fetchLogChunk("srv-1", 99));
            assertNull(repo.fetchLogChunk("unknown-server", 0));
        }

        @Test
        @DisplayName("fetchLogChunk rejects null serverId")
        void nullServerId() {
            var repo = new JavaServerLogRepository(Map.of(), 0, 0);
            assertThrows(NullPointerException.class, () -> repo.fetchLogChunk(null, 0));
        }

        @Test
        @DisplayName("invalid delay bounds throw IllegalArgumentException")
        void invalidDelayBounds() {
            assertThrows(IllegalArgumentException.class, () -> new JavaServerLogRepository(Map.of(), -1, 10));
            assertThrows(IllegalArgumentException.class, () -> new JavaServerLogRepository(Map.of(), 200, 100));
        }
    }

    @Nested
    @DisplayName("Kotlin Extension Function")
    class ExtensionTests {

        @Test
        @DisplayName("clusterBadge is callable statically from Java via ServerLogExtensionsKt")
        void staticExtensionCallFromJava() {
            var repo = new JavaServerLogRepository(Map.of(), 0, 0);
            String badge = ServerLogExtensionsKt.clusterBadge(repo);
            assertEquals("=== CLUSTER: EU-WEST-COMSYS ===", badge);
        }
    }

    @Nested
    @DisplayName("ServerTelemetryProcessor Java-Kotlin Interop")
    class ProcessorInteropTests {

        private JavaServerLogRepository fastRepo() {
            return new JavaServerLogRepository(
                    Map.of("srv-node-01", Map.of(
                            0, "INFO Boot\nWARN Cache miss\nERROR Timeout",
                            1, "INFO OK",
                            2, "ERROR Disk failure\nerror retry failed\nwarn High latency",
                            3, "WARN Memory 85%\nWARN GC pause",
                            4, "INFO Done\nERROR Socket closed"
                    )),
                    0, 0
            );
        }

        @Test
        @DisplayName("@JvmStatic create and @JvmOverloads 1-arg default call (chunks 0..5 with null chunk 5)")
        void defaultArgumentsWithNullChunk() throws IOException {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                CompletableFuture<LogAnalysisReport> future = processor.analyzeLogsAsync("srv-node-01");
                LogAnalysisReport report = future.join();

                assertEquals("srv-node-01", report.serverId());
                assertEquals(4, report.totalErrors());
                assertEquals(4, report.totalWarnings());
                assertTrue(report.durationMs() >= 0);
            }
        }

        @Test
        @DisplayName("@JvmOverloads 2-arg call analyzes from custom startChunk to default endChunk 5")
        void twoArgumentOverload() throws IOException {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                LogAnalysisReport report = processor.analyzeLogsAsync("srv-node-01", 2).join();

                assertEquals("srv-node-01", report.serverId());
                assertEquals(3, report.totalErrors());
                assertEquals(3, report.totalWarnings());
            }
        }

        @Test
        @DisplayName("@JvmOverloads 3-arg call analyzes exact chunk range")
        void threeArgumentOverload() throws IOException {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                LogAnalysisReport report = processor.analyzeLogsAsync("srv-node-01", 0, 1).join();

                assertEquals(1, report.totalErrors());
                assertEquals(1, report.totalWarnings());
            }
        }

        @Test
        @DisplayName("unknown server where all chunks return null produces zero errors and warnings")
        void allNullChunksHandledSafely() throws IOException {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                LogAnalysisReport report = processor.analyzeLogsAsync("unknown-node", 0, 3).join();

                assertEquals("unknown-node", report.serverId());
                assertEquals(0, report.totalErrors());
                assertEquals(0, report.totalWarnings());
            }
        }

        @Test
        @DisplayName("@Throws(IOException) propagates checked IOException for blank serverId")
        void blankServerIdThrowsCheckedIOException() {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                assertThrows(IOException.class, () -> processor.analyzeLogsAsync("   "));
                assertThrows(IOException.class, () -> processor.analyzeLogsAsync(""));
            }
        }

        @Test
        @DisplayName("invalid chunk boundaries throw IllegalArgumentException")
        void invalidChunkBoundaries() {
            try (var processor = ServerTelemetryProcessor.create(fastRepo())) {
                assertThrows(IllegalArgumentException.class, () -> processor.analyzeLogsAsync("srv-node-01", -1, 2));
                assertThrows(IllegalArgumentException.class, () -> processor.analyzeLogsAsync("srv-node-01", 5, 2));
            }
        }

        @Test
        @Timeout(2)
        @DisplayName("executes chunk reads in parallel on Java virtual threads via LoomDispatcher")
        void runsInParallelOnVirtualThreads() throws IOException {
            AtomicBoolean allOnVirtualThreads = new AtomicBoolean(true);
            JavaServerLogRepository virtualCheckingRepo = new JavaServerLogRepository(
                    Map.of("srv-vt", Map.of(
                            0, "ERROR a",
                            1, "WARN b",
                            2, "ERROR c",
                            3, "WARN d",
                            4, "ERROR e",
                            5, "WARN f"
                    )),
                    150, 150
            ) {
                @Override
                public String fetchLogChunk(String serverId, int chunkIndex) {
                    if (!Thread.currentThread().isVirtual()) {
                        allOnVirtualThreads.set(false);
                    }
                    return super.fetchLogChunk(serverId, chunkIndex);
                }
            };

            try (var processor = ServerTelemetryProcessor.create(virtualCheckingRepo)) {
                LogAnalysisReport report = processor.analyzeLogsAsync("srv-vt", 0, 5).join();

                assertTrue(allOnVirtualThreads.get(), "Coroutines must execute on Java virtual threads");
                assertEquals(3, report.totalErrors());
                assertEquals(3, report.totalWarnings());
                assertTrue(report.durationMs() < 600,
                        "6 chunks x 150ms should run in parallel (< 600ms), took " + report.durationMs() + "ms");
            }
        }
    }
}
