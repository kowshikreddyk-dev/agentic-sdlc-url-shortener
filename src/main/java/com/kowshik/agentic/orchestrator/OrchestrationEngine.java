package com.kowshik.agentic.orchestrator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The agentic orchestration engine — coordinates the SDLC lifecycle over an explicit
 * dependency graph with governance controls:
 *
 * <ul>
 *   <li><b>Wavefront execution</b>: at each step, every stage whose dependencies are satisfied
 *       runs in parallel; a synchronization barrier joins the wave before the next is scheduled.
 *       This yields non-linear sequential + parallel paths rather than a linear chain.</li>
 *   <li><b>Entry/exit gates</b>: preconditions and acceptance criteria per stage.</li>
 *   <li><b>Human approval checkpoints</b>: HIGH-impact stages block on an {@link ApprovalService}.</li>
 *   <li><b>Bounded retries + fallback</b>: per-stage retry budget with backoff, then an optional
 *       fallback path before the stage is declared failed.</li>
 *   <li><b>Rollback + safe-stop</b>: on unrecoverable failure, compensating rollback actions run
 *       in reverse completion order and the run halts in a safe, auditable state.</li>
 *   <li><b>Policy guardrails</b>: {@link PolicyEngine} rules evaluated before and after stages.</li>
 *   <li><b>Dynamic re-planning</b>: {@link #replanFrom(String, String)} invalidates the downstream
 *       closure of a changed stage and re-executes it while preserving context and lineage.</li>
 *   <li><b>Audit + metrics</b>: every event lands in the {@link AuditLog}; reliability metrics
 *       (success rate, retries, rollbacks, MTTR, e2e latency) are tracked in {@link Metrics}.</li>
 * </ul>
 */
public class OrchestrationEngine {

    public enum RunState { SUCCEEDED, SAFE_STOPPED, APPROVAL_DENIED }

    /** Hook invoked when a stage's exit gate reports it needs human clarification. */
    @FunctionalInterface
    public interface ClarificationHandler {
        /** @return true if clarification was provided (stage will be retried), false to safe-stop. */
        boolean clarify(String stageId, String question, OrchestrationContext ctx);
    }

    private final DependencyGraph graph;
    private final OrchestrationContext ctx;
    private final ApprovalService approvals;
    private final PolicyEngine policies;
    private final Metrics metrics;
    private final ClarificationHandler clarificationHandler;

    private final Set<String> completed = new HashSet<>();
    private final List<String> completionOrder = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean safeStopRequested = false;

    public OrchestrationEngine(DependencyGraph graph, OrchestrationContext ctx, ApprovalService approvals,
                               PolicyEngine policies, Metrics metrics, ClarificationHandler clarificationHandler) {
        graph.validate();
        this.graph = graph;
        this.ctx = ctx;
        this.approvals = approvals;
        this.policies = policies;
        this.metrics = metrics;
        this.clarificationHandler = clarificationHandler;
    }

    public Metrics metrics() { return metrics; }
    public OrchestrationContext context() { return ctx; }

    /** External safe-stop control (e.g. operator abort). */
    public void requestSafeStop() { safeStopRequested = true; }

    // ------------------------------------------------------------------ run loop

    public RunState run() {
        metrics.markRunStart();
        ctx.audit().record("ENGINE", "RUN_START", "stages=" + graph.nodes().keySet());
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors()));
        try {
            while (completed.size() < graph.nodes().size()) {
                if (safeStopRequested) return finish(RunState.SAFE_STOPPED, "safe-stop requested");

                List<StageNode> wave = graph.ready(completed);
                if (wave.isEmpty())
                    return finish(RunState.SAFE_STOPPED, "no runnable stages — blocked graph, halting safely");

                ctx.audit().record("ENGINE", "WAVE_SCHEDULED",
                        "parallel wave: " + wave.stream().map(StageNode::id).toList());

                List<Future<StageOutcome>> futures = new ArrayList<>();
                for (StageNode node : wave) {
                    Callable<StageOutcome> c = () -> executeStage(node);
                    futures.add(pool.submit(c));
                }
                for (int i = 0; i < wave.size(); i++) {
                    StageNode node = wave.get(i);
                    StageOutcome outcome;
                    try {
                        outcome = futures.get(i).get();
                    } catch (Exception e) {
                        outcome = StageOutcome.FAILED;
                        ctx.audit().record(node.id(), "STAGE_ERROR", "unhandled: " + e.getMessage());
                    }
                    switch (outcome) {
                        case SUCCEEDED -> {
                            completed.add(node.id());
                            completionOrder.add(node.id());
                        }
                        case APPROVAL_DENIED -> {
                            rollbackCompleted("approval denied at " + node.id());
                            return finish(RunState.APPROVAL_DENIED, "human denied approval for " + node.id());
                        }
                        case FAILED -> {
                            rollbackCompleted("unrecoverable failure at " + node.id());
                            return finish(RunState.SAFE_STOPPED, "stage " + node.id() + " failed after retries/fallback");
                        }
                    }
                }
            }
            return finish(RunState.SUCCEEDED, "all stages completed");
        } finally {
            pool.shutdownNow();
        }
    }

    private RunState finish(RunState state, String reason) {
        metrics.markRunEnd();
        ctx.audit().record("ENGINE", "RUN_END", state + ": " + reason);
        return state;
    }

    // ------------------------------------------------------------------ stage execution

    private enum StageOutcome { SUCCEEDED, FAILED, APPROVAL_DENIED }

    private StageOutcome executeStage(StageNode node) {
        long start = System.currentTimeMillis();
        Metrics.StageMetrics sm = metrics.stage(node.id());

        // ---- policy pre-check (change control, structural rules) ----
        var preViolations = policies.evaluate(node, ctx);
        if (!preViolations.isEmpty()) {
            preViolations.forEach(v -> ctx.audit().record(node.id(), "POLICY_VIOLATION", v.policyId() + ": " + v.detail()));
            metrics.recordFailure(node.id());
            return StageOutcome.FAILED;
        }

        // ---- entry gate ----
        Gate.GateResult entry = node.entryGate().evaluate(ctx);
        ctx.audit().record(node.id(), entry.passed() ? "ENTRY_GATE_PASS" : "ENTRY_GATE_FAIL", entry.reason());
        if (!entry.passed()) { metrics.recordFailure(node.id()); return StageOutcome.FAILED; }

        // ---- human approval checkpoint for high-impact actions ----
        if (node.requiresApproval()) {
            var decision = approvals.requestApproval(node.id(), node.name(), ctx);
            ctx.recordDecision(node.id(), decision.approver(),
                    decision.approved() ? "APPROVED" : "DENIED", decision.rationale());
            if (!decision.approved()) return StageOutcome.APPROVAL_DENIED;
        }

        // ---- bounded retry loop: task + exit gate ----
        int attempt = 0;
        while (attempt <= node.maxRetries()) {
            if (safeStopRequested) return StageOutcome.FAILED;
            attempt++;
            sm.attempts++;
            try {
                ctx.audit().record(node.id(), "AGENT_START", node.name() + " (attempt " + attempt + ")");
                AgentTask.AgentResult result = node.task().execute(ctx);
                if (result.success()) {
                    Gate.GateResult exit = node.exitGate().evaluate(ctx);
                    ctx.audit().record(node.id(), exit.passed() ? "EXIT_GATE_PASS" : "EXIT_GATE_FAIL", exit.reason());
                    if (exit.passed()) {
                        if (sm.firstFailure != null) metrics.recordRecovery(node.id());
                        sm.succeeded = true;
                        sm.latencyMs = System.currentTimeMillis() - start;
                        ctx.audit().record(node.id(), "STAGE_SUCCESS", result.summary());
                        return StageOutcome.SUCCEEDED;
                    }
                    if (exit.needsClarification()) {
                        metrics.recordFailure(node.id());
                        ctx.audit().record(node.id(), "CLARIFICATION_NEEDED", exit.reason());
                        boolean provided = clarificationHandler != null
                                && clarificationHandler.clarify(node.id(), exit.reason(), ctx);
                        if (!provided) return StageOutcome.FAILED;
                        metrics.recordReplan();
                        ctx.audit().record(node.id(), "REPLAN_INTRA_STAGE",
                                "clarification received; re-executing stage with updated context");
                        continue; // clarification consumes an attempt to keep the budget bounded
                    }
                    metrics.recordFailure(node.id());
                } else {
                    metrics.recordFailure(node.id());
                    ctx.audit().record(node.id(), "AGENT_FAILURE", result.summary());
                }
            } catch (Exception e) {
                metrics.recordFailure(node.id());
                ctx.audit().record(node.id(), "AGENT_EXCEPTION", String.valueOf(e.getMessage()));
            }
            if (attempt <= node.maxRetries()) {
                sm.retries++;
                ctx.audit().record(node.id(), "RETRY_SCHEDULED",
                        "attempt " + attempt + " failed; backing off " + node.retryBackoffMs() + " ms");
                sleep(node.retryBackoffMs() * attempt); // linear backoff
            }
        }

        // ---- fallback path after retry budget exhausted ----
        if (node.fallback() != null) {
            try {
                ctx.audit().record(node.id(), "FALLBACK_START", "retry budget exhausted; executing fallback path");
                AgentTask.AgentResult fb = node.fallback().execute(ctx);
                if (fb.success()) {
                    Gate.GateResult exit = node.exitGate().evaluate(ctx);
                    if (exit.passed()) {
                        metrics.recordRecovery(node.id());
                        sm.succeeded = true;
                        sm.latencyMs = System.currentTimeMillis() - start;
                        ctx.audit().record(node.id(), "FALLBACK_SUCCESS", fb.summary());
                        return StageOutcome.SUCCEEDED;
                    }
                }
                ctx.audit().record(node.id(), "FALLBACK_FAILED", fb.summary());
            } catch (Exception e) {
                ctx.audit().record(node.id(), "FALLBACK_EXCEPTION", String.valueOf(e.getMessage()));
            }
        }
        sm.latencyMs = System.currentTimeMillis() - start;
        return StageOutcome.FAILED;
    }

    // ------------------------------------------------------------------ rollback / safe-stop

    private void rollbackCompleted(String cause) {
        ctx.audit().record("ENGINE", "ROLLBACK_BEGIN", cause + "; compensating in reverse completion order");
        List<String> reversed = new ArrayList<>(completionOrder);
        Collections.reverse(reversed);
        for (String id : reversed) {
            StageNode n = graph.node(id);
            if (n.rollback() == null) continue;
            try {
                AgentTask.AgentResult r = n.rollback().execute(ctx);
                metrics.recordRollback();
                ctx.audit().record(id, "ROLLBACK_EXECUTED", r.summary());
            } catch (Exception e) {
                ctx.audit().record(id, "ROLLBACK_FAILED", String.valueOf(e.getMessage()));
            }
        }
        ctx.audit().record("ENGINE", "SAFE_STOP", "engine halted in a safe, auditable state");
    }

    // ------------------------------------------------------------------ dynamic re-planning

    /**
     * Invalidate a stage and everything downstream of it (because an upstream output changed),
     * then re-execute the affected subgraph. Context, artifacts and decision lineage from
     * unaffected stages are preserved — this is stateful re-planning, not a restart.
     */
    public RunState replanFrom(String stageId, String reason) {
        Set<String> invalidated = graph.downstreamClosure(stageId);
        completed.removeAll(invalidated);
        completionOrder.removeAll(invalidated);
        metrics.recordReplan();
        ctx.audit().record("ENGINE", "REPLAN", "upstream change at '" + stageId + "' (" + reason
                + "); invalidated downstream closure " + invalidated + "; re-executing affected subgraph");
        return run();
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
