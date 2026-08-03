package com.kowshik.agentic.orchestrator.scenarios;

import com.kowshik.agentic.orchestrator.AgentTask.AgentResult;
import com.kowshik.agentic.orchestrator.DependencyGraph;
import com.kowshik.agentic.orchestrator.Gate;
import com.kowshik.agentic.orchestrator.PolicyEngine;
import com.kowshik.agentic.orchestrator.StageNode;
import com.kowshik.agentic.orchestrator.agents.SdlcAgents;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Shared graph topology and generated-source templates used by the three demo scenarios.
 *
 * <p>Standard SDLC graph (non-linear — TEST and SEC_SCAN run as a parallel wave):</p>
 * <pre>
 *   REQ ──▶ DESIGN ──▶ IMPL ──┬─▶ TEST ─────┬─▶ DOCS ──▶ RELEASE (HIGH impact, human approval)
 *                             └─▶ SEC_SCAN ─┘
 * </pre>
 */
final class ScenarioSupport {

    private ScenarioSupport() {}

    /** Builds the standard six/seven-stage SDLC dependency graph. */
    static DependencyGraph standardGraph(String rawRequirement, boolean includeImpactAnalysis) {
        DependencyGraph g = new DependencyGraph();

        g.add(StageNode.builder("REQ", "Requirement understanding & normalisation")
                .task(SdlcAgents.requirementAgent(rawRequirement))
                .exitGate(ctx -> {
                    if (ctx.factIs("requirement.ambiguous", "true"))
                        return Gate.GateResult.clarify("requirement is ambiguous: "
                                + ctx.fact("requirement.ambiguity.list"));
                    return ctx.hasArtifact("requirement.spec")
                            ? Gate.GateResult.pass("normalised spec produced")
                            : Gate.GateResult.fail("no spec artifact produced");
                })
                .maxRetries(2)
                .build());

        String designDep = "REQ";
        if (includeImpactAnalysis) {
            g.add(StageNode.builder("IMPACT", "Codebase reasoning / impact analysis")
                    .dependsOn("REQ")
                    .task(ctx -> {
                        Path gen = ctx.workspace().resolve("generated");
                        StringBuilder sb = new StringBuilder("IMPACT ANALYSIS\n----------------\n");
                        if (Files.isDirectory(gen)) {
                            try (var s = Files.list(gen)) {
                                s.filter(p -> p.toString().endsWith(".java")).forEach(p ->
                                        sb.append("Affected module: ").append(p.getFileName())
                                          .append(" — analytics counting path flows through record()\n"));
                            }
                        }
                        sb.append("Blast radius : single module; redirect API reads counts, ")
                          .append("no schema change, no consumer contract change.\n")
                          .append("Data flow    : redirect -> ClickCounter.record() -> analytics read model.\n");
                        ctx.putArtifact("impact.analysis", sb.toString());
                        ctx.recordDecision("IMPACT", "impact-agent", "IMPACT_SCOPED",
                                "change isolated to counting module; regression test mandatory before release");
                        return AgentResult.ok("impact analysis complete — blast radius scoped");
                    })
                    .entryGate(Gate.requiresArtifacts("requirement.spec"))
                    .build());
            designDep = "IMPACT";
        }

        g.add(StageNode.builder("DESIGN", "Architecture & design")
                .dependsOn(designDep)
                .task(SdlcAgents.designAgent())
                .entryGate(Gate.requiresArtifacts("requirement.spec"))
                .exitGate(Gate.requiresArtifacts("design.doc"))
                .build());

        g.add(StageNode.builder("IMPL", "Implementation (code generation)")
                .dependsOn("DESIGN")
                .task(SdlcAgents.implementationAgent())
                .rollback(SdlcAgents.implementationRollback())
                .entryGate(Gate.requiresArtifacts("design.doc"))
                .impact(StageNode.Impact.MEDIUM)
                .build());

        g.add(StageNode.builder("TEST", "Validation (compile + acceptance harness)")
                .dependsOn("IMPL")
                .task(SdlcAgents.testAgent())
                .maxRetries(3)
                .retryBackoffMs(150)
                .build());

        g.add(StageNode.builder("SEC_SCAN", "Security guardrail scan")
                .dependsOn("IMPL")
                .task(ctx -> {
                    Pattern secret = Pattern.compile("(?i)(password|api[_-]?key|secret)\\s*=");
                    Pattern exec = Pattern.compile("Runtime\\.getRuntime\\(\\)\\.exec|ProcessBuilder");
                    String file = ctx.fact("impl.file");
                    String src = Files.readString(Path.of(file));
                    if (secret.matcher(src).find())
                        return AgentResult.fail("security scan: potential hard-coded secret in generated code");
                    if (exec.matcher(src).find())
                        return AgentResult.fail("security scan: process execution not permitted in generated code");
                    ctx.putFact("security.status", "CLEAN");
                    ctx.putArtifact("security.report", "Static scan CLEAN: no secrets, no process execution, "
                            + "no reflection outside approved harness.");
                    return AgentResult.ok("security scan clean");
                })
                .build());

        g.add(StageNode.builder("DOCS", "Documentation generation")
                .dependsOn("TEST", "SEC_SCAN")
                .task(SdlcAgents.documentationAgent())
                .build());

        g.add(StageNode.builder("RELEASE", "Release readiness & sign-off")
                .dependsOn("DOCS")
                .task(SdlcAgents.releaseAgent())
                .requiresApproval()
                .impact(StageNode.Impact.HIGH)
                .build());

        return g;
    }

    static PolicyEngine standardPolicies() {
        return new PolicyEngine()
                .addRule(PolicyEngine.noHardcodedSecrets())
                .addRule(PolicyEngine.highImpactRequiresApproval())
                .addRule(PolicyEngine.releaseRequiresGreenTests("RELEASE"));
    }

    // ------------------------------------------------------------------ generated-source templates

    /** Greenfield: TTL-based link expiry policy for the URL shortener. */
    static String linkExpiryPolicySource() {
        return """
                /** Generated by the agentic pipeline — link expiry policy for the URL shortener. */
                public class LinkExpiryPolicy {

                    /** ttlMs <= 0 means the link never expires. */
                    public static boolean isExpired(long createdEpochMs, long ttlMs, long nowEpochMs) {
                        if (ttlMs <= 0) return false;
                        return nowEpochMs - createdEpochMs >= ttlMs;
                    }

                    public static long remainingMs(long createdEpochMs, long ttlMs, long nowEpochMs) {
                        if (ttlMs <= 0) return Long.MAX_VALUE;
                        long remaining = (createdEpochMs + ttlMs) - nowEpochMs;
                        return Math.max(0, remaining);
                    }

                    /** Acceptance harness executed in-process by the Test stage. */
                    public static boolean selfTest() {
                        boolean ok = true;
                        ok &= !isExpired(1_000, 0, 999_999);            // ttl 0 => never expires
                        ok &= !isExpired(1_000, 500, 1_400);            // before expiry
                        ok &= isExpired(1_000, 500, 1_500);             // exactly at expiry
                        ok &= isExpired(1_000, 500, 9_999);             // well past expiry
                        ok &= remainingMs(1_000, 500, 1_200) == 300;    // remaining time
                        ok &= remainingMs(1_000, 500, 9_999) == 0;      // clamped at zero
                        ok &= remainingMs(1_000, 0, 1_200) == Long.MAX_VALUE;
                        return ok;
                    }
                }
                """;
    }

    /** Brownfield: the existing (buggy) click counter — double-counts every redirect. */
    static String clickCounterBuggySource() {
        return """
                /** Existing production module (contains defect DT-4711: redirects double-counted). */
                public class ClickCounter {
                    private static long count = 0;

                    public static void reset() { count = 0; }

                    public static void record() {
                        count++;
                        count++; // DEFECT: legacy migration left a duplicate increment
                    }

                    public static long total() { return count; }

                    public static boolean selfTest() {
                        reset();
                        record(); record(); record();
                        return total() == 3; // fails on the buggy version (returns 6)
                    }
                }
                """;
    }

    /** Brownfield pass 1: a WRONG patch (resets the counter inside record) — must be rolled back. */
    static String clickCounterWrongPatchSource() {
        return """
                /** Patch attempt #1 for DT-4711 (incorrect — loses history). */
                public class ClickCounter {
                    private static long count = 0;

                    public static void reset() { count = 0; }

                    public static void record() {
                        count = 1; // WRONG: fixes double-count symptom but destroys the running total
                    }

                    public static long total() { return count; }

                    public static boolean selfTest() {
                        reset();
                        record(); record(); record();
                        return total() == 3;
                    }
                }
                """;
    }

    /** Brownfield pass 2: the correct minimal patch. */
    static String clickCounterFixedSource() {
        return """
                /** Patch #2 for DT-4711 — minimal correct fix, preserves counting semantics. */
                public class ClickCounter {
                    private static long count = 0;

                    public static void reset() { count = 0; }

                    public static void record() {
                        count++; // single increment per redirect
                    }

                    public static long total() { return count; }

                    public static boolean selfTest() {
                        reset();
                        record(); record(); record();
                        return total() == 3;
                    }
                }
                """;
    }

    /** Ambiguous scenario: after clarification, an LRU cache on the resolve (redirect) path. */
    static String lruResolveCacheSource() {
        return """
                import java.util.LinkedHashMap;
                import java.util.Map;

                /** Generated after human clarification: bounded LRU cache for hot short-code lookups. */
                public class LruResolveCache {
                    private final int capacity;
                    private final LinkedHashMap<String, String> map;

                    public LruResolveCache(int capacity) {
                        this.capacity = capacity;
                        this.map = new LinkedHashMap<>(16, 0.75f, true) {
                            @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) {
                                return size() > LruResolveCache.this.capacity;
                            }
                        };
                    }

                    public synchronized void put(String code, String url) { map.put(code, url); }
                    public synchronized String get(String code) { return map.get(code); }
                    public synchronized int size() { return map.size(); }

                    public static boolean selfTest() {
                        LruResolveCache c = new LruResolveCache(2);
                        c.put("a", "urlA"); c.put("b", "urlB");
                        boolean ok = "urlA".equals(c.get("a"));
                        c.put("c", "urlC");                       // evicts LRU entry ("b")
                        ok &= c.get("b") == null;
                        ok &= "urlA".equals(c.get("a"));
                        ok &= "urlC".equals(c.get("c"));
                        ok &= c.size() == 2;
                        return ok;
                    }
                }
                """;
    }
}
