# Agentic SDLC URL Shortener

Interview assignment submission — **Agentic-Proficient Software Engineer**.

Two things live in this repository, matching the assignment's two halves:

1. **A working URL shortener service** (Spring Boot 3, Java 17) — REST APIs to create short links,
   redirect, and expose click analytics, with TTL expiry and per-client rate limiting.
2. **An agentic SDLC orchestration engine** (pure Java, zero dependencies) — the critical
   differentiator. It coordinates requirement → design → implementation → validation →
   documentation → release over an **explicit dependency graph** with entry/exit gates, parallel
   execution waves, human approval checkpoints, bounded retries, fallback, rollback, safe-stop,
   policy guardrails, audit-grade traceability, reliability metrics, and dynamic re-planning.

The orchestrator is not a mock: its implementation agent writes real Java source into a run
workspace, and its test agent **compiles that source in-process with the JDK compiler API and
executes its acceptance harness**. Validation is a real build-and-verify step.

---

## Prerequisites

- **JDK 17+** (JDK 21 recommended)
- **Maven 3.9+**
- No network services, no API keys, no Docker required — everything runs locally and offline.

## Build & test

```bash
mvn clean test          # compiles everything and runs the full unit + integration test suite
```

## Run the URL shortener service

```bash
mvn spring-boot:run     # starts on http://localhost:8080 (H2 in-memory storage)
```

### API quick tour

```bash
# 1. Create a short link (optional ttlSeconds for expiring links)
curl -s -X POST localhost:8080/api/v1/links \
  -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/some/very/long/article/url","ttlSeconds":3600}'

# → {"code":"100001","shortUrl":"http://localhost:8080/r/100001", ...}

# 2. Follow the short link (302 redirect; click is recorded)
curl -i localhost:8080/r/100001

# 3. Link metadata (no click recorded)
curl -s localhost:8080/api/v1/links/100001

# 4. Click analytics
curl -s localhost:8080/api/v1/analytics/100001
```

Error contract: `400` invalid URL / validation failure, `404` unknown code, `410` expired link,
`429` rate limit exceeded on the write path (with `Retry-After` header).

## Run the agentic orchestration scenarios

After `mvn compile` (or `mvn clean test`), the orchestrator runs straight off the classpath —
it deliberately has **no Spring or third-party dependencies** so its behaviour is fully
deterministic and auditable:

```bash
java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main all
```

Run one scenario at a time with `greenfield`, `brownfield`, or `ambiguous` instead of `all`.
Add `--interactive` to make approval checkpoints block on real console input instead of the
demo auto-approver:

```bash
java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main greenfield --interactive
```

Each run writes its workspace to `target/agentic-runs/<scenario>/`:

- `audit.jsonl` — append-only, audit-grade event log (every gate, agent action, approval,
  retry, rollback, policy decision and re-plan)
- `generated/` — the real Java source the implementation agent produced
- `classes/` — compiled output of the validation stage
- `MODULE_DOC.md` — documentation artifact

**Pre-captured evidence** from complete runs (console transcripts + audit logs) is committed
under [`sample-runs/`](sample-runs/) so the behaviour can be reviewed without executing anything.

## What the three scenarios demonstrate

| Scenario | Requirement | What it proves |
|---|---|---|
| `greenfield` | "Add expiring short links (TTL)" | Full governed lifecycle; parallel TEST + SEC_SCAN wave; real compile-and-verify; human release approval; 100% success metrics |
| `brownfield` | "Fix DT-4711: analytics double-counts redirects" | Impact analysis on existing code; a **wrong patch** caught by validation → bounded retries → **automatic rollback from backup** → safe-stop; then **dynamic re-planning** with the corrected patch, plus an injected transient failure recovered by retry (MTTR measured) |
| `ambiguous` | "make links faster" | Ambiguity detection by the requirement agent → run pauses for **human clarification** → context updated → intra-stage re-plan → normal completion |

See [`docs/SCENARIOS.md`](docs/SCENARIOS.md) for annotated walkthroughs,
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the design, and
[`docs/ENGINEERING_SUMMARY.md`](docs/ENGINEERING_SUMMARY.md) for the plan, trade-offs,
assumptions and limitations (per the assignment's submission guidelines).

## Repository layout

```
src/main/java/com/kowshik/agentic/
├── orchestrator/          # agentic engine (pure Java — the differentiator)
│   ├── OrchestrationEngine.java   # wavefront execution, gates, retries, rollback, re-planning
│   ├── DependencyGraph.java       # validated DAG + readiness + downstream closure
│   ├── StageNode.java             # per-stage governance contract (builder)
│   ├── Gate.java                  # entry/exit gates
│   ├── PolicyEngine.java          # security / change-control / release guardrails
│   ├── ApprovalService.java       # human-in-the-loop checkpoints (auto + interactive)
│   ├── AuditLog.java              # append-only JSONL traceability
│   ├── Metrics.java               # success rate, retries, rollbacks, re-plans, MTTR, e2e latency
│   ├── agents/SdlcAgents.java     # requirement/design/impl/test/docs/release agents
│   └── scenarios/                 # the three demo scenarios + Main
└── shortener/             # Spring Boot URL shortener service
    ├── web/               # REST controllers + error contract
    ├── service/           # domain logic, Base62, token-bucket rate limiter
    ├── model/ repo/       # JPA entity + repository (H2)
    ├── config/ dto/       # typed configuration + API contracts
    └── ...
src/test/java/...          # unit + integration tests (MockMvc, Mockito)
sample-runs/               # captured consoles + audit logs from real scenario executions
docs/                      # architecture, scenarios, engineering summary
```
