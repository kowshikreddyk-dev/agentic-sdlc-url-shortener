# Architecture Overview

## 1. System context

Two cooperating parts:

- **The product** — a URL shortener service (Spring Boot 3 / Java 17 / H2).
- **The factory** — an agentic orchestration engine that governs how changes to the product
  move through the SDLC. The engine is plain Java with zero dependencies so its control flow
  is deterministic, reviewable, and testable in isolation from any framework or model vendor.

```
                       ┌─────────────────────────────────────────────────┐
                       │            ORCHESTRATION ENGINE                 │
                       │                                                 │
 requirement ───▶ REQ ─▶ [IMPACT] ─▶ DESIGN ─▶ IMPL ─┬▶ TEST ────┬▶ DOCS ─▶ RELEASE
                       │   ▲            entry/exit    └▶ SEC_SCAN ┘         ▲       │
                       │   │ clarification            (parallel wave)       │ human │
                       │   ▼                                                ▼ appr. │
                       │  human            audit.jsonl ◀── every event   sign-off   │
                       └─────────────────────────────────────────────────┘
                                              │ produces / validates
                                              ▼
                       ┌─────────────────────────────────────────────────┐
                       │        URL SHORTENER SERVICE (Spring Boot)      │
                       │  POST /api/v1/links   GET /r/{code}             │
                       │  GET /api/v1/links/{code}  GET /api/v1/analytics/{code}
                       └─────────────────────────────────────────────────┘
```

## 2. Orchestration model

### 2.1 Explicit dependency graph — not a linear chain

`DependencyGraph` holds `StageNode`s with declared `dependsOn` edges. The graph is validated at
engine construction (unknown references, cycles via Kahn's algorithm). Execution is
**wavefront-based**: at each step every stage whose dependencies are satisfied is dispatched in
parallel on a thread pool, and a synchronization barrier joins the wave before scheduling the
next. In the standard SDLC graph, `TEST` and `SEC_SCAN` genuinely run concurrently after `IMPL`.

This gives sequential paths, parallel paths, and synchronization points — the assignment's
"non-linear" requirement — while keeping the scheduler simple enough to reason about and audit.

### 2.2 Per-stage governance contract

Every `StageNode` carries its own controls (builder pattern):

| Control | Purpose |
|---|---|
| `entryGate` | Preconditions — required artifacts, upstream facts |
| `exitGate` | Acceptance criteria — may also signal `needsClarification` |
| `maxRetries` + `retryBackoffMs` | Bounded retry budget with linear backoff |
| `fallback` | Alternate path once the retry budget is exhausted |
| `rollback` | Compensating action if the run must unwind |
| `requiresApproval` | Human checkpoint before execution |
| `impact` (LOW/MEDIUM/HIGH) | Drives change-control policy |

### 2.3 Failure semantics: retry → fallback → rollback → safe-stop

1. A failing attempt (agent failure, exception, or failed exit gate) consumes retry budget and
   backs off linearly.
2. When the budget is exhausted, the optional **fallback** path runs and must still satisfy the
   exit gate — fallbacks don't get to skip acceptance criteria.
3. If the stage is still failed, the engine executes **rollback actions of completed stages in
   reverse completion order** (compensating-transaction pattern; e.g. the implementation agent
   restores the pre-change source from its backup), then **safe-stops**: the run halts in a
   consistent, fully audited state instead of limping forward.
4. Approval denial is its own terminal state (`APPROVAL_DENIED`) — a human "no" is a valid,
   recorded outcome, not an error.

### 2.4 Dynamic re-planning

Two mechanisms:

- **Intra-stage**: an exit gate can return `clarify(...)`. The engine invokes the
  `ClarificationHandler` (a human), merges the answer into context, records the decision, and
  re-executes the stage — this is how the ambiguous scenario pauses and resumes.
- **Cross-stage**: `replanFrom(stageId, reason)` computes the **downstream closure** of the
  changed stage in the graph, invalidates exactly that set, and re-runs. Context, artifacts and
  decision lineage from unaffected stages are preserved — stateful adaptation, not a restart.

### 2.5 Policy guardrails

`PolicyEngine` evaluates declarative rules around stages; violations block progression and are
audited. Shipped rules:

- **SEC-001** — no hard-coded secrets in any produced artifact.
- **CHG-001** — HIGH-impact stages must carry an approval checkpoint (change control is
  structural, not optional).
- **REL-001** — the release stage cannot run unless the pipeline's *live* test status fact is
  GREEN. Readiness is derived from facts the validation stage wrote, never self-reported.

### 2.6 Traceability, metrics, state

- `AuditLog` — append-only JSONL: every gate result, agent attempt, approval decision, retry,
  rollback, policy violation and re-plan, with timestamps.
- `OrchestrationContext` — thread-safe shared state: named **artifacts** (spec, design doc,
  generated code, test report…), **facts** (small typed flags agents communicate through), and
  an ordered **decision lineage** (actor, decision, rationale) rendered at the end of each run.
- `Metrics` — stage success rate, attempts/retries, rollback and re-plan counts, **MTTR**
  (first failure → recovery, per incident), per-stage and end-to-end latency.

## 3. The agents

`SdlcAgents` provides requirement, design, implementation, test, documentation and release
agents. Two are deliberately *real* rather than simulated:

- **Implementation agent** writes genuine Java source into the run workspace and keeps a
  `.bak` of any file it modifies (the rollback asset).
- **Test agent** compiles that source **in-process via the JDK compiler API**
  (`ToolProvider.getSystemJavaCompiler()`), loads it in an isolated classloader, and executes
  its `selfTest()` acceptance harness reflectively. A red result is a genuine red build.

The remaining agents are deterministic template-based transformers. This is an explicit choice:
an **`AgentBackend` seam** exists exactly where a hosted LLM (e.g. the Claude API) would slot
in, but the submitted prototype must run offline, reproducibly, and without credentials —
deterministic agents make every one of the governance behaviours (rollback, re-planning,
clarification) demonstrable on demand instead of hoping a model misbehaves on cue.

## 4. URL shortener service design

| Decision | Choice | Why |
|---|---|---|
| Short-code strategy | Base62 of (DB identity + fixed offset) | Collision-free by construction — no retry loops, no uniqueness race; offset keeps codes 6 chars and non-enumerable-from-1. Trade-off: codes are sequential (guessable); acceptable for this scope, documented as a limitation. |
| Expiry | Nullable `expiresAt`; expired = **410 Gone**, unknown = **404** | Correct HTTP semantics; clients can distinguish "never existed" from "existed, gone". |
| Rate limiting | Per-client token bucket on the write path | Allows realistic short bursts while enforcing sustained rate; keyed by `X-Forwarded-For`-aware client IP; 429 + `Retry-After`. |
| Click analytics | Count + last-click on the mapping, recorded transactionally on redirect | Metadata lookups deliberately do *not* count as clicks. |
| Time | Injected `java.time.Clock` bean | Expiry logic is deterministic under test. |
| Storage | H2 in-memory via Spring Data JPA | Assignment-appropriate; swap-out path documented in limitations. |
| Validation | http/https only, host required, ≤2048 chars | Blocks `javascript:` and similar scheme abuse at the domain layer, not just bean validation. |

## 5. Key design decisions & trade-offs (summary)

1. **Engine has zero dependencies** — auditable, deterministic, unit-testable; no framework
   magic in the control plane. Trade-off: no distributed execution, no persistence of engine
   state (documented limitation).
2. **Wavefront scheduling over per-node event-driven scheduling** — slightly less concurrency
   (a slow stage delays its wave's barrier) in exchange for a scheduler whose behaviour is easy
   to verify and explain; correct dependency semantics are preserved either way.
3. **Compensating rollback, not transactional rollback** — SDLC actions (writing files,
   generating docs) aren't transactional resources; explicit compensators in reverse completion
   order are the honest model, identical in spirit to sagas.
4. **Deterministic agents behind an LLM seam** — see §3.
5. **Same repo, two packages** — the orchestrator manufactures modules *for* the shortener
   domain (expiry policy, click counting fix, resolve cache), so the demo tells one coherent
   story instead of two disconnected ones.

## 6. Cost & efficiency

The demo backend is deterministic, so every run in this submission costs **zero model tokens** —
all governance behaviours are reproducible without spend. Efficiency is nevertheless engineered
into the orchestration itself, and the same mechanisms bound cost once an LLM backend is attached:

- **Re-planning re-executes only the downstream closure** of the changed stage. In the brownfield
  scenario, pass 2 invalidated `[IMPL, TEST, SEC_SCAN, DOCS, RELEASE]` and reused the completed
  REQ/IMPACT/DESIGN context and artifacts — no redundant recomputation (or, with an LLM, no
  redundant model calls) for unaffected work.
- **Artifacts are cached in context and reused**: the design doc is produced once and consumed by
  every downstream stage; nothing is regenerated per consumer.
- **Wavefront parallelism** (TEST + SEC_SCAN in one wave) reduces end-to-end latency, which
  `Metrics` tracks per stage and per run.
- **Bounded retries with linear backoff** cap worst-case time — and, LLM-backed, worst-case spend —
  per stage; fallbacks are single-shot, and rollback/safe-stop prevents runaway loops entirely.
- **When re-pointed at a hosted model** via the `AgentBackend` seam, the intended controls are:
  per-stage model tiering (small/cheap model for DOCS, stronger model for DESIGN/IMPL), per-call
  token and dollar cost recorded as audit-log events alongside latency, and a `COST-001` policy
  rule enforcing a run-level token ceiling exactly like the existing security and change-control
  guardrails — cost becomes a governed quantity, not a surprise.

## 7. Extensibility: lifecycle hooks

Every lifecycle point the engine touches is an interface or builder seam, so new behaviour plugs
in without modifying `OrchestrationEngine` (open/closed by construction):

| Lifecycle point | Extension seam |
|---|---|
| Requirement analysis & ambiguity | `AgentTask` (requirement agent), `Gate.clarify(...)`, `ClarificationHandler` |
| Planning / workflow shape | `DependencyGraph` + `StageNode.builder(...)` — add or rewire stages declaratively |
| Code generation | `impl.*` context facts today; `AgentBackend` seam for model-backed generation |
| Security checks | `PolicyEngine.addRule(...)` and the SEC_SCAN stage task |
| Validation | Per-stage exit `Gate`s; the `selfTest()` acceptance-harness convention |
| Human approval | `ApprovalService` (auto + console shipped; a Slack/Jira approver is a drop-in third implementation) |
| Failure handling | Per-node `maxRetries`/`retryBackoffMs`, `fallback`, `rollback` |
| Observability sink | `AuditLog` (JSONL today; an OpenTelemetry/Splunk exporter is an adapter over the same events) |
| Final summary | `Metrics.report()` + `OrchestrationContext.lineageReport()` |

The three scenarios already exercise this: brownfield adds an IMPACT stage to the standard graph
without any engine change, and the ambiguous scenario swaps in a clarification handler the same way.
