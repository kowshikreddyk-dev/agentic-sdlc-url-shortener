# Engineering Summary

Per the submission guidelines: plan and rationale, artifacts produced, risks/trade-offs and how
the solution was validated, assumptions, and known limitations.

## 1. Plan and rationale

The assignment asks for two deliverables of very different weight: a well-understood CRUD-style
service, and an orchestration layer that is explicitly called the critical differentiator. The
plan allocated effort accordingly:

1. **Day 1 — orchestration engine core.** Explicit `DependencyGraph` + `StageNode` governance
   contract first, then the engine loop (wavefront parallel execution, gates, bounded retries,
   fallback, rollback, safe-stop), then approvals, policy guardrails, audit log, metrics, and
   re-planning. Built dependency-free so every control-flow behaviour is testable and
   demonstrable deterministically.
2. **Day 2 — agents + scenarios.** SDLC agents wired to the engine, with implementation and
   validation made *real* (generated Java source, in-process JDK compilation, executed
   acceptance harness). The three required scenarios were then scripted as reproducible
   demonstrations, each exercising a distinct governance path (clean run + parallelism;
   failure → rollback → re-plan + retry/MTTR; ambiguity → human clarification → re-plan).
3. **Day 3 — the service + tests + docs.** Spring Boot URL shortener with the full API surface
   (create with TTL, redirect, metadata, analytics, rate limiting), unit + integration tests,
   and this documentation set.

The two halves tell one story: the orchestrator manufactures and validates modules *for* the
shortener domain (expiry policy, click-count fix, resolve cache), which is exactly the
brownfield/greenfield material the scenarios need.

## 2. Artifacts produced

- Working Spring Boot service (`com.kowshik.agentic.shortener`) with versioned REST APIs,
  H2 persistence, TTL expiry (410 semantics), per-client token-bucket rate limiting (429 +
  `Retry-After`), and transactional click analytics.
- Orchestration engine (`com.kowshik.agentic.orchestrator`) implementing: explicit DAG with
  cycle validation; wavefront parallel execution with synchronization barriers; entry/exit
  gates; human approval checkpoints (auto + interactive modes); bounded retries with backoff;
  fallback paths; compensating rollback in reverse completion order; safe-stop; policy
  guardrails (secrets, change control, release readiness); append-only JSONL audit log;
  decision lineage; metrics (success rate, retries, rollbacks, re-plans, MTTR, latency);
  intra-stage and cross-stage dynamic re-planning.
- Three executable scenarios plus **captured evidence** (`sample-runs/`: unedited console
  transcripts and audit logs from real runs).
- Test suite: pure unit tests (Base62, rate limiter, domain service with mocked repository and
  fixed clock) and full-slice integration tests (MockMvc over H2: create→redirect→analytics,
  expiry→410, unknown→404, invalid URL→400 including `javascript:` scheme, burst→429).
- Documentation: README (setup/run), ARCHITECTURE, SCENARIOS, this summary.

## 3. Testing approach and how the solution was validated

Three layers, from the inside out:

1. **Deterministic unit tests** for the pure logic (codec round-trips and known values;
   rate-limiter burst/refill/isolation; URL validation including scheme abuse; expiry
   boundaries with a fixed `Clock`; not-found vs expired semantics; click recording).
2. **Integration tests** (`@SpringBootTest` + MockMvc) exercising the real HTTP contract over
   H2, including the negative-path status codes and the rate-limit 429 behaviour under a tiny
   configured capacity.
3. **The orchestrator validates itself by running.** Its test stage performs genuine
   compilation and execution of generated code, so scenario success is not scripted output —
   a broken generated module fails the pipeline (pass 1 of the brownfield scenario is exactly
   that, on purpose). The committed audit logs are the validation record.

## 4. Risks and trade-offs

| Decision | Trade-off accepted | Why |
|---|---|---|
| Dependency-free engine | No distributed execution, engine state lives in memory | Deterministic, auditable control plane; reviewable in one sitting |
| Wavefront scheduling | A slow stage delays its wave's barrier | Far easier to verify/explain than event-driven per-node scheduling; dependency semantics identical |
| Deterministic agents behind an `AgentBackend` seam | No live LLM in the demo | Offline, reproducible, credential-free; every governance behaviour demonstrable on demand rather than hoping a model misbehaves during review |
| Sequential Base62 codes | Codes are guessable/enumerable | Collision-free by construction with no retry races; randomisation is a documented follow-up |
| H2 in-memory storage | Data lost on restart; single node | Assignment-appropriate; JPA keeps the swap to Postgres mechanical |
| Compensating (saga-style) rollback | Not atomic across stages | File/document side effects aren't transactional resources; explicit compensators are the honest model |

## 5. Assumptions

- "Agentic orchestration" is evaluated on **governance and control-flow quality** (gates,
  approvals, recovery, traceability, re-planning), not on wiring a hosted model into the demo;
  the LLM seam is designed in but intentionally not exercised.
- Single-tenant, single-node deployment; client identity for rate limiting approximated by IP
  (`X-Forwarded-For`-aware).
- TTL precision at seconds granularity is sufficient; expired links are retained (410) rather
  than purged.
- The evaluator runs with JDK 17+ and Maven, offline-capable.

## 6. Known limitations (and the intended next steps)

1. **Engine state is in-memory** — a crash loses run state. Next step: persist context +
   completion set (the audit JSONL already contains the full event history for replay).
2. **Agents are deterministic templates** except implementation/validation. Next step:
   implement `AgentBackend` against the Claude API with per-call token/cost budgets recorded to
   the audit log, and treat model output as untrusted input to the existing gates.
3. **Sequential short codes are enumerable.** Next step: keyed permutation (e.g.
   Feistel/Hashids over the sequence) preserving collision-freedom without exposing ordering.
4. **Rate limiter is per-instance.** Next step: shared store (e.g. Redis) for multi-node.
5. **Analytics are aggregate-only** (total + last click). Next step: event-level click stream
   with time-bucketed rollups.
6. **Ambiguity detection is heuristic** (deliberately, for determinism); the LLM-backed
   requirement agent would enumerate unknowns more generally behind the same clarify gate.
7. Spring layer verified via the test suite design and standard Spring Boot 3 idioms; the
   orchestrator additionally has captured execution evidence in `sample-runs/`. Run
   `mvn clean test` locally to execute the full suite.
