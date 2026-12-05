# TramAI 0.9.0 — Enterprise Deployment & Security

> **Status:** Long-range roadmap target  
> **Target release:** TramAI 0.9.0  
> **Relationship:** Follows the 0.7 Governed AI Control Plane and 0.8 Governance DX & Intelligence releases.  
> **Purpose:** Turn TramAI's governed runtime/control-plane contracts into an enterprise-deployable platform component without introducing a second source of governance truth.

---

## 1. Release thesis

> **Make the governed control plane deployable, securable, and operable in enterprise environments without changing its authority model.**

0.7 establishes the operational control plane.

0.8 improves governance authoring, testing, simulation, and developer reasoning.

0.9 productizes those foundations for real enterprise deployment.

Canonical direction:

```text
AUTHORITATIVE TRAMAI GOVERNANCE CONTRACTS
                  │
      ┌───────────┼────────────┐
      ▼           ▼            ▼
  Identity     Key lifecycle   Deployment
  integration  + crypto ops    productization
      │           │            │
      └───────────┼────────────┘
                  ▼
       ENTERPRISE-OPERABLE PROFILE
```

Core principle:

> **Productization may make TramAI easier to deploy and integrate, but it must never create a second source of governance truth.**

---

# 2. Enterprise identity compatibility

0.7 owns the generic OIDC/authentication and capability-based authorization boundary.

0.9 productizes compatibility around that contract.

## Candidate integrations

- Microsoft Entra ID;
- Okta;
- Keycloak reference profile;
- generic OIDC provider compatibility;
- group/claim → TramAI capability mapping;
- tenant/organization mapping where required by supported deployment profiles.

SAML may be supported through a reviewed broker/adapter boundary where justified. TramAI core should not grow a second independent authentication stack merely to claim SAML support.

## Invariants

- IdP-specific groups/claims do not become core TramAI authorization semantics;
- capability checks remain server-side;
- UI visibility never substitutes for authorization;
- actor identity propagates into approvals, runtime controls, sensitive reveals, evidence exports, and governance changes;
- privileged actions remain auditable.

---

# 3. Cryptographic key lifecycle

Key rotation is an operational lifecycle, not simply a configuration switch.

Canonical model:

```text
KeyProvider / KeyRing
       │
       ├── active encryption key
       ├── historical readable keys
       ├── retirable keys
       └── retired keys
               ↓
Persisted encrypted record
       ├── key identity
       ├── algorithm/version
       └── ciphertext
```

## Candidate capabilities

- active-key switching for new encryption;
- key-ID-based historical decryption;
- restart-safe re-encryption/migration;
- bounded batch rotation;
- verification before old-key retirement;
- retirement guard while supported persisted state still references a key;
- audit/evidence for privileged key lifecycle operations;
- safe failure if required historical key material is unavailable.

## Critical continuity requirement

Rotation must not silently invalidate:

- suspended workflows;
- approvals/continuations;
- encrypted resume credentials;
- audit/evidence records that require supported decryption;
- restart/recovery semantics.

## Integration breadth

Potential adapters include:

- local/environment/file-backed secret material for development/reference use;
- HashiCorp Vault;
- AWS KMS;
- Azure Key Vault;
- Google Cloud KMS;
- PKCS#11/HSM integrations where justified.

Not every backend must ship in the first 0.9 slice.

## Encrypted payload protection and least-privilege inspection (`SDO-2`)

Building on the `KeyProvider / KeyRing` lifecycle above under a **Stage 1 (Light) → Stage 2 (Full Refinement)** delivery model (see [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md)):

- **Metadata vs. payload split:** operational/governance metadata (`workflowName`, `workflowId`, `revision`, `lifecycleStatus`, `executionQueue`, `classification`, `policyDecision`, `reasonCodes`, actor digests) stays cleartext for control-plane indexing; confidential payloads (`WORKFLOW_STATE`, `APPROVAL_ARGUMENTS`, `RESUME_CREDENTIAL`, `EVIDENCE_ATTACHMENT`) are encrypted via a single canonical `EncryptedPayloadEnvelope` and `PayloadProtectionCodec` SPI.
- **Cryptographic context binding & decorator seam:** authenticated encryption binds `(kind, tenantId, workflowName, workflowId, classification)` as AAD; every context requires a canonical non-empty `tenantId`, including single-tenant deployments (which configure an explicit tenant identity). The identity participates in key selection, and missing or aliased identities fail closed. `EncryptingWorkflowStateCodec<S>` decorates `WorkflowStateCodec<S>` without complicating `WorkflowRunner`.
- **Accurate trust claim:** the runtime requires plaintext and key access to execute. The guarantee is encryption at rest and opaque database/control-plane inspection by default, not zero-knowledge encryption.
- **Fail-closed defaults:** strict sovereign posture refuses persisting `CONFIDENTIAL`/`RESTRICTED` runs in plaintext when `PayloadProtectionCodec` is unconfigured; `allowLegacyPlaintextRead` defaults to `false` (safe by default).
- **Least-privilege inspection:** the control plane and Dashboard 2.0 carry no decryption keys by default; revealing plaintext requires an explicit authenticated command (`POST .../payload/reveal`, capability `REVEAL_PAYLOAD`, target/classification policy check, non-blank `reason`) atomically coupled to `audit_outbox`. No standalone Codec Server microservice is required.

---

# 3A. Sovereign worker routing and step liveness (`SDO-1`, `SDO-6C`)

Delivered as **Stage 1 (Light) → Stage 2 (Full Refinement)** slices tracked in [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md):

- **Run-level sovereign task queues (`SDO-1`):**
  - One run binds to one `ExecutionPlacementRequirement` (`queue`, `requiredCapabilities`, `requiredDefinitionVersion`/`Digest`), derived in `tramai-security` from `TrustZonePolicy` + `DataClassification`. Mid-run step-level cross-zone handoff over shared state `S` is intentionally excluded (cross-zone delegation uses typed sub-workflows in `SDO-6A`).
  - `WorkflowLeaseStore` / JDBC atomically enforces queue, capabilities, and bound definition version at claim time (poller filtering is an optimization, never the security boundary). `tramai-orchestration` keeps zero dependency on `tramai-security`.
  - Stage 1 assumes a single trusted deployment where operator-controlled registration supplies worker labels; `WorkerConfig` labels are not attestation and do not protect against a hostile worker process or compromised deployment credentials. Enterprise worker attestation (`WorkerPlacementAuthority`, Stage 2) maps verified identity to authorized queues/capabilities. Independently administered or untrusted workers require verified placement authority before a claim establishes trust-zone identity.
  - `QueueStarvationPolicy` defaults to `ALERT_ONLY` (emits `WORKFLOW_QUEUE_STARVED` while keeping work queued), with per-workload policy opt-in to `REQUIRE_RECOVERY` or `EXPIRE_TERMINAL` — never falling back to a less-trusted zone.
- **Step-level progress heartbeats (`SDO-6C`):**
  - Opt-in `heartbeatTimeout` on long-running steps plus `stepContext.heartbeat(cursor?)` persisted on existing `StepAttemptRecord` (zero new tables), enabling fast-fail `STEP_HEARTBEAT_TIMEOUT` detection when an execution is deadlocked behind `LeaseRenewalLoop`.

---

# 4. Reference deployment productization

TramAI remains embeddable and API-first. A reference deployment is a supported composition, not a mandatory centralized architecture.

## Reference profile

Where applicable:

```text
TramAI governed application/runtime
TramAI control plane
Dashboard 2.0
PostgreSQL
OpenTelemetry Collector
Prometheus
Grafana
optional Keycloak
optional local model runtime
```

## Packaging sequence

1. Docker Compose reference deployment;
2. production deployment/security documentation;
3. Helm chart after deployment contracts stabilize;
4. Kubernetes operator only if real lifecycle requirements justify one.

## Deployment invariants

- packaging cannot bypass runtime policy or authorization;
- Dashboard remains a client rather than authority;
- secrets are not embedded into distributable images/configuration examples;
- persistent state, backup, recovery, migration, and upgrade semantics are documented;
- observability is not treated as the authoritative governance store;
- deployment profiles do not make legal/compliance claims.

---

# 5. Spring Boot adoption profile

0.9 should provide a clearly supported path from a normal Spring Boot service to one governed workload without requiring developers to understand every internal TramAI subsystem.

Target experience:

```text
add TramAI BOM/starter
        ↓
configure workload identity + provider/model
        ↓
declare governance policy
        ↓
use existing @AiService or workflow API
        ↓
run
        ↓
inspect deterministic allow/deny/approval reason
        ↓
optionally enable control plane / Dashboard
```

This is a golden path, not a second runtime.

## Authoring rule

```text
explicit API / Kotlin DSL / configuration / optional annotations
                            ↓
                 canonical governance semantics
                            ↓
                     TramAI runtime
```

A broad annotation catalogue is optional. If introduced, annotations may reference or configure canonical governance concepts but must not create a parallel policy language.

---

# 6. Enterprise operator/security documentation

Candidate deliverables:

- production threat model;
- identity/RBAC deployment guide;
- Entra/Okta/Keycloak mapping guides;
- key-rotation runbook;
- backup/recovery runbook;
- migration/upgrade guidance;
- sensitive reveal/export authorization guidance;
- production configuration checklist;
- network/egress deployment guidance;
- CISO architecture guide;
- explicit technical-control/evidence claim boundaries.

TramAI may describe and verify technical controls. It must not claim that installation alone guarantees legal or regulatory compliance.

---

# 6A. GAP-000 enterprise governance operation (strategic alignment)

Building on the 0.8 typed schema and control-to-evidence architecture, 0.9 candidates include:

- authenticated, capability-authorized, persistent configuration mutation APIs, with immutable revisions, validation, impact checks, approved activation and audit linkage;
- distribution and acknowledgement of safe active configuration across deployment nodes, declared staleness behavior and authoritative rollback/revocation;
- Dashboard 2.0 administration of **eligible** settings through canonical APIs, not direct policy-store mutation or dashboard-only authorization;
- useful technical-control coverage/gap and evidence export for organizational compliance teams, without offering automatic certification, legal adjudication or a generic GRC platform;
- reference deployment/identity profiles verifying separation of operational editors, governance approvers and read-only auditors.

Each candidate requires an explicit implementation spec and acceptance gate; this roadmap change alone does not establish shipping status. See [GAP-000](strategy/governance-assurance/GAP-000.md), [CFG-0001](strategy/governance-assurance/CONFIGURATION-AUTHORITY.md), and [rebaseline](strategy/governance-assurance/ROADMAP-REBASELINE.md).

---

# 7. Explicit non-goals

0.9 does not require:

- a hosted multi-tenant TramAI SaaS;
- billing/account-management infrastructure;
- every enterprise IdP connector;
- a native SAML identity provider;
- every KMS/Vault/HSM adapter;
- a Kubernetes operator without demonstrated need;
- cloud marketplace packaging for every provider;
- a broad annotation-driven replacement for stable APIs;
- policy semantics implemented in deployment tooling;
- automatic compliance certification.

---

# 8. Success profile

A credible 0.9 enterprise deployment should demonstrate:

```text
Spring/JVM workload
        ↓
enterprise identity provider
        ↓
TramAI capability-based authorization
        ↓
governed runtime + control plane
        ↓
persistent encrypted state
        ↓
safe key lifecycle
        ↓
reference deployment observability
        ↓
Dashboard / headless APIs
        ↓
backup, recovery, upgrade, security runbooks
```

The deployment remains governed by the same runtime semantics proven in 0.7 and made easier to author/test in 0.8.
