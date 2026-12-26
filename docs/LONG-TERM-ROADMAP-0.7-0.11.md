# TramAI Long-Term Product Roadmap — 0.7.0 to 0.11.0

> **Status:** Long-range product direction
> **Purpose:** Keep each release coherent while preserving the architectural direction already explored in the 0.7 roadmap work.
> **Rule:** A future architectural concern may constrain an earlier design without becoming an earlier release commitment.

---

## Cross-release strategic priority: Governance Assurance (GAP-000)

**Approved direction (2026-10-11):** TramAI remains the Kotlin-first, JVM-native governed-AI runtime, with governance assurance as the primary product-ordering principle: define explicit controls, enforce them at authoritative runtime boundaries, test them, preserve version-linked evidence, and map technical evidence to *applicable* requirements and organizational ownership.

The cross-release Governance Assurance Program establishes: **GAP-100** regulatory applicability/control-to-evidence mapping; **CFG-0001/GAP-200** typed, authorized and immutable configuration revisions; **GAP-300** adversarial assurance and evidence integrity; **GAP-400** risk/evaluation/monitoring linkage; and **GAP-500** enterprise operations/integrations. See [GAP-000](strategy/governance-assurance/GAP-000.md) and the [rebaseline](strategy/governance-assurance/ROADMAP-REBASELINE.md).

**Scope and claims:** The EU AI Act applies by operator/system/use case; ISO/IEC 42001 concerns organizational AI management systems. TramAI does not automatically confer conformity or certification. Control coverage must preserve applicability, ownership, exact evidence and explicit gaps. Compliance mappings, dashboards, declarative config, simulations and GitOps cannot become alternative policy authorities. Embedded/headless operation remains supported.

**Release discipline:** 0.7.0's authoritative must-ship contract is **unchanged** by this strategic decision. The later release sections below describe proposed aligned scope, not retroactive implementation claims or unreviewed feature-completion assertions. Avoid stopping in-flight 0.7 correctness/security work.

---

## 1. Product progression

TramAI should progress through distinct product questions rather than attempt to answer all of them in one release.

| Release | Theme | Product question | Authoritative roadmap |
|---|---|---|---|
| **0.7.0** | **Governed AI Control Plane** *(published `v0.7.0`)* | Can operators see, explain, and control governed AI workloads? | [`ROADMAP-0.7.0-RELEASE-CUT.md`](ROADMAP-0.7.0-RELEASE-CUT.md) |
| **0.7.1 – 0.7.7 → 0.8.0** | **Governance DX & Intelligence** *(incremental programme)* | Can developers define, test, simulate, explain, and reconstruct governance easily? | [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) · [`0.7.1` Scope](roadmap/releases/0.7.1/RELEASE-SCOPE.md) |
| **0.9.0** | **Enterprise Deployment & Security** | Can an enterprise adopt, secure, and operate TramAI without building the surrounding platform layer itself? | [`ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md`](ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md) |
| **0.10.0** | **Governed Learning & Optimization** | Can TramAI learn from and optimize governed execution without weakening governance? | [`ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md`](ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md) |
| **0.11.0** | **Durable Workflow Composition** | Can governed workflows compose child executions and recover or compensate with explicit durable semantics? | [`ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md`](ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md) |

Potential **1.0** work starts only when the critical public contracts required for a stable governed-AI platform are mature enough for a long-term compatibility commitment.

Detailed architecture explorations that span releases live under [`design/`](design/). They are supporting material, not release-scope authority.

---

# 2. TramAI 0.7.0 — Governed AI Control Plane

## Release thesis

> **The model proposes. TramAI decides. The control plane shows why.**

0.7.0 turns the hardened 0.6.x runtime into an operational governance surface.

The release is complete when an operator can identify a governed workload, understand the policy-constrained execution decision, inspect authoritative evidence, intervene through authorized controls, and reconstruct what happened later.

## Must-ship loop

```text
Governed workload identity/version
        ↓
Classification before provider exposure
        ↓
Named provider deployments / trust zones
        ↓
Restrictive organization ∩ environment ∩ workload policy
        ↓
Authorized provider/model candidates + stable reason paths
        ↓
Policy-constrained selection and execution
        ↓
Reference external-runtime authority proof
        ↓
Authoritative typed governance evidence
        ↓
Control-plane projection/query API
        ↓
Semantic execution timeline
        ↓
OIDC-backed authentication + server-side authorization
        ↓
Authorized runtime control
        ↓
Authoritative suspended-run cancellation + future-resume fencing
        ↓
Forensic reconstruction without side effects
        ↓
Dashboard 2.0 as a client of those APIs
```

A persisted suspended run that has been authoritatively cancelled must never become executable again through late approval, process restart, or a competing resume. This is a generic runtime-control requirement, not an agent-specific feature.

## 0.7.0 non-goals

Unless an implementation finding makes one necessary for P0 correctness or security, 0.7.0 does **not** require:

- Workflow DSL 2.0;
- generic policy simulation;
- deterministic policy replay as a public capability;
- developer governance debugger;
- broad governance contract-testing UX;
- governance vocabulary/facts public extension SPI;
- semantic structured-output expansion;
- provider-neutral required-tool expansion;
- approval lifetime/remediation redesign beyond current P0 safety needs;
- governed learning traces or dataset capture;
- FinOps/adaptive optimization breadth;
- enterprise IdP productization beyond the generic OIDC/RBAC contract;
- key rotation/KMS breadth;
- Docker/Helm product packaging;
- broad Spring adoption sugar;
- broad framework-adapter matrix beyond the single 0.7 reference authority proof;
- broad compliance-framework mapping.

Those concerns remain valuable architectural inputs, but they belong to later release themes.

---

# 3. TramAI 0.7.1 – 0.8.0 — Governance DX & Intelligence

## Release thesis

> **Define governance once. Test it before production. Explain the result everywhere.**

The `0.8.0` programme focuses on the developer and governance-authoring experience over the authoritative runtime/control-plane contracts proven in `0.7.0`, with **Policy as Code** as the first major product workstream.

Capabilities are delivered through seven independently valuable intermediate releases (`0.7.1` through `0.7.7`), with **`0.8.0` serving as the final integration, qualification, and publication milestone**:

- `0.7.1` — Release Continuity & Policy as Code Preview
- `0.7.2` — Governance Facts & Policy Explanations
- `0.7.3` — Policy Simulation & Contract Testing
- `0.7.4` — Workflow Developer Experience
- `0.7.5` — Structured Semantic Contracts
- `0.7.6` — Tool Obligations & Approval Lifecycle
- `0.7.7` — Governance Replay & Cross-Runtime Assurance
- `0.8.0` — Integrated Governance DX & Intelligence Qualification & Publication

See [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) for committed incremental outcomes vs. conditional capabilities (such as `CFG-0001`, `GAP-100`, generalized adapter SDK, and `EffectReversibility` metadata), and [`reference/release-compatibility-policy.md`](reference/release-compatibility-policy.md) for the pre-`1.0` `0.7.x` additive compatibility policy.

## Candidate scope

### Governance authoring and semantics

- Workflow DSL 2.0 and state/context ergonomics;
- canonical Governance Vocabulary + Governance Facts foundation;
- controlled organization extension vocabulary;
- explicit fact provenance and authority ordering;
- narrow metadata-classification integration where useful;
- semantic structured-output contracts;
- provider-neutral typed tool invocation contracts;
- careful tool-obligation lifecycle refinement.

### Governance intelligence

- policy simulation / decision preview;
- deterministic policy replay where evidence permits;
- governance contract testing;
- developer-local governance debugger;
- deterministic findings and richer incident analysis;
- approval-lifetime and safe-replacement refinement where still needed;
- cross-runtime governance adapter SDK/TCK and additional framework integrations after the 0.7 reference proof;
- runtime capability provenance and effect/reversibility semantics (`READ_ONLY`, `REVERSIBLE`, `COMPENSATABLE`, `IRREVERSIBLE`, `UNKNOWN`) where justified.

## Core invariants

```text
same governance semantics
        ↓
execution / simulation / testing / debugger / evidence
```

No authoring surface may create a second policy engine.

Future annotations, YAML/configuration, and Kotlin DSLs are presentation/authoring surfaces over one canonical governance model.

---

# 4. TramAI 0.9.0 — Enterprise Deployment & Security

## Release thesis

> **Make the governed control plane deployable and operable as an enterprise platform component.**

0.9.0 productizes the runtime/control-plane and governance-DX foundations without changing their authority model.

See [`ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md`](ROADMAP-0.9.0-ENTERPRISE-DEPLOYMENT-AND-SECURITY.md).

## Candidate scope

### Enterprise identity compatibility

- generic OIDC compatibility profile;
- Microsoft Entra ID integration guidance/profile;
- Okta integration guidance/profile;
- Keycloak reference profile;
- group/claim → TramAI capability mapping;
- actor identity propagation and privileged-action audit;
- SAML through a reviewed broker/adapter boundary where justified rather than a second auth stack in core.

### Cryptographic lifecycle

- key-provider/key-ring abstraction;
- active key vs historical decrypt keys;
- key-ID-based record decryption;
- safe key rotation;
- restart-safe re-encryption/migration;
- retirement guard while persisted data still references an old key;
- auditable privileged key lifecycle actions;
- adapters for Vault/KMS/HSM systems as separately scoped integrations;
- unified encrypted-payload `PayloadProtectionCodec` and tenant-bound AAD `EncryptedPayloadEnvelope` (`SDO-2`) separating cleartext governance metadata from encrypted payloads, with fail-closed strict plaintext guard, safe `allowLegacyPlaintextRead = false` migration default, and OIDC-audited `REVEAL_PAYLOAD` control-plane reveal.

### Sovereign worker routing and liveness

- run-level sovereign task queues (`SDO-1`): `ExecutionPlacementRequirement`, store-enforced capability/version claiming in `WorkflowLeaseStore`/JDBC, `WorkerPlacementAuthority` attestation, and `QueueStarvationPolicy` (`ALERT_ONLY` default + opt-in `REQUIRE_RECOVERY`/`EXPIRE_TERMINAL`);
- step-level progress heartbeats (`SDO-6C`): opt-in `heartbeatTimeout` and `stepContext.heartbeat(cursor?)` recorded on existing `StepAttemptRecord` for fast-fail deadlock detection.

All `SDO-*` capabilities follow a **Stage 1 (Light) → Stage 2 (Full Refinement)** delivery model tracked in [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md).

### Reference deployment

A supported reference profile should compose, where applicable:

```text
TramAI application/runtime
TramAI control plane
Dashboard 2.0
PostgreSQL
OpenTelemetry Collector
Prometheus / Grafana
optional Keycloak
optional local model runtime
```

Candidate packaging:

1. Docker Compose reference deployment;
2. production deployment documentation;
3. Helm chart after the deployment contract is stable;
4. Kubernetes operator only if real lifecycle requirements justify one.

### Developer adoption

- Spring Boot five-minute governed-workload golden path;
- opinionated starter/configuration path;
- deployment and security runbooks;
- threat model;
- backup/recovery guidance;
- CISO/architecture guide;
- clear separation between technical-control evidence and legal/compliance claims.

---

# 5. TramAI 0.10.0 — Governed Learning & Optimization

## Release thesis

> **Learn and optimize from governed outcomes without turning governance into surveillance or allowing optimization to widen authority.**

See [`ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md`](ROADMAP-0.10.0-GOVERNED-LEARNING-AND-OPTIMIZATION.md).

## Candidate scope

### Governed learning

- canonical semantic learning traces;
- privacy-safe evaluation capture;
- explicit learning eligibility separate from audit retention;
- minimization/redaction;
- retention/deletion/lineage;
- controlled dataset export;
- evaluation/SFT/preference/distillation adapters where justified.

Core privacy gate:

> **No production raw-content learning capture before capture, retention, access, deletion, residency, and export boundaries are explicit and proven.**

### Policy-constrained optimization

Preserve:

```text
authorized = governance constraints
viable     = authorized ∩ operational constraints
selected   = optimization(viable)
```

Candidate signals:

- availability/health;
- quota/capacity;
- cost/budget;
- latency;
- quality;
- locality;
- provider/deployment preference;
- energy/carbon signals where trustworthy and explicitly configured.

Optimization may choose or further constrain. It may never create authority.

### FinOps

- cost/usage evidence;
- workload/provider/model attribution;
- budget-aware selection within the authorized set;
- explainable optimization reasons;
- explicit unknown/missing-price semantics.

### Sovereign durable workflow extensions (staged Light → Full)

- governed signals, validated updates on suspended runs, and monotonic mid-flight `RECLASSIFY`/`PAUSE` governance signals (`SDO-3`);
- JDBC-native indexed run visibility over extensible fixed canonical governance attributes plus audited `BATCH_CANCEL` over an extensible forensic batch envelope (`SDO-4`);
- compensation, child workflows, and nested checkpointing/fan-out are intentionally reserved for 0.11 (`SDO-5`, `SDO-6A`, `SDO-6B`).

Detailed contracts and Stage 1 (Light) → Stage 2 (Full Refinement) tracking live in [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md).

---

# 6. TramAI 0.11.0 — Durable Workflow Composition

## Release thesis

> **Compose durable workflows across explicit child boundaries, and recover from partial effects with honest, policy-governed semantics.**

See [`ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md`](ROADMAP-0.11.0-DURABLE-WORKFLOW-COMPOSITION.md).

Candidate scope:

- governed compensation and saga semantics built on 0.8 effect-reversibility metadata (`SDO-5`);
- typed child workflows with independent placement and lineage (`SDO-6A`);
- versioned nested branch checkpointing and child-based durable fan-out (`SDO-6B`).

This is a candidate release boundary, not a feature-completion claim. Each implementation slice still requires an ADR where architectural boundaries change, threat review, migration contracts, and capacity/prioritization review.

# 7. Architecture commitments across releases

Later releases may influence earlier architecture only where a wrong earlier design would make the later capability unsafe or incompatible.

Examples:

| Later capability | Earlier architecture commitment |
|---|---|
| Enterprise IdPs | 0.7 authorization must be identity-provider neutral and capability based |
| Key rotation | encrypted records must retain enough key identity/version information for historical decryption |
| Workflow DSL 2.0 | canonical workflow/runtime semantics must not depend on one authoring syntax |
| Governance debugger | decisions must expose stable structured reason paths |
| Policy replay | evidence/configuration identities must preserve historical semantics |
| Governed autonomous workers | 0.7 persisted suspended-run cancellation must establish authoritative terminal state and fence future resume |
| Learning traces | audit/telemetry must not silently become training-data collection |
| Adaptive optimization | authorization, viability, and selection must remain distinct stages |
| Helm/reference deployment | Dashboard/control plane must remain headless/API-first and not own policy authority |
| Cross-runtime governance adapters | 0.7 workload identity, decisions, approval, and evidence must not depend on TramAI owning the agent runtime |
| Governance simulation/testing | 0.7 deterministic policy/authorization evaluation must remain side-effect-free and reusable rather than embedding execution side effects into decision meaning |
| Effect-aware governance/compensation | 0.7 cancellation and evidence must distinguish fencing future execution from reversing or compensating external effects that already occurred |
| Enforcement provenance | 0.7 evidence/query contracts must preserve the difference between authoritative enforcement, partial instrumentation, observation, and imported evidence |
| Sovereign worker routing (`SDO-1`) | Run-level `ExecutionPlacementRequirement` and store-enforced claiming in 0.9 must not leak `tramai-security` dependencies into `tramai-orchestration` |
| Encrypted payload protection (`SDO-2`) | `WorkflowStateCodec` stays a clean wrappable serialization boundary in 0.8 so encryption decorators and tenant-bound AAD context binding plug in cleanly in 0.9 |
| Governed signals & updates (`SDO-3`) | 0.8 Workflow DSL 2.0 and approval lifecycle refinement must not hardcode approval-only suspension assumptions |
| Governed compensation & sub-workflows (`SDO-5` / `SDO-6`) | 0.8 `EffectReversibility` metadata stays strictly separated from execution; cross-zone delegation relies on typed child workflows (`SDO-6A`, targeted for 0.11) rather than shared-state step handoff |

Core rule:

> **Design for the future capability when necessary; do not ship the future capability early merely because the architecture anticipates it.**

---

# 8. Release discipline

A proposed capability belongs in a release only when it answers that release's primary product question.

For any addition, ask:

1. Which release thesis does this capability serve?
2. Does the current release become unsafe or incoherent without it?
3. Is only an architecture boundary needed now?
4. Can implementation safely move to the next themed release?

Default to the later release when the answer is uncertain.

---

# 9. Documentation authority

Release ownership is determined in this order:

1. `ROADMAP.md` — top-level navigation and release overview;
2. `LONG-TERM-ROADMAP-0.7-0.11.md` — cross-release product strategy;
3. the programme/release top-level roadmap file (`docs/ROADMAP-*.md`) — outcomes, incremental sequence, and scope boundaries;
4. version-specific release scopes and execution boards (`docs/roadmap/releases/<version>/`) — actionable release acceptance and `R*` tasks;
5. `docs/reference/release-compatibility-policy.md` — versioning, pre-`1.0` compatibility rules, and release lifecycle;
6. `docs/adr/` and `docs/releases/` — accepted architectural decisions and immutable historical release evidence;
7. `design/` notes — supporting architecture, invariants, threat analysis, and implementation ideas.

Historical version labels inside `design/` notes never override the active release roadmap.

---

# 10. Path toward 1.0

1.0 should not be scheduled merely because 0.11 is complete.

A 1.0 decision should instead evaluate whether TramAI has stable contracts for the parts organizations must safely depend on, including:

- governance decision semantics;
- policy composition boundaries;
- provider/tool execution contracts;
- approval authority semantics;
- evidence/audit compatibility;
- workload identity and control-plane contracts;
- persistence/recovery compatibility;
- security and deployment expectations;
- upgrade/migration guarantees.

Append-only checkpoint history with governed reset (`SDO-6D`) and Stage 2 refinements of `SDO-1..6` are tracked in [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md) as post-0.11 / 1.0-readiness maturity candidates.

> **The goal is not to reach 1.0 quickly. The goal is to make a 1.0 compatibility promise worth trusting.**
