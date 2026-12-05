# Sovereign Durable Orchestration Patterns (SDO)

> **Status:** Supporting design material, not release scope authority.
>
> **Release ownership:** Defined by [`../LONG-TERM-ROADMAP-0.7-0.11.md`](../LONG-TERM-ROADMAP-0.7-0.11.md) and the authoritative release roadmaps: [`../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [`../ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md`](../ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md), [`../ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md`](../ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md), and [`../ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md`](../ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md).
> **Purpose:** Define TramAI's sovereignty-first, governance-native durable orchestration extensions inspired by Temporal.io — staged as **Stage 1 (Light)** → **Stage 2 (Full Refinement)** — without adopting Temporal's mandatory server cluster, implicit event-sourced replay, or blind activity model.

---

## 1. Core Thesis & Explicit Non-Goals (What NOT to Copy from Temporal)

TramAI already provides durable checkpoints with revision/generation CAS fencing (`WorkflowCheckpointStore`), lease-fenced workers (`TramaiWorker`), replay-safety classification (`WorkflowReplayDecisionPolicy`), durable delays (`DelayWorkflowStep`), and atomic OIDC-authorized cancellation coupled to transactional audit outbox records (see [ADR-021](../adr/adr-021.md)).

Temporal solves several additional long-lived distributed execution problems that TramAI should adopt selectively — **strictly subordinated to Sovereignty and Governed AI invariants**.

### Non-Negotiable Architectural Guardrails

1. **Embedded-first JVM runtime (no mandatory central server cluster):**
   - TramAI remains an embeddable JVM library + optional JDBC persistence + optional headless control plane (`tramai-spring-boot-starter-sovereign-ops-rest`).
   - Do **not** introduce a mandatory Temporal-style matching/history server cluster.
2. **Explicit typed state checkpoints (no implicit event-sourced code replay):**
   - Retain explicit typed workflow state `S` checkpoints, `WorkflowReplayDecisionPolicy`, and separate forensic `RECONSTRUCT` / `POLICY_REPLAY` ([GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md](./GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md)).
   - Do **not** force developers into Temporal-style deterministic workflow code restrictions where non-deterministic LLM calls and evolving policies make code-history replay brittle.
3. **Every primitive is governance-native (zero policy bypass paths):**
   - Every new mechanism (worker claiming, payload reveal, signals, validated updates, batch cancel, compensation, sub-workflows, checkpoint reset) must be OIDC-authenticated where exposed over HTTP, policy-evaluated, trust-zone-bound, and atomically coupled to `audit_outbox`.
4. **Module boundary preservation:**
   - `tramai-core`: pure contracts, identifiers, envelopes, SPIs (near zero-dependency).
   - `tramai-orchestration`: depends **only** on `tramai-core` (never `tramai-security`); owns step DSL, worker/lease claiming, checkpoints, compensation traversal, sub-workflows, and JDBC execution stores.
   - `tramai-security`: derives placement requirements from `TrustZonePolicy` + classification, implements `PayloadProtectionCodec` / `KeyRing`, enforces policy/DLP/evidence.
   - `tramai-spring-boot-starter-sovereign-ops-rest`: headless, 3-level OIDC-authorized command/inspection REST controllers.
5. **Dual-level verification bar:**
   - Every governance/authority slice requires both **pure semantic verifier tests** and **real-task / JDBC store TCK tests** proving authority transport (per repository testing standard).

---

## 2. Two-Stage Delivery Model (Light → Full Refinement) & Master Tracking Register

Every `SDO-*` capability follows a disciplined two-stage lifecycle so TramAI never ships premature breadth before core invariants are proven:

- **Stage 1 — Light (Minimal Safe Vertical Slice):**
  - Smallest fail-closed, auditable end-to-end slice: canonical contracts in `tramai-core`, core runtime + JDBC persistence enforcement in `tramai-orchestration` / `tramai-security`, and full pure + TCK verification.
  - Excludes broad UI polish, multiple external KMS/SIEM vendor adapters, or secondary convenience sugar unless strictly required for safety.
- **Stage 2 — Full Refinement:**
  - Headless OIDC REST endpoints, Dashboard 2.0 views, enterprise attestation/KMS/SIEM adapters, operational tooling, and ergonomics — built **strictly over Stage 1's canonical authority contracts**.

### Master Staged Delivery & Refinement Register

> **Agent maintenance rule:** When a Stage 1 or Stage 2 slice is implemented and merged, update the corresponding Status cell below (`PLANNED` → `IN_PROGRESS` → `STAGE_1_DONE` / `DONE`) and link the governing ADR or PR.

| ID | Capability | Target Release | Stage 1 (Light) Scope | Stage 2 (Full Refinement) Scope | Prerequisites | Stage 1 Status | Stage 2 Status |
|---|---|---|---|---|---|---|---|
| `SDO-1` | Sovereign Task Queues & Trust-Zone Worker Routing | **0.9.0** | Run-level `ExecutionPlacementRequirement`, JDBC indexed claim filter (`WorkflowLeaseStore`), `WorkerConfig` + `WorkflowBindingRegistry` version/capability match, `ALERT_ONLY` starvation detection, TCK | Enterprise `WorkerPlacementAuthority` (OIDC/mTLS/DB-role attestation), `REQUIRE_RECOVERY` & `EXPIRE_TERMINAL` starvation policies, control-plane queue-health views | 0.7/0.8 trust-zone & workload identity contracts | `PLANNED` | `PLANNED` |
| `SDO-2` | Encrypted Payload Protection & Least-Privilege Inspection | **0.9.0** | `EncryptedPayloadEnvelope` + `PayloadProtectionCodec` SPI, local `KeyRing` AES-256-GCM with AAD binding, `EncryptingWorkflowStateCodec<S>`, strict fail-closed plaintext guard, `allowLegacyPlaintextRead = false`, TCK | Unified protection across approval args / resume credentials / evidence attachments, OIDC `POST .../payload/reveal` + audit outbox, Vault/KMS/HSM envelope adapters, bounded key-rotation re-encryption & retirement guards | 0.9.0 `KeyProvider`/`KeyRing` base contract | `PLANNED` | `PLANNED` |
| `SDO-6C` | Step-Level Progress Heartbeats | **0.9.0** | Optional `heartbeatTimeout` + `stepContext.heartbeat(cursor?)` persisted on existing `StepAttemptRecord` (zero new tables), fast-fail `STEP_HEARTBEAT_TIMEOUT` | Built-in heartbeat integration in `codexStep`, `hermesStep`, streaming/batch LLM steps, OTel metrics | `StepAttemptRecord` & `LeaseRenewalLoop` | `PLANNED` | `PLANNED` |
| `SDO-3` | Governed Signals, Validated Updates & Mid-Flight Governance Control | **0.10.0** *(0.8.0 arch commitment)* | `WorkflowSignalStore` (JDBC, idempotent, cancellation-fenced), `awaitSignalStep`, suspended-run `updateHandler` CAS + outbox, monotonic `RECLASSIFY` & `PAUSE` step-boundary check, TCK | OIDC REST signal & update endpoints, approval-with-amendment UI/inbox flow, SIEM/DLP webhook adapters for `RECLASSIFY`/`PAUSE`, `SemanticTimeline` enrichment | 0.8.0 Workflow DSL 2.0 & Approval Lifecycle; 0.9.0 `SDO-2` encryption | `PLANNED` | `PLANNED` |
| `SDO-4` | Indexed Run Visibility & Audited Batch Operations | **0.10.0** | Indexed canonical governance columns + `WorkflowRunVisibilityStore` (fixed governance attributes, extensible filter model, keyset pagination), `BatchOperationService` with `BATCH_CANCEL` (`maxAffectedRuns` cap, per-run CAS + `batchOperationId` audit outbox), TCK | OIDC REST preview/submit/stop endpoints, Dashboard 2.0 fleet search & batch-incident UI, additional extensible batch actions (`BATCH_SIGNAL`, `BATCH_CLEAR_RECOVERY`) | `SDO-1` queue attribute; ADR-021 cancellation fence | `PLANNED` | `PLANNED` |
| `SDO-5` | Governed Compensation & Saga Semantics | **0.11.0** *(builds on 0.8.0 §2.9)* | `CompensationStep` DSL + build-time idempotency/reversibility validation, durable LIFO compensation stack, `WorkflowRunner` policy-evaluated reverse traversal, auto on Fail/Deny + manual on Cancel, honest terminal states, TCK | OIDC `POST .../compensate` endpoint, `safeWhenForwardOutcomeUnknown` operator reconciliation flows, `SemanticTimeline` remediation manifest & Dashboard UI | 0.8.0 §2.9 `EffectReversibility` metadata | `PLANNED` | `PLANNED` |
| `SDO-6A` | Governed Sub-Workflows | **0.11.0** | Typed `childWorkflowStep<S, I, O>`, independent child trust-zone/queue placement, `(parentRunId, rootRunId)` lineage, `CANCEL_CHILD` (default) / `ABANDON` parent-close policy, TCK | Cascading parent-budget enforcement, hierarchical `SemanticTimeline` tree view in control plane / Dashboard 2.0 | `SDO-1` run-level sovereign queues | `PLANNED` | `PLANNED` |
| `SDO-6B` | Nested Branch Checkpointing & Child-Based Durable Fan-Out | **0.11.0** | Versioned serializable `stepPath: List<StepCursor>` with explicit legacy `nextStepIndex` decoding and rolling-upgrade fence; `parallelChildWorkflowsStep` reusing `SDO-6A`, TCK | Concurrency/rate limits on child fan-out, partial-failure aggregation policies (`FAIL_FAST` vs `COLLECT_ALL`), Kotlin DSL 2.0 ergonomics | `SDO-6A` (`childWorkflowStep`) & 0.8.0 Workflow DSL 2.0 | `PLANNED` | `PLANNED` |
| `SDO-6D` | Append-Only Checkpoint History & Governed Reset | **Post-0.11 / 1.0-readiness** | Optional append-only `tramai_workflow_checkpoint_history` (encrypted via `SDO-2`, bounded retention), `WorkflowResetService` forking a new run (`resetFromRunId`, `resetFromRevision`) and marking original `SUPERSEDED_BY_RESET` | OIDC `POST .../reset` (`RESET_WORKFLOW`), policy compatibility re-verification before fork, Dashboard 2.0 time-travel fork UX | `SDO-2` encryption + retention policy | `PLANNED` | `PLANNED` |

---

## 3. `SDO-1`: Sovereign Task Queues & Trust-Zone-Aware Worker Routing (Target: `0.9.0`)

### Problem Statement
TramAI currently enforces trust zones at the **provider boundary** (`TrustZonePolicy`), not at the **worker compute boundary**:
- `WorkerConfig` declares `poolName` and `capabilityLabels` (published to `WorkerRegistryStore`), but `CheckpointPoller` scans `listCheckpoints()` flatly, partitions only by `workflowId` hash (`ModHashPartitionStrategy`), and acquires leases *before* verifying `WorkflowBindingRegistry` or worker capabilities.
- There is no pull-based enclave isolation where a restricted worker (e.g., EU on-prem GPU or HSM enclave) pulls only authorized runs outbound without exposing inbound ports.
- No **Schedule-to-Start** SLA signal detects starved sovereign worker pools.

### Locked Architectural Decisions
1. **Run-level placement only (keep it simple):**
   - One workflow run = one `ExecutionPlacementRequirement`.
   - Step-level mid-run handoff across trust zones while sharing mutable state `S` is **explicitly rejected** as unnecessary complexity and a cross-zone leakage hazard. When a workflow needs isolated compute in a different trust zone, use `SDO-6A` (`childWorkflowStep`) with explicit compiler-enforced typed input/output boundaries.
2. **Placement contract (`tramai-core`):**
   ```kotlin
   @JvmInline
   value class ExecutionQueueId(val value: String)

   data class ExecutionPlacementRequirement(
       val queue: ExecutionQueueId,
       val requiredCapabilities: Set<String> = emptySet(),
       val requiredDefinitionVersion: String? = null,
       val requiredDefinitionDigest: String? = null,
   )

   enum class QueueStarvationPolicy {
       ALERT_ONLY,       // default: emit WORKFLOW_QUEUE_STARVED event/finding; keep queued
       REQUIRE_RECOVERY, // opt-in: transition to WorkflowRecoveryState.Required
       EXPIRE_TERMINAL,  // opt-in: atomic terminal expiry + audit outbox fence
   }
   ```
3. **Policy derivation (`tramai-security`):**
   - `TrustZonePolicy` + effective `DataClassification` + workload policy derive `ExecutionPlacementRequirement` at governed run admission. Default closed-world: unknown or unmapped queues/capabilities fail closed.
4. **Store-enforced claim fence (`tramai-orchestration`):**
   - `CheckpointPoller` scoping is an optimization, **never** the security boundary.
   - `WorkflowLeaseStore.claim(...)` / `JdbcWorkflowCheckpointStore` atomically enforces at claim time:
     1. `checkpoint.execution_queue IN (:authorizedQueues)`
     2. `checkpoint.required_capabilities ⊆ :authorizedCapabilities` (operator-controlled registration in Stage 1; verified placement authority in Stage 2)
     3. `(checkpoint.workflow_name, checkpoint.definition_version) IN (:boundDefinitions)`
     4. `checkpoint.lifecycle_status IS NULL` and `checkpoint.recovery_state = 'NORMAL'`
     5. `checkpoint.next_eligible_at <= :now`
   - Incompatible workers **never** acquire the lease and **never** decode `statePayload`.
5. **Worker identity and capability trust boundary:**
   - Stage 1 is scoped to one trusted deployment: operator-controlled worker registration/configuration supplies `WorkerConfig` (`poolName`, `capabilityLabels`) and bound definitions from `WorkflowBindingRegistry`. A worker process cannot choose or mutate its own registered capability labels.
   - This configuration is an administrative trust assumption, not cryptographic attestation. Stage 1 does not claim isolation from a hostile worker process or compromised deployment credentials.
   - Stage 2 adds `WorkerPlacementAuthority` (mapping verified OIDC workload identity / mTLS / DB role to maximum allowed queues & capabilities). For deployments with independently administered or untrusted workers, verified placement authority is required before claim results establish trust-zone identity.
6. **Schedule-to-Start SLA (`QueueStarvationPolicy`):**
   - Defaults to `ALERT_ONLY` (emits `WORKFLOW_QUEUE_STARVED` event + metric + governance finding; keeps run queued so transient infra outages recover cleanly).
   - Time-sensitive workloads can opt into `REQUIRE_RECOVERY` or `EXPIRE_TERMINAL` via policy.
   - **Never** falls back to a less-trusted queue or zone.

### Existing Code Seams
- `tramai-orchestration/.../WorkerConfig.kt` (`poolName`, `capabilityLabels`)
- `tramai-orchestration/.../WorkerRegistryStore.kt`
- `tramai-orchestration/.../CheckpointPoller.kt` (`pollOnce`, `processCheckpoint`)
- `tramai-orchestration/.../LeaseCoordinator.kt` (`claim`)
- `tramai-orchestration/.../WorkflowExecutionSupervisor.kt` (`executeClaimedWorkflow`)
- `tramai-orchestration/.../JdbcWorkflowCheckpointStore.kt`
- `tramai-security/.../governance/TrustZonePolicy.kt`

### Failure Modes & Verification Plan
| Scenario | Required Behavior |
|---|---|
| Worker tries to claim a checkpoint outside its queue/capabilities/version | Rejected atomically at store claim boundary; `WORKER_PLACEMENT_REFUSED` audit emitted; `statePayload` never decoded |
| Rolling deploy (`v1` and `v2` workers live simultaneously) | `v1` workers claim only `v1` checkpoints; `v2` claims only `v2`; zero lease thrashing |
| Enclave pool offline past `scheduleToStartTimeout` | `ALERT_ONLY` emits `WORKFLOW_QUEUE_STARVED` and stays queued; `REQUIRE_RECOVERY` blocks for operator; `EXPIRE_TERMINAL` fences permanently with audit outbox |

- **Tests:** Pure placement derivation tests (`tramai-security`) + JDBC store claim-fence TCK proving bypass attempts against `WorkflowLeaseStore` fail directly + multi-worker rolling-upgrade & isolation tests.

---

## 4. `SDO-2`: Encrypted Payload Protection & Least-Privilege Inspection (Target: `0.9.0`)

### Problem Statement
- `WorkflowStateCodec<S>` currently persists `statePayload` as plaintext in `tramai_workflow_checkpoints`.
- Approval tool arguments, resume credentials (`SealedResumeToken` protects in-memory only), and evidence attachments lack one unified encryption envelope.
- Control-plane inspection has no formal separation between **cleartext operational governance metadata** and **encrypted confidential business payloads**.

### Locked Architectural Decisions
1. **Strict Metadata vs. Payload Split:**
   - **Cleartext (indexed, operational/governance):** `workflowName`, `workflowId`, `revision`, `nextStepIndex` / `stepPath`, `lifecycleStatus`, `recoveryState`, `executionQueue`, `workloadId`, `environmentId`, `deploymentId`, `configurationVersion`, `classification`, `policyDecision`, `reasonCodes`, `actorIdentityDigest`, timestamps.
   - **Encrypted (opaque to DB & control plane):** `WORKFLOW_STATE`, `APPROVAL_ARGUMENTS`, `RESUME_CREDENTIAL`, `EVIDENCE_ATTACHMENT` (plus `WORKFLOW_SIGNAL` in 0.10.0).
2. **One canonical envelope & codec SPI (`tramai-core`):**
   ```kotlin
   enum class ProtectedPayloadKind {
       WORKFLOW_STATE,
       APPROVAL_ARGUMENTS,
       RESUME_CREDENTIAL,
       EVIDENCE_ATTACHMENT,
       WORKFLOW_SIGNAL,
   }

   data class PayloadProtectionContext(
       val kind: ProtectedPayloadKind,
       val workflowName: String,
       val workflowId: String,
       val classification: String? = null,
       val tenantId: String,
   )

   data class EncryptedPayloadEnvelope(
       val formatVersion: Int = 1,
       val keyId: String,
       val algorithm: String,
       val ivBase64: String,
       val ciphertextBase64: String,
   )

   interface PayloadProtectionCodec {
       fun protect(plaintext: ByteArray, context: PayloadProtectionContext): EncryptedPayloadEnvelope
       fun unprotect(envelope: EncryptedPayloadEnvelope, context: PayloadProtectionContext): ByteArray
   }
   ```
3. **Cryptographic context binding (AAD):**
   - Authenticated encryption (AES-256-GCM / KMS envelope) binds `(kind, tenantId, workflowName, workflowId, classification)` as Associated Authenticated Data (AAD), preventing ciphertext transplantation across tenants, runs, or record types.
   - `tenantId` is required in every `PayloadProtectionContext`, including single-tenant deployments (which use an explicit configured tenant identity). It is included in key selection and AAD and has one canonical non-empty encoding; missing or aliased tenant identities fail closed.
   - The runtime must obtain plaintext and key access to execute a workflow. This design provides encryption at rest and opaque database/control-plane inspection by default; it is not zero-knowledge encryption. A control-plane reveal path requires separate authorization and audit.
4. **Decorator integration (zero `WorkflowRunner` complexity):**
   - `EncryptingWorkflowStateCodec<S>` wraps any `WorkflowStateCodec<S>` inside `WorkflowPersistence<S>`; `WorkflowRunner` remains encryption-agnostic.
5. **Fail-closed plaintext guard (default strict):**
   - Under sovereign strict posture (`SovereignProfileConfiguration` / `PolicyConfiguration.secure()` or explicit strict payload policy), persisting `CONFIDENTIAL` or `RESTRICTED` runs without a configured `PayloadProtectionCodec` **fails closed** at admission/startup rather than silently persisting plaintext.
6. **Safe migration default:**
   - `allowLegacyPlaintextRead = false` by default. Transitional plaintext reads require explicit operator opt-in during controlled migration windows.
7. **Opaque by default, audited reveal on demand (no separate Codec Server):**
   - Control-plane read APIs and Dashboard 2.0 carry **no decryption keys** by default and render `payloadStatus = ENCRYPTED(keyId = ...)`.
   - Explicit inspection endpoint `POST /tramai/sovereign/workflows/{name}/runs/{id}/payload/reveal` enforces 3-level OIDC auth (`OperatorCapability.REVEAL_PAYLOAD` + target/classification policy + non-blank `reason`) and atomically records `PAYLOAD_REVEAL_GRANTED` (or `AUTHORIZATION_REFUSAL`) in `audit_outbox` before returning plaintext.
8. **Crypto-shredding readiness:**
   - Per-tenant / per-classification `keyId` scoping allows retiring/destroying encryption keys for GDPR/retention compliance while keeping cleartext governance audit decisions intact.

### Existing Code Seams
- `tramai-orchestration/.../WorkflowPersistence.kt` (`WorkflowStateCodec`)
- `tramai-core/.../approval/gateway/SealedResumeToken.kt`
- `tramai-sovereign/.../SovereignProfileConfiguration.kt` & `SovereignDeploymentMode.kt`
- `tramai-spring-secrets-vault/...` (existing secret-provider pattern for Stage 2 KMS adapters)
- `tramai-spring-boot-starter-sovereign-ops-rest/...` (Stage 2 `payload/reveal` controller)

### Failure Modes & Verification Plan
| Scenario | Required Behavior |
|---|---|
| `CONFIDENTIAL`/`RESTRICTED` run admitted in sovereign strict posture without `PayloadProtectionCodec` | Refused fail-closed before persisting any state |
| Legacy plaintext checkpoint encountered with default `allowLegacyPlaintextRead = false` | Fails closed with explicit codec error |
| Ciphertext moved across tenant, run, or payload kind in DB | GCM/envelope AAD verification fails closed |
| Historical `keyId` retired or unavailable | Fails closed (`MissingDecryptionKey`), never returns raw ciphertext |
| Operator invokes `.../payload/reveal` without `REVEAL_PAYLOAD` or without `reason` | Existence-blind HTTP 403/400 + refusal audit outbox record |

- **Tests:** Pure envelope/AAD/key-ring verifier tests + `EncryptingWorkflowStateCodec` round-trip & tamper tests + JDBC persistence tests + REST authorization/outbox atomicity tests in Stage 2.

---

## 5. `SDO-3`: Governed Signals, Validated Updates & Mid-Flight Governance Control (Target: `0.10.0`; `0.8.0` Arch Commitment)

### Problem Statement
External interactions with in-flight/suspended runs are currently limited to binary approvals, `delayStep`, and terminal cancellation. Real governed workflows need async external callbacks (webhooks/KYC), synchronous *approve-with-constraint* amendments, and mid-flight reclassification/pause signals.

### Locked Architectural Decisions
1. **No Temporal-style worker RPC Queries:**
   - Persisted checkpoints + `GovernanceProjectionReadModel` already answer read-only state/governance queries without RPC into worker memory.
2. **Primitive A — Async Governed Signals (`awaitSignalStep` + `WorkflowSignalStore`):**
   - `awaitSignalStep` is a top-level checkpointing step (Stage 1; nested inside `branchStep` once `SDO-6B` lands) with optional timeout reusing `tramai-scheduler` wakeups.
   - `tramai_workflow_signals` inbox enforces:
     - **Idempotency** on `(workflowName, workflowId, idempotencyKey)`.
     - **Cancellation fencing** (`lifecycle_status IS NULL` checked atomically in DB — terminal runs never accept signals or reopen).
     - **Encryption at rest** via `SDO-2` (`ProtectedPayloadKind.WORKFLOW_SIGNAL`).
     - **Transactional audit coupling** (`WORKFLOW_SIGNAL_ACCEPTED` in `audit_outbox`).
3. **Primitive B — Synchronous Validated Updates on Suspended Runs:**
   - Workflows register pure typed `updateHandler<S, Cmd, Reply>(name) { state, cmd, actor -> Accept(newState, reply) | Reject(reason) }`.
   - Reuses ADR-021's exact linearization pattern (3-level OIDC auth with `OperatorCapability.UPDATE_WORKFLOW`, `expectedRevision` CAS, non-blank `reason`, single-transaction commit + `WORKFLOW_UPDATE_APPLIED` outbox record).
   - If a worker actively holds the lease, rejects cleanly with HTTP `409 RUN_ACTIVE_RETRY_LATER` — **zero worker-to-worker RPC**.
   - Directly enables *approval with constraints* (e.g., cap amount, redact field).
4. **Built-in Governance Control Signals (`RECLASSIFY`, `PAUSE`):**
   - Checked at every step boundary before admitting the next effect.
   - `RECLASSIFY` is **strictly monotonic** (may only raise classification, e.g., `INTERNAL` → `CONFIDENTIAL`; downgrade attempts fail closed). Subsequent steps immediately evaluate policy under the upgraded classification.
   - `PAUSE` suspends cleanly at the next step boundary for operator inspection.
5. **0.8.0 Architecture Commitment (Zero 0.8.0 Implementation Scope):**
   - Workflow DSL 2.0 and Approval Lifecycle Refinement in 0.8.0 must avoid hardcoding approval-only suspension assumptions so `awaitSignalStep` and `updateHandler` integrate cleanly in 0.10.0.

### Failure Modes & Verification Plan
| Scenario | Required Behavior |
|---|---|
| Signal or Update targeting a `CANCELLED` / `CANCELLED_UNCERTAIN` run | Refused atomically (`409 WORKFLOW_TERMINAL`), never reopens run |
| Duplicate signal webhook with same `idempotencyKey` | Returns original receipt idempotently; state updated at most once |
| Update sent while worker holds active lease | Rejected cleanly (`409 RUN_ACTIVE_RETRY_LATER`), zero state corruption |
| `RECLASSIFY` signal attempts downgrade (`RESTRICTED` → `INTERNAL`) | Rejected fail-closed; audit event emitted |

- **Tests:** Pure monotonic reclassification & `updateHandler` validation tests + JDBC signal/update CAS & cancellation-fencing TCK + OIDC REST tests in Stage 2.

---

## 6. `SDO-4`: Indexed Run Visibility & Audited Batch Operations (Target: `0.10.0`)

### Problem Statement
- `WorkflowCheckpointCatalog.listCheckpoints()` performs an `O(N)` full-table load and in-memory sort; `GovernanceQueryService` performs single-scope lookups only.
- `WorkflowCancellationControlPlaneController` cancels one run at a time; compliance incidents affecting hundreds of runs bound to a defective policy or compromised deployment lack a safe, audited fleet intervention mechanism.

### Locked Architectural Decisions
1. **100% PostgreSQL/JDBC-native (no Elasticsearch, no string query DSL):**
   - Typed `WorkflowRunFilter` + keyset pagination (`WorkflowRunPage` with opaque cursor) over indexed columns updated atomically with the checkpoint.
2. **Fixed canonical governance attributes (extensible contract, zero PII):**
   - Initial filterable columns: `workflowName`, `definitionVersion`, `lifecycleStatus`, `recoveryState`, `executionQueue`, `workloadId`, `environmentId`, `deploymentId`, `configurationVersion`, `classification`, `createdAt`, `updatedAt`, `readySince`.
   - Business state `S` and arbitrary user attributes remain opaque/encrypted (`SDO-2`) so PII never leaks into cleartext visibility indexes.
   - Keep `WorkflowRunFilter` / attribute schema extensible for future non-PII governance attributes without breaking callers.
3. **Audited Batch Operations — `BATCH_CANCEL` first, extensible forensic envelope:**
   - Stage 1 delivers strictly **`BATCH_CANCEL`** over a generic, extensible `BatchOperationService` + `tramai_batch_operations` durable job model (`PENDING` → `RUNNING` → `COMPLETED` / `COMPLETED_WITH_FAILURES` / `STOPPED`) so future forensic/remediation batch actions (`BATCH_SIGNAL`, `BATCH_CLEAR_RECOVERY`) reuse the exact same audit & safety envelope.
   - **Mandatory 2-step blast-radius safety:**
     1. **Preview:** evaluates filter, returns exact `matchedCount`, bounded ID sample, and `filterDigest` (zero mutations).
     2. **Submit:** requires distinct OIDC capability (`BATCH_CANCEL_WORKFLOW`), non-blank `reason`, explicit `maxAffectedRuns` cap (fails closed if `matchedCount > maxAffectedRuns`), and explicit target workflow scope.
   - **Never raw bulk SQL:** executes chunked, restart-safe, stoppable per-run CAS cancellations, each writing its own `audit_outbox` event linked by `batchOperationId` so every run's `SemanticTimeline` preserves full actor + batch attribution.

### Failure Modes & Verification Plan
| Scenario | Required Behavior |
|---|---|
| Broad filter matches more runs than `maxAffectedRuns` | Fails closed before cancelling any run |
| Operator lacks target role for one workflow matched by filter | Fails closed on unauthorized workflows; never cancels unauthorized runs |
| Process restarts mid-batch | Resumes cleanly from durable `tramai_batch_operations` cursor; already-cancelled runs report `alreadyTerminal` idempotently |
| Operator aborts running batch (`stop`) | Halts remaining chunks cleanly and emits `BATCH_OPERATION_STOPPED` audit record |

- **Tests:** JDBC visibility index & keyset pagination TCK + `BatchOperationService` cap/restart/stop/per-run-outbox TCK + OIDC REST tests in Stage 2.

---

## 7. `SDO-5`: Governed Compensation & Saga Semantics (Target: `0.11.0`; Builds on `0.8.0` §2.9)

### Problem Statement
In [ADR-021](../adr/adr-021.md), cancelling a run after admitted effects (`admission_sequence > 0`) honestly marks it `CANCELLED_UNCERTAIN` without claiming rollback. Once 0.8.0 (§2.9) introduces `EffectReversibility` metadata (`READ_ONLY`, `REVERSIBLE`, `COMPENSATABLE`, `IRREVERSIBLE`, `UNKNOWN`), TramAI needs durable, policy-governed forward remediation for multi-step workflows.

### Locked Architectural Decisions
1. **Compensation is forward audited remediation, never ACID rollback.**
2. **Effect-reversibility honesty:**
   - `READ_ONLY` → skipped (`COMPENSATION_NOT_REQUIRED`).
   - `REVERSIBLE` / `COMPENSATABLE` → eligible for a typed `CompensationStep`.
   - `IRREVERSIBLE` / `UNKNOWN` → **rejected at build time** if a pretending compensator is declared; exposed irreversible effects are recorded explicitly in the remediation manifest (`UNCOMPENSATABLE_EFFECT_EXPOSED`).
3. **Idempotent by construction:**
   - Every compensator must declare `ReplayPolicy.IDEMPOTENT` or `ReplayPolicy.EXTERNALLY_IDEMPOTENT` (with idempotency key), enforced at `WorkflowBuilder.build()`.
4. **Zero policy bypass paths (non-negotiable):**
   - Every compensation step passes through the **same** policy evaluation, tool governance, effect admission, and `StepAttemptRecord(attemptKind = COMPENSATION)` boundary as forward steps — compensation may be denied by policy or require human approval.
5. **Deterministic LIFO sequential execution + one-way fence:**
   - Entering `COMPENSATING` permanently fences forward execution.
   - Completed/admitted forward steps are traversed sequentially in reverse (LIFO) order, checkpointing after each step.
   - If a prior forward step ended with `UNKNOWN` outcome, automatic compensation runs only if `safeWhenForwardOutcomeUnknown = true`; otherwise the run halts in `WorkflowRecoveryState.Required`.
6. **Locked Trigger Policy (Auto on Fail/Deny, Manual on Cancel):**
   - If a workflow declares `compensate` handlers:
     - **Downstream failure or policy/approval denial** → automatically enters `COMPENSATING` (`ON_FAILURE_AND_DENIAL` default).
     - **Operator emergency cancel (`POST .../cancel`)** → stays freeze-only (`CANCELLED_UNCERTAIN`) so emergency freeze never triggers unintended outbound side effects; operator triggers remediation explicitly via `POST .../compensate` (`COMPENSATE_WORKFLOW`) unless the workflow explicitly opted into `ON_FAILURE_DENIAL_AND_CANCEL`.
   - Explicit `MANUAL_ONLY` override remains available per workflow.
7. **Honest terminal states:**
   - `COMPENSATED` (all non-read-only admitted steps compensated), `PARTIALLY_COMPENSATED` (compensable steps succeeded, at least one `IRREVERSIBLE`/`UNKNOWN` step exposed), `COMPENSATION_FAILED` (halts in `WorkflowRecoveryState.Required`).

### Failure Modes & Verification Plan
| Scenario | Required Behavior |
|---|---|
| Step 3 denied by human approver after Step 1 (`COMPENSATABLE`) & Step 2 (`IRREVERSIBLE`) | Automatically runs Step 1 compensator; leaves Step 2 flagged `UNCOMPENSATABLE_EFFECT_EXPOSED`; terminates `PARTIALLY_COMPENSATED` |
| Emergency `POST .../cancel` invoked on same workflow | Freezes as `CANCELLED_UNCERTAIN` with **zero** automatic compensation calls |
| Policy denies execution of Step 1's compensator | Fails closed, halts as `COMPENSATION_FAILED` / `RecoveryRequired` (never bypasses policy) |
| Worker crashes mid-compensation | Resumes LIFO stack from checkpoint; idempotency key prevents duplicate compensation |

- **Tests:** Build-time validation tests + LIFO / policy-enforcement / honest-terminal-state TCK + crash-recovery tests + Stage 2 OIDC `.../compensate` REST tests.

---

## 8. `SDO-6`: Hierarchical Execution, Governed Sub-Workflows, Step Heartbeats & Checkpoint Reset

### `SDO-6C`: Step-Level Progress Heartbeats (Target: `0.9.0`)
- **Problem:** `LeaseRenewalLoop` renews the workflow lease on a background timer even if a long-running LLM/`codexStep`/`hermesStep`/batch step is deadlocked.
- **Design:** Opt-in `heartbeatTimeout` on step configs + `stepContext.heartbeat(cursor?)` updating `lastHeartbeatAt` and optional progress cursor on the **existing `StepAttemptRecord`** (zero new tables). Missing heartbeats fail fast with `STEP_HEARTBEAT_TIMEOUT`; idempotent retries can read the recorded cursor.

### `SDO-6A`: Governed Sub-Workflows (Target: `0.11.0`)
- **Problem:** Workflows in a general zone sometimes need isolated compute in a stricter enclave without leaking full parent state `S` across trust zones (why `SDO-1` rejected mid-run step handoffs).
- **Design:** `childWorkflowStep<S, I, O>` invokes a typed child workflow (optionally pinned to a stricter `ExecutionQueueId` and policy) with explicit typed input `I` and typed redacted output `O`. Parent checkpoints `(childWorkflowName, childWorkflowId)` and suspends; child records `(parentRunId, rootRunId)` for unified forensic lineage.
- **Parent-close policy:** `CANCEL_CHILD` *(default — parent ADR-021 cancellation propagates governed cancellation to active children)* or `ABANDON` *(explicit opt-in)*.

### `SDO-6B`: Nested Branch Checkpointing & Child-Based Durable Fan-Out (Target: `0.11.0`)
- **Problem:** `WorkflowBuilder` currently rejects suspending steps inside `branchStep` (`TOP_LEVEL_CHECKPOINT` only), and `ParallelWorkflowStep` runs in-memory via `async/awaitAll` (marked `UNSAFE` on crash).
- **Design:**
  - Introduce an explicitly versioned checkpoint representation. Legacy records containing `nextStepIndex` decode as a top-level cursor; new writers emit a versioned `stepPath: List<StepCursor>`. Never infer a nested path from malformed, missing, or ambiguous legacy data.
  - During rolling deployment, old workers may claim only legacy-compatible top-level checkpoints. The store or deployment version fence must prevent old workers from claiming nested-path checkpoints until every eligible worker understands the new format; new readers continue to decode legacy records for the declared migration window. Tests cover legacy decode, new-format round trips, mixed-version workers, and rejection of unsupported formats.
  - With the versioned representation, `branchStep` can support `delayStep`, `awaitSignalStep`, approval gates, and `childWorkflowStep`.
  - Add `parallelChildWorkflowsStep` reusing `SDO-6A` for durable per-item fan-out (each branch item gets its own durable child run, checkpoint, retry, and budget — no second parallel execution engine).

### `SDO-6D`: Append-Only Checkpoint History & Governed Reset (Target: `Post-0.11 / 1.0-readiness`)
- **Problem:** `JdbcWorkflowCheckpointStore` overwrites checkpoint rows in place per revision, preventing recovery-by-fork from an earlier safe step after fixing a prompt or policy.
- **Design:**
  - Optional append-only `tramai_workflow_checkpoint_history` table (encrypted via `SDO-2`, bounded by explicit retention policy).
  - Core `WorkflowResetService` (Stage 1) and OIDC `POST /tramai/sovereign/workflows/{name}/runs/{id}/reset` (`RESET_WORKFLOW`, non-blank `reason`, atomic audit outbox in Stage 2) create a **new governed run** (`resetFromRunId`, `resetFromRevision`) seeded from checkpoint $k$ while marking the original run `SUPERSEDED_BY_RESET` — preserving 100% immutable forensic evidence of the superseded run.

---

## 9. Agent Execution Playbook

When implementing any `SDO-*` item:

1. **Read authoritative context first:** [`../../ARCHITECTURE.md`](../../ARCHITECTURE.md), [`../../AGENTS.md`](../../AGENTS.md), the owning `ROADMAP-*.md`, and the specific `SDO-*` section in this document.
2. **Respect Stage 1 vs. Stage 2 boundaries:** Always implement **Stage 1 (Light)** first in narrow, independently verifiable PRs. Do not pull Stage 2 adapters/UI/REST breadth into a Stage 1 PR unless explicitly instructed.
3. **Preserve module & security boundaries:**
   - Never add a `tramai-security` dependency to `tramai-orchestration`.
   - Never introduce a policy bypass path, unauthenticated mutation endpoint, or silent fallback to a weaker trust zone / plaintext persistence.
4. **Satisfy the dual-level test hierarchy:** Every governance or authority feature requires both pure semantic verifier tests and real JDBC store / worker TCK tests proving end-to-end authority transport.
5. **Update the register:** Update the **Master Staged Delivery & Refinement Register** in Section 2 when a Stage 1 or Stage 2 slice completes.
