package com.kowshik.agentic.orchestrator.scenarios;

import com.kowshik.agentic.orchestrator.ApprovalService;
import com.kowshik.agentic.orchestrator.AuditLog;
import com.kowshik.agentic.orchestrator.DependencyGraph;
import com.kowshik.agentic.orchestrator.Metrics;
import com.kowshik.agentic.orchestrator.OrchestrationContext;
import com.kowshik.agentic.orchestrator.OrchestrationEngine;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Entry point for the three demonstration scenarios required by the assignment:
 *
 * <ol>
 *   <li><b>greenfield</b> — new capability (expiring short links) through the full governed
 *       SDLC graph, including a parallel TEST + SEC_SCAN wave and a human release approval.</li>
 *   <li><b>brownfield</b> — defect fix on an existing module, demonstrating impact analysis,
 *       a failed patch that triggers automatic rollback + safe-stop, dynamic re-planning with a
 *       corrected patch, injected transient test flakiness recovered by bounded retries (MTTR).</li>
 *   <li><b>ambiguous</b> — an underspecified requirement ("make links faster") caught by the
 *       requirement agent, paused for human clarification, then re-planned and executed.</li>
 * </ol>
 *
 * Usage: {@code java ... scenarios.Main [greenfield|brownfield|ambiguous|all] [--interactive]}
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        String which = args.length > 0 ? args[0] : "all";
        boolean interactive = java.util.Arrays.asList(args).contains("--interactive");
        ApprovalService approvals = interactive
                ? new ApprovalService.ConsoleApproval()
                : new ApprovalService.AutoApproval();

        Path base = Path.of(System.getProperty("agentic.workdir", "target/agentic-runs"));
        Files.createDirectories(base);

        if (which.equals("greenfield") || which.equals("all")) runGreenfield(base, approvals);
        if (which.equals("brownfield") || which.equals("all")) runBrownfield(base, approvals);
        if (which.equals("ambiguous")  || which.equals("all")) runAmbiguous(base, approvals);
    }

    // ------------------------------------------------------------------ scenario 1: greenfield

    static void runGreenfield(Path base, ApprovalService approvals) throws Exception {
        banner("SCENARIO 1 — GREENFIELD: add expiring short links (TTL) to the URL shortener");
        Path ws = base.resolve("greenfield");
        OrchestrationContext ctx = new OrchestrationContext(ws, new AuditLog(ws.resolve("audit.jsonl")));

        // Scenario inputs the design/implementation agents consume.
        ctx.putFact("requirement.problem",
                "Short links must support an optional TTL; expired links stop redirecting (HTTP 410).");
        ctx.putFact("design.module", "LinkExpiryPolicy");
        ctx.putFact("impl.module", "expiry");
        ctx.putFact("impl.className", "LinkExpiryPolicy");
        ctx.putFact("impl.source", ScenarioSupport.linkExpiryPolicySource());

        DependencyGraph graph = ScenarioSupport.standardGraph(
                "Add support for expiring short links: a link may carry a TTL after which it must "
                        + "no longer redirect. Links without a TTL never expire.", false);

        OrchestrationEngine engine = new OrchestrationEngine(graph, ctx, approvals,
                ScenarioSupport.standardPolicies(), new Metrics(), null);
        OrchestrationEngine.RunState state = engine.run();

        System.out.println(engine.metrics().report());
        System.out.println(ctx.lineageReport());
        System.out.println("\nGreenfield final state: " + state);
    }

    // ------------------------------------------------------------------ scenario 2: brownfield

    static void runBrownfield(Path base, ApprovalService approvals) throws Exception {
        banner("SCENARIO 2 — BROWNFIELD: fix DT-4711 (analytics double-counts redirects)");
        Path ws = base.resolve("brownfield");
        OrchestrationContext ctx = new OrchestrationContext(ws, new AuditLog(ws.resolve("audit.jsonl")));

        // Seed the "existing codebase": the buggy production module the pipeline must reason about.
        Path gen = ws.resolve("generated");
        Files.createDirectories(gen);
        Files.writeString(gen.resolve("ClickCounter.java"), ScenarioSupport.clickCounterBuggySource());

        ctx.putFact("requirement.problem",
                "Analytics click totals are exactly double the true redirect count (defect DT-4711).");
        ctx.putFact("design.module", "ClickCounter (patch)");
        ctx.putFact("design.impact",
                "modifies existing counting module; redirect API and analytics read model unchanged");
        ctx.putFact("impl.module", "analytics-patch");
        ctx.putFact("impl.className", "ClickCounter");

        // ---- PASS 1: an incorrect patch. TEST will fail every attempt; the engine must roll the
        //      implementation back to the original source and safe-stop.
        ctx.putFact("impl.source", ScenarioSupport.clickCounterWrongPatchSource());

        DependencyGraph graph = ScenarioSupport.standardGraph(
                "Fix defect DT-4711: every redirect is counted twice in link analytics. "
                        + "Preserve existing totals and public API.", true);

        OrchestrationEngine engine = new OrchestrationEngine(graph, ctx, approvals,
                ScenarioSupport.standardPolicies(), new Metrics(), null);

        System.out.println("\n--- pass 1: applying patch attempt #1 (will fail validation) ---");
        OrchestrationEngine.RunState pass1 = engine.run();
        System.out.println("Pass 1 state: " + pass1 + "  (expected SAFE_STOPPED with rollback executed)");

        // ---- PASS 2: upstream output changed (a corrected patch). Dynamically re-plan from IMPL:
        //      the engine invalidates the downstream closure and re-executes only what is affected,
        //      preserving REQ/IMPACT/DESIGN context and lineage. Transient test flakiness is
        //      injected to demonstrate bounded retries and MTTR measurement.
        System.out.println("\n--- pass 2: corrected patch prepared; dynamic re-plan from IMPL ---");
        ctx.putFact("impl.source", ScenarioSupport.clickCounterFixedSource());
        ctx.putFact("test.injectTransientFailures", "1"); // first TEST attempt fails, retry recovers
        OrchestrationEngine.RunState pass2 = engine.replanFrom("IMPL",
                "patch source revised after failed validation of attempt #1");

        System.out.println(engine.metrics().report());
        System.out.println(ctx.lineageReport());
        System.out.println("\nBrownfield final state: " + pass2);
    }

    // ------------------------------------------------------------------ scenario 3: ambiguous

    static void runAmbiguous(Path base, ApprovalService approvals) throws Exception {
        banner("SCENARIO 3 — AMBIGUOUS: \"make links faster\"");
        Path ws = base.resolve("ambiguous");
        OrchestrationContext ctx = new OrchestrationContext(ws, new AuditLog(ws.resolve("audit.jsonl")));

        DependencyGraph graph = ScenarioSupport.standardGraph("make links faster", false);

        // The clarification handler simulates the human product/engineering conversation the
        // requirement agent's ambiguity detection triggers. With --interactive this would be
        // a real prompt; the clarification is recorded in decision lineage either way.
        OrchestrationEngine.ClarificationHandler human = (stageId, question, c) -> {
            System.out.println("\n  [human] Clarification requested by " + stageId + ": " + question);
            String answer = "Optimise the redirect (read) path. Target: p95 resolve latency < 5 ms at "
                    + "10k RPS. Approved approach: bounded in-memory LRU cache in front of the store; "
                    + "capacity 10k entries; correctness over raw speed.";
            System.out.println("  [human] Answer: " + answer);
            c.putFact("requirement.clarification", answer);
            c.putFact("requirement.ambiguous", "false");
            c.putFact("requirement.problem",
                    "Reduce p95 redirect resolve latency below 5 ms using a bounded LRU cache.");
            c.putFact("design.module", "LruResolveCache");
            c.putFact("impl.module", "resolve-cache");
            c.putFact("impl.className", "LruResolveCache");
            c.putFact("impl.source", ScenarioSupport.lruResolveCacheSource());
            c.recordDecision(stageId, "human-reviewer", "CLARIFICATION_PROVIDED", answer);
            return true;
        };

        OrchestrationEngine engine = new OrchestrationEngine(graph, ctx, approvals,
                ScenarioSupport.standardPolicies(), new Metrics(), human);
        OrchestrationEngine.RunState state = engine.run();

        System.out.println(engine.metrics().report());
        System.out.println(ctx.lineageReport());
        System.out.println("\nAmbiguous final state: " + state);
    }

    private static void banner(String title) {
        String line = "=".repeat(Math.max(60, title.length() + 4));
        System.out.printf("%n%s%n= %s%n%s%n", line, title, line);
    }
}
