# TramAI 0.11.0 — Durable Workflow Composition

> **Status:** Candidate release roadmap for TramAI 0.11.0
> **Depends on:** 0.8 effect-reversibility and workflow DSL contracts; 0.9 sovereign placement and encrypted payload contracts; 0.10 governed signals, updates, and indexed visibility where applicable.
> **Long-term sequence:** [`LONG-TERM-ROADMAP-0.7-0.11.md`](LONG-TERM-ROADMAP-0.7-0.11.md)
> **Supporting design:** [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md)

## 1. Release thesis

> **Compose durable workflows across explicit child boundaries, and recover from partial effects with honest, policy-governed semantics.**

0.11 groups three related but substantial capabilities that need a shared persistence, lineage, and failure model. They remain independently reviewable slices; this roadmap does not make all three mandatory for release or freeze their APIs before ADR and capacity review.

## 2. Candidate scope

### SDO-5 — Governed compensation and saga semantics

- Build on 0.8 `EffectReversibility` metadata. Compensation is forward audited remediation, never an ACID rollback claim.
- Require idempotent compensators and enforce policy, tool governance, effect admission, and audit for every compensation action. No compensation path bypasses normal authority checks.
- Use deterministic LIFO traversal with durable progress. Failure/denial behavior and emergency cancellation semantics must preserve the existing freeze-only `CANCELLED_UNCERTAIN` guarantee unless a workflow explicitly opts into compensation on cancellation.
- Distinguish `COMPENSATED`, `PARTIALLY_COMPENSATED`, and `COMPENSATION_FAILED`; never report successful rollback for irreversible or unknown effects.

### SDO-6A — Governed typed child workflows

- Introduce typed `childWorkflowStep<S, I, O>` boundaries. Child input/output are explicit; parent state is not implicitly shared across trust zones.
- Each child receives an independent policy and placement decision, with `(parentRunId, rootRunId)` lineage and explicit parent-close behavior (`CANCEL_CHILD` by default, `ABANDON` only by opt-in).
- Carry cancellation, budgets, authorization, evidence, and audit through established server-side authority contracts.

### SDO-6B — Nested checkpointing and durable fan-out

- Support suspension inside `branchStep` with a versioned checkpoint representation. Legacy `nextStepIndex` records decode as top-level cursors; new writes use a versioned `stepPath`.
- Define the rolling-upgrade fence before enabling nested checkpoints: old workers may claim only legacy-compatible checkpoints, and the store/deployment compatibility boundary must prevent them from claiming nested-path records.
- Continue legacy decoding only for a documented migration window. Reject missing, malformed, ambiguous, or unsupported checkpoint formats explicitly; do not guess a cursor.
- Build durable per-item fan-out on `SDO-6A` child runs rather than introducing a separate in-memory parallel engine. Define bounded concurrency, partial-failure semantics, retry, and budget behavior.

## 3. Shared invariants and required proof

- Policy, authorization, trust-zone placement, and execution authority remain server-side.
- A worker's self-asserted configuration is not attestation. Multi-zone or independently administered worker deployments require verified placement authority before claims establish zone identity.
- Cross-zone execution uses typed child boundaries; it never shares mutable parent state implicitly.
- Checkpoint format changes include legacy fixtures, new-format round trips, mixed-version worker tests, and explicit refusal of unsupported versions.
- Store-level TCKs prove lease, cancellation, parent-child lifecycle, and compensation fencing under concurrency and restart.
- Pure semantic tests prove honest terminal states, policy denials, idempotency, and no side effects on rejected operations.
- OIDC REST and audit-outbox contracts are added only for capabilities exposed through the control plane; dashboard work follows separately.

## 4. Dependencies and sequencing

1. Stabilize 0.8 `EffectReversibility`, DSL, and suspension contracts.
2. Land 0.9 sovereign queue/placement and payload protection contracts needed by isolated children and sensitive checkpoints.
3. Implement `SDO-6A` child identity/lineage and store lifecycle before `SDO-6B` child-based fan-out.
4. Implement `SDO-5` as a separately gated slice; it may proceed independently of child fan-out once 0.8 effect metadata is stable.
5. Add nested checkpoint migration only after the serialization/version strategy and rolling-worker fence are approved.

Every slice that changes public contracts or persistence formats requires its own ADR or ADR update, compatibility review, threat review, and capacity check before implementation begins.

## 5. Explicit non-goals

0.11 does not imply:

- automatic rollback of external effects or exactly-once execution across external systems;
- shared mutable parent state across worker trust zones;
- unbounded fan-out or an in-memory parallel execution engine;
- accepting old-worker claims for checkpoint formats they cannot interpret;
- a general-purpose workflow authoring language or hidden orchestration authority;
- append-only checkpoint history and governed reset (`SDO-6D`), which remain post-0.11 / 1.0-readiness candidates.

## 6. Illustrative release proof

Each accepted slice needs a discriminating proof of its own; 0.11 does not require every candidate capability to ship together. For child workflows and fan-out, an illustrative proof is a governed parent spawning a typed child in an independently authorized queue and surviving restart through versioned checkpoints. For compensation, separately prove honest partial-effect reporting when a policy-authorized compensator fails or cannot safely run. Checkpoint proofs must demonstrate that unsupported worker versions cannot claim the new format, and denied operations must produce no side effect.
