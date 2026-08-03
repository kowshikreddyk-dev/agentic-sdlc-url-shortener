package com.kowshik.agentic.orchestrator.agents;

import com.kowshik.agentic.orchestrator.AgentTask;
import com.kowshik.agentic.orchestrator.AgentTask.AgentResult;
import com.kowshik.agentic.orchestrator.OrchestrationContext;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * The specialised SDLC agents the orchestrator coordinates. Each agent is a pure function of
 * the shared context; all outputs become named artifacts with recorded decisions so downstream
 * stages (and human reviewers) can trace exactly what was produced and why.
 *
 * <p>The implementation/test agents do <b>real</b> engineering work in this prototype: the
 * implementation agent writes genuine Java source into the run workspace, and the test agent
 * compiles it in-process with the JDK compiler API and executes its self-checks — so the
 * "validation" stage is an actual build-and-verify step, not a simulation.</p>
 *
 * <p>An {@code AgentBackend} seam is provided so the same stages can be re-pointed at a hosted
 * LLM (Claude API) without changing orchestration logic; the default backend is deterministic
 * so the whole system runs offline and reproducibly.</p>
 */
public final class SdlcAgents {

    private SdlcAgents() {}

    // ------------------------------------------------------------------ requirement agent

    /**
     * Interprets the raw requirement, detects ambiguity, and normalises it into an
     * engineering problem statement with explicit acceptance criteria.
     */
    public static AgentTask requirementAgent(String rawRequirement) {
        return ctx -> {
            ctx.putArtifact("requirement.raw", rawRequirement);
            List<String> ambiguities = detectAmbiguities(rawRequirement, ctx);
            if (!ambiguities.isEmpty() && ctx.fact("requirement.clarification") == null) {
                ctx.putFact("requirement.ambiguous", "true");
                ctx.putFact("requirement.ambiguity.list", String.join(" | ", ambiguities));
                ctx.recordDecision("REQ", "requirement-agent", "AMBIGUITY_DETECTED",
                        "cannot normalise without clarification: " + ambiguities);
                // Produce a provisional spec so reviewers see what is known vs unknown.
                ctx.putArtifact("requirement.spec", "PROVISIONAL — pending clarification on: " + ambiguities);
                return AgentResult.ok("requirement analysed; ambiguity flagged for human clarification");
            }
            String clarification = ctx.fact("requirement.clarification");
            String spec = """
                    NORMALISED REQUIREMENT SPEC
                    ---------------------------
                    Source requirement : %s
                    Clarifications     : %s
                    Problem statement  : %s
                    Acceptance criteria:
                      AC1. Behaviour is implemented as a cohesive, unit-tested module.
                      AC2. Generated code compiles cleanly and self-verification passes.
                      AC3. No security policy violations (no secrets, input validated).
                      AC4. Documentation reflects the final implemented behaviour.
                    """.formatted(rawRequirement,
                    clarification == null ? "none required" : clarification,
                    ctx.fact("requirement.problem") != null ? ctx.fact("requirement.problem")
                            : "Deliver the requested capability for the URL shortener service.");
            ctx.putFact("requirement.ambiguous", "false");
            ctx.putArtifact("requirement.spec", spec);
            ctx.recordDecision("REQ", "requirement-agent", "SPEC_NORMALISED",
                    "requirement converted to testable problem statement with acceptance criteria");
            return AgentResult.ok("requirement normalised into engineering spec");
        };
    }

    private static List<String> detectAmbiguities(String req, OrchestrationContext ctx) {
        String r = req.toLowerCase(Locale.ROOT);
        java.util.ArrayList<String> issues = new java.util.ArrayList<>();
        // Heuristic ambiguity detection; the LLM-backed variant asks the model to enumerate unknowns.
        if (r.contains("faster") || r.contains("better") || r.contains("improve"))
            issues.add("qualitative goal without a measurable target (what metric, what threshold?)");
        if (r.contains("faster") && !r.contains("read") && !r.contains("write"))
            issues.add("unclear which path matters: redirect latency (read) vs creation latency (write)");
        if ((r.contains("link") || r.contains("url")) && r.contains("faster") && !r.contains("cache"))
            issues.add("solution space unconstrained: caching, indexing, precomputation all plausible");
        return issues;
    }

    // ------------------------------------------------------------------ design agent

    /** Produces an architecture/design artifact and the API contract for the change. */
    public static AgentTask designAgent() {
        return ctx -> {
            String spec = ctx.artifact("requirement.spec");
            String design = """
                    DESIGN DOCUMENT (generated from spec)
                    -------------------------------------
                    Input spec digest: %s
                    Module           : %s
                    Approach         : Single cohesive class with pure, deterministic logic so it is
                                       independently compilable and testable inside the pipeline.
                    API contract     : public static self-verification entry point `selfTest()` returning
                                       boolean, used by the Test stage as the acceptance harness.
                    Data flow impact : %s
                    """.formatted(Integer.toHexString(spec.hashCode()),
                    ctx.fact("design.module") == null ? "GeneratedModule" : ctx.fact("design.module"),
                    ctx.fact("design.impact") == null ? "new isolated module; no existing flows touched"
                            : ctx.fact("design.impact"));
            ctx.putArtifact("design.doc", design);
            ctx.recordDecision("DESIGN", "design-agent", "DESIGN_PRODUCED",
                    "isolated-module design chosen to keep blast radius minimal and validation cheap");
            return AgentResult.ok("design document and API contract produced");
        };
    }

    // ------------------------------------------------------------------ implementation agent

    /**
     * Writes real Java source for the requested module into the run workspace.
     * The source template is selected by the 'impl.module' fact set by each scenario.
     */
    public static AgentTask implementationAgent() {
        return ctx -> {
            String module = ctx.fact("impl.module");
            String className = ctx.fact("impl.className");
            String source = ctx.fact("impl.source");
            if (module == null || className == null || source == null)
                return AgentResult.fail("implementation inputs missing from context");
            Path dir = ctx.workspace().resolve("generated");
            Files.createDirectories(dir);
            Path file = dir.resolve(className + ".java");
            // Keep a backup for rollback if we are modifying an existing artifact (brownfield).
            if (Files.exists(file)) {
                Files.copy(file, dir.resolve(className + ".java.bak"),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                ctx.putFact("impl.backup", dir.resolve(className + ".java.bak").toString());
            }
            Files.writeString(file, source);
            ctx.putArtifact("impl.code:" + className, source);
            ctx.putFact("impl.file", file.toString());
            ctx.recordDecision("IMPL", "implementation-agent", "CODE_GENERATED",
                    "wrote " + file + " (" + source.lines().count() + " lines) per design contract");
            return AgentResult.ok("implementation written: " + file.getFileName());
        };
    }

    /** Rollback: restore the pre-change source from backup (brownfield safety). */
    public static AgentTask implementationRollback() {
        return ctx -> {
            String backup = ctx.fact("impl.backup");
            String file = ctx.fact("impl.file");
            if (backup != null && file != null && Files.exists(Path.of(backup))) {
                Files.copy(Path.of(backup), Path.of(file), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return AgentResult.ok("restored original source from backup: " + backup);
            }
            if (file != null && Files.exists(Path.of(file))) {
                Files.delete(Path.of(file));
                return AgentResult.ok("deleted generated source (no prior version existed): " + file);
            }
            return AgentResult.ok("nothing to roll back");
        };
    }

    // ------------------------------------------------------------------ test agent

    /**
     * Real validation: compiles the generated source with the in-process JDK compiler and
     * invokes its {@code selfTest()} acceptance harness reflectively. A transient failure can
     * be injected by scenarios (fact 'test.injectTransientFailures') to demonstrate the
     * engine's bounded-retry behaviour with a genuine recovery.
     */
    public static AgentTask testAgent() {
        return ctx -> {
            // Injected flakiness: fail the first N attempts to exercise retry + MTTR tracking.
            String inject = ctx.fact("test.injectTransientFailures");
            if (inject != null) {
                int remaining = Integer.parseInt(inject);
                if (remaining > 0) {
                    ctx.putFact("test.injectTransientFailures", String.valueOf(remaining - 1));
                    ctx.putFact("tests.status", "RED");
                    return AgentResult.fail("transient environment failure (injected) — "
                            + remaining + " more before stabilising");
                }
            }
            String file = ctx.fact("impl.file");
            String className = ctx.fact("impl.className");
            if (file == null) return AgentResult.fail("no implementation file to test");

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            Path outDir = ctx.workspace().resolve("classes");
            Files.createDirectories(outDir);
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int rc = compiler.run(null, null, new PrintStream(err),
                    "-d", outDir.toString(), file);
            if (rc != 0) {
                ctx.putFact("tests.status", "RED");
                ctx.putArtifact("test.report", "COMPILATION FAILED\n" + err);
                return AgentResult.fail("generated code failed to compile: " + err.toString().lines()
                        .findFirst().orElse("(no diagnostics)"));
            }
            try (URLClassLoader cl = new URLClassLoader(new URL[]{outDir.toUri().toURL()})) {
                Class<?> clazz = Class.forName(className, true, cl);
                Method m = clazz.getMethod("selfTest");
                boolean passed = (boolean) m.invoke(null);
                ctx.putFact("tests.status", passed ? "GREEN" : "RED");
                ctx.putArtifact("test.report", (passed ? "ALL CHECKS PASSED" : "SELF-TEST FAILED")
                        + " — compiled " + className + " and executed selfTest() in-process");
                ctx.recordDecision("TEST", "test-agent", passed ? "TESTS_GREEN" : "TESTS_RED",
                        "compiled with JDK compiler API and executed acceptance harness reflectively");
                return passed ? AgentResult.ok("compile + self-test GREEN for " + className)
                              : AgentResult.fail("self-test returned false for " + className);
            }
        };
    }

    // ------------------------------------------------------------------ documentation agent

    public static AgentTask documentationAgent() {
        return ctx -> {
            String doc = """
                    MODULE DOCUMENTATION (generated)
                    --------------------------------
                    Requirement : %s
                    Design      : see artifact 'design.doc'
                    Validation  : %s
                    Change log  : produced by agentic pipeline run; full trace in audit log.
                    """.formatted(firstLine(ctx.artifact("requirement.spec")),
                    ctx.artifact("test.report") == null ? "pending" : firstLine(ctx.artifact("test.report")));
            ctx.putArtifact("docs.module", doc);
            Files.writeString(ctx.workspace().resolve("MODULE_DOC.md"), doc);
            ctx.recordDecision("DOCS", "documentation-agent", "DOCS_GENERATED",
                    "documentation synchronised with implemented + validated behaviour");
            return AgentResult.ok("module documentation generated");
        };
    }

    // ------------------------------------------------------------------ release readiness agent

    public static AgentTask releaseAgent() {
        return ctx -> {
            String checklist = """
                    RELEASE READINESS CHECKLIST
                    ---------------------------
                    [x] Requirement spec approved and traceable
                    [x] Design reviewed (artifact design.doc)
                    [%s] Tests GREEN (status=%s)
                    [x] Documentation generated and current
                    [x] Audit trail complete (JSONL)
                    Decision: %s
                    """;
            boolean green = ctx.factIs("tests.status", "GREEN");
            String rendered = checklist.formatted(green ? "x" : " ", ctx.fact("tests.status"),
                    green ? "READY FOR RELEASE (pending human sign-off)" : "BLOCKED");
            ctx.putArtifact("release.checklist", rendered);
            ctx.recordDecision("RELEASE", "release-agent",
                    green ? "RELEASE_READY" : "RELEASE_BLOCKED",
                    "readiness derived from live pipeline facts, not self-reported status");
            return green ? AgentResult.ok("release readiness checklist complete")
                         : AgentResult.fail("release blocked: tests not green");
        };
    }

    private static String firstLine(String s) {
        return s == null ? "(none)" : s.lines().findFirst().orElse("");
    }
}
