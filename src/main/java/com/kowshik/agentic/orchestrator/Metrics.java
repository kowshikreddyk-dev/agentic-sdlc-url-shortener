package com.kowshik.agentic.orchestrator;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reliability metrics tracked per run: stage success rate, retry and rollback frequency,
 * MTTR (mean time from first failure to eventual recovery), and end-to-end latency.
 */
public class Metrics {

    public static class StageMetrics {
        public int attempts;
        public int retries;
        public boolean succeeded;
        public long latencyMs;
        public Instant firstFailure;
        public Long recoveryMs; // time from first failure to recovery, if a failure occurred
    }

    private final Map<String, StageMetrics> stages = new LinkedHashMap<>();
    private final AtomicInteger rollbacks = new AtomicInteger();
    private final AtomicInteger replans = new AtomicInteger();
    private Instant runStart;
    private Instant runEnd;

    public synchronized StageMetrics stage(String id) {
        return stages.computeIfAbsent(id, k -> new StageMetrics());
    }

    public void markRunStart() { runStart = Instant.now(); }
    public void markRunEnd() { runEnd = Instant.now(); }
    public void recordRollback() { rollbacks.incrementAndGet(); }
    public void recordReplan() { replans.incrementAndGet(); }

    public synchronized void recordFailure(String id) {
        StageMetrics m = stage(id);
        if (m.firstFailure == null) m.firstFailure = Instant.now();
    }

    public synchronized void recordRecovery(String id) {
        StageMetrics m = stage(id);
        if (m.firstFailure != null && m.recoveryMs == null) {
            m.recoveryMs = Duration.between(m.firstFailure, Instant.now()).toMillis();
        }
    }

    public synchronized String report() {
        long total = stages.size();
        long ok = stages.values().stream().filter(s -> s.succeeded).count();
        long totalRetries = stages.values().stream().mapToLong(s -> s.retries).sum();
        var mttrValues = stages.values().stream().filter(s -> s.recoveryMs != null).mapToLong(s -> s.recoveryMs);
        double mttr = mttrValues.average().orElse(0);
        long e2e = (runStart != null && runEnd != null) ? Duration.between(runStart, runEnd).toMillis() : 0;

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n================ RELIABILITY METRICS ================%n"));
        sb.append(String.format("Stage success rate : %d/%d (%.0f%%)%n", ok, total, total == 0 ? 0 : 100.0 * ok / total));
        sb.append(String.format("Total retries      : %d%n", totalRetries));
        sb.append(String.format("Rollbacks executed : %d%n", rollbacks.get()));
        sb.append(String.format("Re-plans triggered : %d%n", replans.get()));
        sb.append(String.format("MTTR               : %.0f ms (across %d incident(s))%n", mttr,
                stages.values().stream().filter(s -> s.recoveryMs != null).count()));
        sb.append(String.format("End-to-end latency : %d ms%n", e2e));
        sb.append("Per-stage: ").append(System.lineSeparator());
        stages.forEach((id, m) -> sb.append(String.format("  %-18s attempts=%d retries=%d success=%s latency=%dms%n",
                id, m.attempts, m.retries, m.succeeded, m.latencyMs)));
        sb.append("=====================================================");
        return sb.toString();
    }
}
