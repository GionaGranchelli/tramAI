# TramAI 0.8.0 — Governance DX & Intelligence

> **Status:** Authoritative incremental programme roadmap for TramAI `0.7.1`–`0.7.7` → `0.8.0`
> **Depends on:** TramAI `0.7.0` — Governed AI Control Plane (`v0.7.0`)
> **Active release:** [`0.7.1` Release Scope](roadmap/releases/0.7.1/RELEASE-SCOPE.md) · [`0.7.1` Execution Board](roadmap/releases/0.7.1/EXECUTION-BOARD.md)
> **Compatibility & versioning policy:** [`docs/reference/release-compatibility-policy.md`](reference/release-compatibility-policy.md)
> **Long-term sequence:** [`LONG-TERM-ROADMAP-0.7-0.11.md`](LONG-TERM-ROADMAP-0.7-0.11.md)

---

## 1. Release thesis & delivery model

> **Define governance once. Test it before production. Explain the result everywhere.**

The `0.8.0` programme delivers developer and governance-authoring capabilities over the authoritative runtime, evidence, control, and reconstruction contracts proven in `0.7.0`.

**Policy as Code** is the first major product workstream. Rather than accumulating all capabilities into one large release cut, TramAI delivers this programme through **seven incremental, independently valuable intermediate releases (`0.7.1` through `0.7.7`)** culminating in **`0.8.0` as the final integration, qualification, and publication milestone**.

The central invariant is:

```text
one canonical governance/runtime meaning
        ↓
authoring / validation / evaluation / simulation / contract testing
        ↓
runtime enforcement / evidence / debugging / replay
```

No DSL, annotation layer, YAML/configuration format, simulator, debugger, or testing surface may become a second policy engine, an independent workflow executor, or a speculative generalized semantic platform. Existing runtime governance remains authoritative.

> **Programme discipline:**
> - The dedicated CLEAN optimization campaign is **closed** (`CLEAN-02K` concluded STOP; no `CLEAN-02L`). Technical debt is addressed only when required by a concrete release dependency, correctness defect, or demonstrated consumer need.
> - Release boundaries below are the approved planning baseline and may be adjusted only through an explicit, evidence-backed owner decision.
> - Historical internal sub-epics `0.7.1`–`0.7.8` under [`docs/roadmap/0.7.0/`](roadmap/0.7.0/README.md) were delivered inside `v0.7.0` and remain distinct from the `0.7.1`–`0.7.7` Maven releases (`R071-*`–`R080-*`).

---

## 2. Approved incremental release sequence (`0.7.1` → `0.8.0`)

| Release | Theme | Primary consumer outcome | Authoritative status |
|---|---|---|---|
| **0.7.1** | **Release Continuity & Policy as Code Preview** | Define, validate, install, and enforce declarative provider-input policies through qualified TramAI artifacts | Active ([Scope](roadmap/releases/0.7.1/RELEASE-SCOPE.md) · [Board](roadmap/releases/0.7.1/EXECUTION-BOARD.md)) |
| **0.7.2** | **Governance Facts & Policy Explanations** | Understand which governance facts, constraints, and policy rules produced a decision | Planned baseline |
| **0.7.3** | **Policy Simulation & Contract Testing** | Test governance changes before production without performing real external effects | Planned baseline |
| **0.7.4** | **Workflow Developer Experience** | Author governed workflows using safer, more ergonomic typed state and context contracts | Planned baseline |
| **0.7.5** | **Structured Semantic Contracts** | Enforce deterministic business invariants on model-generated structured outputs | Planned baseline |
| **0.7.6** | **Tool Obligations & Approval Lifecycle** | Govern required tool execution and approval lifecycles with explicit, deterministic contracts | Planned baseline |
| **0.7.7** | **Governance Replay & Cross-Runtime Assurance** | Reproduce supported governance decisions and validate enforcement across supported JVM runtime boundaries | Planned baseline |
| **0.8.0** | **Governance DX & Intelligence** | Complete, integrated, and qualified governance developer experience | Final integration & qualification milestone |

### 2.1 `0.7.1` — Release Continuity & Policy as Code Preview

- **Primary consumer outcome:** A developer can define, validate, install, and enforce declarative provider-input policies through qualified TramAI artifacts.
- **Scope:**
  - restore relevant `0.7.0` publication and consumer compatibility (`R071-02`);
  - establish release documentation, mutation authority, signing, and consumer verification continuity (`R071-03`–`R071-05`);
  - qualify existing PAC-3 (`tramai-policy`) and PAC-4 (`tramai-policy-runtime`) implementation, including public API maturity and accidental Kotlin/JVM surface review (`R071-06`);
  - prepare `tramai-policy` for `preview` publication and `tramai-policy-runtime` for `experimental` publication (`R071-07`, conditional on `R071-06` and explicit owner authorization);
  - deliver a reproducible external-consumer reference example (`R071-08`) while preserving explicit immutable policy installation and existing runtime enforcement authority.
- **Current status:** PAC-0 through PAC-4 are closed on `master` (see [ADR-022](adr/adr-022-policy-as-code-constraint-library.md) and the [PAC-4 qualification report](design/POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md)). Both `tramai-policy` and `tramai-policy-runtime` remain **internal-only** and excluded from publication and `tramai-bom`; publication is **not** authorized until `R071-06` succeeds and the repository owner grants explicit PAC publication approval for `R071-07`. Studio 3.0 (`tramai-dashboard`) remains internal-only.
- **Authoritative scope & tasks:** [`docs/roadmap/releases/0.7.1/RELEASE-SCOPE.md`](roadmap/releases/0.7.1/RELEASE-SCOPE.md) and [`EXECUTION-BOARD.md`](roadmap/releases/0.7.1/EXECUTION-BOARD.md).

### 2.2 `0.7.2` — Governance Facts & Policy Explanations

- **Primary consumer outcome:** Developers and operators can understand which governance facts, constraints, and policy rules contributed to a decision.
- **Candidate scope:**
  - shared typed governance vocabulary across supported routing, tool, approval, and data boundaries;
  - typed Governance Facts with explicit provenance and authority ordering;
  - restrictive constraint composition;
  - structured policy decision explanations with rule and policy identity attribution;
  - safe, deterministic reason information while preserving the distinction between evaluation, enforcement, and evidence;
  - narrow metadata-driven classification precedence where useful (never silently downgrading stronger classification).
- **Detailed design:** [`design/GOVERNANCE-VOCABULARY-AND-FACTS.md`](design/GOVERNANCE-VOCABULARY-AND-FACTS.md), [`design/DOCUMENT-METADATA-CLASSIFICATION.md`](design/DOCUMENT-METADATA-CLASSIFICATION.md).

### 2.3 `0.7.3` — Policy Simulation & Contract Testing

- **Primary consumer outcome:** Application teams can test governance changes before production without performing real external effects.
- **Candidate scope:**
  - offline policy decision preview / simulation over the canonical evaluator;
  - deterministic governance contract tests executing production semantics offline;
  - policy scenario fixtures and decision/obligation assertions;
  - proven simulation/runtime semantic parity;
  - explicit prevention of unintended side effects;
  - CI-consumable governance tests.
- **Detailed design:** [`design/GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md`](design/GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md), [`design/ECOSYSTEM-GOVERNANCE-STRATEGY.md`](design/ECOSYSTEM-GOVERNANCE-STRATEGY.md).

### 2.4 `0.7.4` — Workflow Developer Experience

- **Primary consumer outcome:** Developers can author governed workflows using safer and more ergonomic typed state and context contracts.
- **Candidate scope:**
  - Workflow DSL 2.0 improvements over the existing `tramai-orchestration` builder;
  - typed immutable state-update ergonomics;
  - explicit separation of durable workflow state, immutable run context, and framework-owned step context;
  - nested and parallel propagation semantics;
  - resume and replay context integrity;
  - canonical workflow definition compatibility (identical definition digest).
- **Detailed design:** [`design/WORKFLOW-DX-AND-DSL.md`](design/WORKFLOW-DX-AND-DSL.md).

### 2.5 `0.7.5` — Structured Semantic Contracts

- **Primary consumer outcome:** Developers can enforce deterministic business invariants on model-generated structured outputs.
- **Candidate scope:**
  - deterministic post-generation cross-field and invocation-aware semantic validation;
  - typed validation violations and reason codes;
  - safe repair feedback integrated with the existing structured retry loop;
  - schema/runtime validation alignment;
  - fail-closed prevention of invalid typed values crossing application boundaries.
- **Detailed design:** [`design/STRUCTURED-SEMANTIC-CONTRACTS.md`](design/STRUCTURED-SEMANTIC-CONTRACTS.md).

### 2.6 `0.7.6` — Tool Obligations & Approval Lifecycle

- **Primary consumer outcome:** Developers can govern required tool execution and approval lifecycles with explicit, deterministic contracts.
- **Candidate scope:**
  - provider-neutral distinction between tool availability and required execution (`required-any`, `required-named`);
  - bounded tool-obligation lifecycle and fail-closed interactions with governance and approval;
  - policy-driven approval validity and expiry where justified;
  - exact single-use execution authority, safe replacement/reissue semantics, and race-safe durable approval lineage without reopening terminal historical authority.
- **Detailed design:** [`design/TOOL-INVOCATION-CONTRACTS.md`](design/TOOL-INVOCATION-CONTRACTS.md), [`design/TOOL-OBLIGATION-LIFECYCLE-REFINEMENT.md`](design/TOOL-OBLIGATION-LIFECYCLE-REFINEMENT.md), [`design/APPROVAL-VALIDITY-REPLACEMENT-AND-LIFECYCLE.md`](design/APPROVAL-VALIDITY-REPLACEMENT-AND-LIFECYCLE.md).

### 2.7 `0.7.7` — Governance Replay & Cross-Runtime Assurance

- **Primary consumer outcome:** Developers can reproduce supported governance decisions and validate enforcement across supported JVM runtime boundaries.
- **Candidate scope:**
  - deterministic policy replay where recorded evidence permits it (building on `0.7.0` forensic reconstruction);
  - developer-local governance debugging and deterministic incident findings;
  - cross-runtime governance compatibility, bounded adapter contracts, and TCK qualification (turning the `0.7.0` XR1 proof into a reusable contract only where justified);
  - enforcement-boundary attribution, evidence authority, and provenance guarantees;
  - resolution or explicit bounded disposition of issue `#524` (authenticated event-origin attribution) and issue `#416` (deployment-scoped `WorkflowRunStore` idempotency).
- **Truthfulness rule:** Do not promise authenticated enforcement origin or deployment-level isolation until their respective contracts have been implemented and qualified.
- **Detailed design:** [`design/GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md`](design/GOVERNANCE-RECONSTRUCTION-AND-REPLAY.md), [`design/ECOSYSTEM-GOVERNANCE-STRATEGY.md`](design/ECOSYSTEM-GOVERNANCE-STRATEGY.md).

### 2.8 `0.8.0` — Governance DX & Intelligence (Integration & Qualification Milestone)

- **Primary consumer outcome:** A complete, integrated, and qualified developer experience for defining, testing, enforcing, explaining, and reconstructing AI governance.
- **Scope:**
  - end-to-end integrated qualification across all capabilities delivered in `0.7.1`–`0.7.7`;
  - cross-module compatibility and public API maturity review (without automatically promoting every experimental API to stable or declaring a `1.0` commitment);
  - governance semantics consistency across runtime, simulation, testing, debugging, and replay;
  - reference application qualification, documentation, and migration guidance;
  - performance, reliability, and release-readiness qualification;
  - signed release publication and external consumer verification.
- **Discipline:** Avoid deferring major unfinished feature programmes into `0.8.0`.
- **Final roadmap task (numbered `R080-*` task assigned when the `0.8.0` execution board is opened):** **Publish and independently verify TramAI `0.8.0`.**

---

## 3. Conditional and deferred capabilities

Existing strategic explorations remain preserved in the repository, but are explicitly distinguished from committed `0.7.1`–`0.8.0` release outcomes. Each capability below requires demonstrated developer-experience or governance value—and an explicit owner decision—before becoming mandatory release scope:

| Capability | Reference | Disposition & Decision Criteria | Potential Placement |
|---|---|---|---|
| **CFG-0001 managed configuration descriptors** | [`CONFIGURATION-AUTHORITY.md`](strategy/governance-assurance/CONFIGURATION-AUTHORITY.md) | Conditional — adopt only typed read/validation descriptors when authoring DX justifies them; managed production mutation/UI stays in `0.9.0`. | `0.7.2`–`0.7.7` or `0.9.0` |
| **GAP-100 regulatory applicability crosswalk** | [`GAP-000.md`](strategy/governance-assurance/GAP-000.md) · [`REGULATORY-BASELINE.md`](strategy/governance-assurance/REGULATORY-BASELINE.md) | Conditional — include versioned applicability/evidence pointers only after normative review; never claim automatic EU AI Act/ISO 42001 conformity. | `0.7.7` or `0.9.0` |
| **Generalized adapter SDK & additional runtime adapters** | [`ECOSYSTEM-GOVERNANCE-STRATEGY.md`](design/ECOSYSTEM-GOVERNANCE-STRATEGY.md) | Conditional — generalize beyond bounded XR1 / TCK contracts only when 2+ real JVM runtimes prove the abstraction generalizes without leaking framework concepts into core. | `0.7.7` or post-`0.8.0` |
| **`EffectReversibility` metadata** | [`LONG-TERM-ROADMAP-0.7-0.11.md`](LONG-TERM-ROADMAP-0.7-0.11.md) | Conditional — introduce metadata-only (`READ_ONLY`, `REVERSIBLE`, `COMPENSATABLE`, `IRREVERSIBLE`, `UNKNOWN`) where tool/approval risk semantics justify it; keep execution/compensation in `0.11.0` (`SDO-5`). | `0.7.6`–`0.7.7` or `0.11.0` |
| **Advanced Policy-as-Code expressions & generalized obligation catalogues** | [`POLICY-AS-CODE-SEMANTICS.md`](design/POLICY-AS-CODE-SEMANTICS.md) | Deferred — quantifiers, temporal comparisons, and parameterized obligations wait for concrete consumer use cases beyond provider-input minimization. | `0.7.2+` or post-`0.8.0` |
| **Dynamic policy activation & multi-tenant policy selection** | [`ADR-022`](adr/adr-022-policy-as-code-constraint-library.md) | Deferred — explicit immutable binding remains mandatory through `0.7.1`; managed rollout belongs with `CFG-0001` / `0.9.0`. | `0.9.0` |

---

## 4. Architecture commitments for `0.9` / `0.10` / `0.11` durable orchestration (no added `0.8` scope)

This section adds **zero new implementation scope** to `0.7.1`–`0.8.0`; it preserves three lightweight compatibility seams required by [`design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md`](design/SOVEREIGN-DURABLE-ORCHESTRATION-PATTERNS.md):

1. **Suspension extensibility (`0.7.4`, `0.7.6`):** Workflow DSL 2.0 and Approval Lifecycle Refinement must not hardcode approval-only suspension assumptions so governed signals/updates (`SDO-3`) can integrate in `0.10.0` and nested branch path cursors (`SDO-6B`) can integrate in `0.11.0`.
2. **Wrappable serialization boundary:** `WorkflowStateCodec` stays a clean, decorator-friendly serialization seam so encrypted payload protection (`SDO-2`) wraps it cleanly in `0.9.0` without modifying `WorkflowRunner`.
3. **Metadata-only effect semantics:** If `EffectReversibility` metadata is adopted, it remains strictly separated from execution so LIFO governed compensation (`SDO-5`) can build cleanly on it in `0.11.0`.

---

## 5. Dependencies on `0.7.0`

The `0.7.1`–`0.8.0` programme assumes `0.7.0` has established stable enough contracts for:

- workload/configuration identity;
- classification-before-provider-exposure;
- named trust topology and restrictive policy composition;
- authorization / viability / selection separation;
- typed governance evidence and structured reason paths;
- control-plane projection/query;
- authorized runtime control;
- authoritative persisted suspended-run cancellation and future-resume fencing;
- forensic reconstruction without side effects;
- one reference external-runtime authority proof showing that governance semantics do not require TramAI to own the agent runtime;
- evidence authority/provenance semantics that distinguish authoritative enforcement from instrumented, observed, or imported facts.

0.8 may improve authoring and analysis around those contracts but must not redefine their authority model casually.

---

## 6. Explicit non-goals

0.8 does not require:

- enterprise IdP productization, KMS/Vault/HSM breadth, Docker/Helm packaging, or CISO/operator productization owned by 0.9;
- governed raw-content learning capture, dataset export, FinOps breadth, or adaptive optimization owned by 0.10;
- a generic business-rules engine;
- a general ontology/knowledge-graph platform;
- a promise to productize every JVM framework adapter in one release;
- a second workflow executor;
- a second policy engine;
- a visual workflow builder as a release blocker;
- generic YAML/JSON workflow execution semantics independent from canonical runtime definitions.

---

## 7. Release proof

0.8 should be able to demonstrate that a developer can:

```text
define a governed workload
        ↓
express canonical workflow/governance intent ergonomically
        ↓
preview/simulate a decision
        ↓
run deterministic governance contract tests
        ↓
execute through the same authoritative TramAI runtime
        ↓
inspect structured reasons/debug information
        ↓
govern at least one non-TramAI-authored JVM workload through the same semantic authority
        ↓
reconstruct/replay deterministic governance meaning where evidence permits
```

The same inputs and policy semantics must not produce one meaning in simulation and another meaning in runtime merely because different code paths exist.

---

## 8. Design-note rule

Detailed documents under [`design/`](design/) preserve architecture explorations created during earlier roadmap work. Their internal historical version labels do not determine implementation ownership.

This file, [`LONG-TERM-ROADMAP-0.7-0.11.md`](LONG-TERM-ROADMAP-0.7-0.11.md), and version-specific release scopes under `docs/roadmap/releases/` determine active release scope.
