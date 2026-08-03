package com.kowshik.agentic.orchestrator;

/**
 * A gate is a governance checkpoint evaluated before (entry) or after (exit) a stage runs.
 * Entry gates verify preconditions (required upstream artifacts, policy state).
 * Exit gates verify the stage's outputs meet acceptance criteria before downstream stages unlock.
 */
@FunctionalInterface
public interface Gate {

    GateResult evaluate(OrchestrationContext ctx);

    record GateResult(boolean passed, String reason, boolean needsClarification) {
        public static GateResult pass(String reason) { return new GateResult(true, reason, false); }
        public static GateResult fail(String reason) { return new GateResult(false, reason, false); }
        public static GateResult clarify(String reason) { return new GateResult(false, reason, true); }
    }

    static Gate alwaysPass() { return ctx -> GateResult.pass("no gate conditions"); }

    /** Entry gate requiring named artifacts produced by upstream stages. */
    static Gate requiresArtifacts(String... names) {
        return ctx -> {
            for (String n : names) {
                if (!ctx.hasArtifact(n)) return GateResult.fail("missing required artifact: " + n);
            }
            return GateResult.pass("all required artifacts present: " + String.join(", ", names));
        };
    }
}
