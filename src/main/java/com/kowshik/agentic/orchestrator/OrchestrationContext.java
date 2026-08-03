package com.kowshik.agentic.orchestrator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared, thread-safe state that flows across stages: named artifacts, key/value facts,
 * and an ordered decision lineage capturing why each choice was made and by whom.
 * This is what makes execution stateful and traceable rather than a fire-and-forget chain.
 */
public class OrchestrationContext {

    public record DecisionRecord(Instant ts, String stageId, String actor, String decision, String rationale) {}

    private final Map<String, String> artifacts = new ConcurrentHashMap<>();
    private final Map<String, String> facts = new ConcurrentHashMap<>();
    private final List<DecisionRecord> lineage = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Path workspace;
    private final AuditLog audit;

    public OrchestrationContext(Path workspace, AuditLog audit) {
        this.workspace = workspace;
        this.audit = audit;
        try { Files.createDirectories(workspace); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    public Path workspace() { return workspace; }
    public AuditLog audit() { return audit; }

    // ---- artifacts (stage outputs, e.g. requirement spec, design doc, generated code) ----
    public void putArtifact(String name, String content) { artifacts.put(name, content); }
    public String artifact(String name) { return artifacts.get(name); }
    public boolean hasArtifact(String name) { return artifacts.containsKey(name); }
    public void removeArtifact(String name) { artifacts.remove(name); }
    public Map<String, String> artifacts() { return new LinkedHashMap<>(artifacts); }

    // ---- facts (small typed flags/values agents communicate through) ----
    public void putFact(String key, String value) { facts.put(key, value); }
    public String fact(String key) { return facts.get(key); }
    public boolean factIs(String key, String value) { return value.equals(facts.get(key)); }

    // ---- decision lineage ----
    public void recordDecision(String stageId, String actor, String decision, String rationale) {
        lineage.add(new DecisionRecord(Instant.now(), stageId, actor, decision, rationale));
        audit.record(stageId, "DECISION", actor + ": " + decision + " — " + rationale);
    }

    public List<DecisionRecord> lineage() { return List.copyOf(lineage); }

    public String lineageReport() {
        StringBuilder sb = new StringBuilder("\n================ DECISION LINEAGE ================\n");
        synchronized (lineage) {
            for (DecisionRecord d : lineage)
                sb.append(String.format("[%s] %-16s %-22s %s%n    rationale: %s%n",
                        d.ts(), d.stageId(), d.actor(), d.decision(), d.rationale()));
        }
        return sb.append("==================================================").toString();
    }
}
