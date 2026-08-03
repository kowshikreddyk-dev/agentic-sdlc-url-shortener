package com.kowshik.agentic.orchestrator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Audit-grade, append-only event log. Every gate evaluation, agent action, approval,
 * retry, rollback, policy decision and re-plan is recorded as a structured JSONL entry,
 * giving full traceability of who/what/when/why for compliance review.
 */
public class AuditLog {

    public record Entry(Instant ts, String stageId, String event, String detail) {
        String toJson() {
            return String.format("{\"ts\":\"%s\",\"stage\":\"%s\",\"event\":\"%s\",\"detail\":\"%s\"}",
                    ts, esc(stageId), esc(event), esc(detail));
        }
        private static String esc(String s) {
            return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Path file;

    public AuditLog(Path file) {
        this.file = file;
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "", StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("cannot initialise audit log", e);
        }
    }

    public synchronized void record(String stageId, String event, String detail) {
        Entry e = new Entry(Instant.now(), stageId, event, detail);
        entries.add(e);
        System.out.printf("  [audit] %-18s %-22s %s%n", stageId, event, detail);
        try {
            Files.writeString(file, e.toJson() + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException io) {
            System.err.println("audit write failed: " + io.getMessage());
        }
    }

    public synchronized List<Entry> entries() { return List.copyOf(entries); }
}
