package com.kowshik.agentic.orchestrator;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Embedded policy guardrails for security, compliance and change control. Policies are
 * evaluated by the engine before and after stages; violations block progression and are
 * written to the audit log. Rules are declarative so compliance owners can review them.
 */
public class PolicyEngine {

    public record Violation(String policyId, String detail) {}

    @FunctionalInterface
    public interface PolicyRule {
        List<Violation> check(StageNode stage, OrchestrationContext ctx);
    }

    private final List<PolicyRule> rules = new ArrayList<>();

    public PolicyEngine addRule(PolicyRule r) { rules.add(r); return this; }

    public List<Violation> evaluate(StageNode stage, OrchestrationContext ctx) {
        List<Violation> all = new ArrayList<>();
        for (PolicyRule r : rules) all.addAll(r.check(stage, ctx));
        return all;
    }

    // ---------- standard guardrails ----------

    /** SEC-001: generated artifacts must never contain hard-coded secrets. */
    public static PolicyRule noHardcodedSecrets() {
        Pattern p = Pattern.compile("(?i)(password|api[_-]?key|secret)\\s*=\\s*\"[^\"]+\"");
        return (stage, ctx) -> {
            List<Violation> v = new ArrayList<>();
            ctx.artifacts().forEach((name, content) -> {
                if (p.matcher(content).find())
                    v.add(new Violation("SEC-001", "possible hard-coded secret in artifact '" + name + "'"));
            });
            return v;
        };
    }

    /** CHG-001: change control — HIGH-impact stages must be flagged for human approval. */
    public static PolicyRule highImpactRequiresApproval() {
        return (stage, ctx) -> {
            if (stage.impact() == StageNode.Impact.HIGH && !stage.requiresApproval())
                return List.of(new Violation("CHG-001",
                        "stage '" + stage.id() + "' is HIGH impact but has no approval checkpoint"));
            return List.of();
        };
    }

    /** REL-001: release readiness — release stage may not run unless tests reported green. */
    public static PolicyRule releaseRequiresGreenTests(String releaseStageId) {
        return (stage, ctx) -> {
            if (stage.id().equals(releaseStageId) && !ctx.factIs("tests.status", "GREEN"))
                return List.of(new Violation("REL-001", "release blocked: test status is "
                        + ctx.fact("tests.status") + ", expected GREEN"));
            return List.of();
        };
    }
}
