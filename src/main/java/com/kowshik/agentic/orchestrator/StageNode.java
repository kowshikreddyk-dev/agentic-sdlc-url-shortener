package com.kowshik.agentic.orchestrator;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A node in the SDLC dependency graph. Each node carries its own governance contract:
 * entry/exit gates, impact classification, bounded retry budget, optional fallback and
 * rollback actions, and whether human approval is required before execution.
 */
public class StageNode {

    public enum Impact { LOW, MEDIUM, HIGH }

    private final String id;
    private final String name;
    private final Set<String> dependsOn;
    private final AgentTask task;
    private final Gate entryGate;
    private final Gate exitGate;
    private final AgentTask fallback;      // optional alternate path when retries are exhausted
    private final AgentTask rollback;      // compensating action if this stage must be undone
    private final int maxRetries;
    private final long retryBackoffMs;
    private final boolean requiresApproval;
    private final Impact impact;

    private StageNode(Builder b) {
        this.id = b.id; this.name = b.name; this.dependsOn = b.dependsOn; this.task = b.task;
        this.entryGate = b.entryGate; this.exitGate = b.exitGate; this.fallback = b.fallback;
        this.rollback = b.rollback; this.maxRetries = b.maxRetries; this.retryBackoffMs = b.retryBackoffMs;
        this.requiresApproval = b.requiresApproval; this.impact = b.impact;
    }

    public String id() { return id; }
    public String name() { return name; }
    public Set<String> dependsOn() { return dependsOn; }
    public AgentTask task() { return task; }
    public Gate entryGate() { return entryGate; }
    public Gate exitGate() { return exitGate; }
    public AgentTask fallback() { return fallback; }
    public AgentTask rollback() { return rollback; }
    public int maxRetries() { return maxRetries; }
    public long retryBackoffMs() { return retryBackoffMs; }
    public boolean requiresApproval() { return requiresApproval; }
    public Impact impact() { return impact; }

    public static Builder builder(String id, String name) { return new Builder(id, name); }

    public static class Builder {
        private final String id;
        private final String name;
        private final Set<String> dependsOn = new LinkedHashSet<>();
        private AgentTask task = ctx -> AgentTask.AgentResult.ok("no-op");
        private Gate entryGate = Gate.alwaysPass();
        private Gate exitGate = Gate.alwaysPass();
        private AgentTask fallback;
        private AgentTask rollback;
        private int maxRetries = 2;
        private long retryBackoffMs = 200;
        private boolean requiresApproval = false;
        private Impact impact = Impact.LOW;

        private Builder(String id, String name) { this.id = id; this.name = name; }

        public Builder dependsOn(String... ids) { for (String s : ids) dependsOn.add(s); return this; }
        public Builder task(AgentTask t) { this.task = t; return this; }
        public Builder entryGate(Gate g) { this.entryGate = g; return this; }
        public Builder exitGate(Gate g) { this.exitGate = g; return this; }
        public Builder fallback(AgentTask f) { this.fallback = f; return this; }
        public Builder rollback(AgentTask r) { this.rollback = r; return this; }
        public Builder maxRetries(int n) { this.maxRetries = n; return this; }
        public Builder retryBackoffMs(long ms) { this.retryBackoffMs = ms; return this; }
        public Builder requiresApproval() { this.requiresApproval = true; return this; }
        public Builder impact(Impact i) { this.impact = i; return this; }
        public StageNode build() { return new StageNode(this); }
    }
}
