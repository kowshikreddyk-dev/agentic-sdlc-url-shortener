# Scenario Walkthroughs

All three scenarios run offline and deterministically:

```bash
mvn compile
java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main all
```

Captured console transcripts and audit logs from real executions are committed under
[`../sample-runs/`](../sample-runs/). Line references below come from those captures.

---

## Scenario 1 — Greenfield: "Add expiring short links (TTL)"

**Command:** `java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main greenfield`

**Flow observed** (`sample-runs/greenfield-console.txt`, `greenfield-audit.jsonl`):

1. `REQ` normalises the requirement into a spec with explicit acceptance criteria.
2. `DESIGN` produces the design doc and the API contract (`selfTest()` harness convention).
3. `IMPL` writes real source — `generated/LinkExpiryPolicy.java` (28 lines).
4. **Parallel wave `[TEST, SEC_SCAN]`** — the audit shows both scheduled in one wave:
   - `TEST` compiles the generated file with the in-process JDK compiler and executes
     `selfTest()` → `TESTS_GREEN`, fact `tests.status=GREEN`.
   - `SEC_SCAN` statically scans the generated source for secrets / process execution → clean.
5. `DOCS` generates module documentation synchronised with validated behaviour.
6. `RELEASE` is HIGH-impact ⇒ **approval checkpoint** fires (auto-approver in demo mode; run
   with `--interactive` to decide at the console). Policy REL-001 confirms tests are green
   before the readiness checklist is produced.

**Result:** `SUCCEEDED`, 7/7 stages, 0 retries, e2e ≈ 0.8 s. Decision lineage shows every
actor, decision and rationale end-to-end.

---

## Scenario 2 — Brownfield: "Fix DT-4711 — analytics double-counts redirects"

**Command:** `java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main brownfield`

The workspace is seeded with an *existing* buggy production module (`ClickCounter.java` with a
duplicate increment). The graph gains an `IMPACT` stage (codebase reasoning / blast-radius
analysis) between `REQ` and `DESIGN`.

**Pass 1 — a wrong patch, caught and unwound** (`sample-runs/brownfield-console.txt`):

1. `IMPACT` identifies the affected module and scopes the blast radius.
2. `IMPL` applies patch attempt #1 (which "fixes" the symptom but destroys the running total),
   first backing up the original file (`ClickCounter.java.bak`).
3. `TEST` compiles and runs the acceptance harness — **fails**. Bounded retries fire
   (`maxRetries=3`, linear backoff), all fail: the patch is simply wrong, and the engine does
   not pretend otherwise.
4. **Rollback**: `ROLLBACK_BEGIN` → the implementation stage's compensator restores the
   original source from backup → `SAFE_STOP`. Run ends `SAFE_STOPPED`. The codebase is exactly
   as it was before the bad change, and the audit log proves it.

**Pass 2 — dynamic re-planning with the corrected patch:**

5. The patch source is revised; `engine.replanFrom("IMPL", ...)` invalidates the downstream
   closure `[IMPL, TEST, SEC_SCAN, DOCS, RELEASE]` — `REQ`, `IMPACT`, `DESIGN` results and all
   decision lineage are preserved (stateful re-plan, not a restart).
6. One **transient environment failure is injected** into `TEST`; the first attempt fails, the
   retry recovers → `TESTS_GREEN`. This is the bounded-retry + MTTR mechanism recovering from
   flakiness, distinct from pass 1 where retries correctly *refused* to mask a real defect.
7. `DOCS` → `RELEASE` (approval + policies) complete.

**Result:** `SUCCEEDED`. Metrics from the captured run:
success rate 8/8, **retries 4, rollbacks 1, re-plans 1, MTTR ≈ 1.4 s**.

The two passes together show the difference between *transient* failure (retry recovers) and
*systematic* failure (retries exhaust honestly → rollback → safe-stop → human-visible re-plan).

---

## Scenario 3 — Ambiguous: "make links faster"

**Command:** `java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main ambiguous`

1. `REQ` runs its ambiguity heuristics and refuses to normalise: no measurable target, unclear
   read-vs-write path, unconstrained solution space. It records `AMBIGUITY_DETECTED` with the
   exact open questions and emits a *provisional* spec showing what is known vs unknown.
2. The exit gate returns `needsClarification` → the engine invokes the **ClarificationHandler**
   (a human; simulated in demo mode, interactive with `--interactive`). The run is paused at a
   governed checkpoint — it does not guess.
3. The human answer scopes the work: optimise the redirect path, p95 < 5 ms, bounded LRU cache,
   correctness over speed. The answer is recorded in decision lineage as
   `CLARIFICATION_PROVIDED`, then `REPLAN_INTRA_STAGE` fires and `REQ` re-executes with the
   clarified context → `SPEC_NORMALISED`.
4. The rest of the graph proceeds normally; `IMPL` generates `LruResolveCache.java` (bounded
   LRU with eviction), `TEST` compiles and verifies it (including eviction-order checks),
   `RELEASE` passes policy + approval.

**Result:** `SUCCEEDED`, 7/7 stages, 1 re-plan. The audit log captures the full
question-and-answer exchange, so six months later anyone can see *why* "faster" became
"a 10k-entry LRU cache on the resolve path".

---

## Reproducing evidence

Every run regenerates its own evidence under `target/agentic-runs/<scenario>/`:

| File | Contents |
|---|---|
| `audit.jsonl` | Append-only structured event log (audit-grade traceability) |
| `generated/*.java` | Real source written by the implementation agent (+ `.bak` backups) |
| `classes/` | Output of the in-process compilation performed by the test stage |
| `MODULE_DOC.md` | Documentation artifact |

The committed `sample-runs/` captures are unedited copies of these from full executions.
