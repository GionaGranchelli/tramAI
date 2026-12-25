# TramAI 0.7.1 — Execution Board

> **Release:** `0.7.1` — Release Continuity & Policy as Code Preview
> **Release scope:** [`RELEASE-SCOPE.md`](./RELEASE-SCOPE.md)
> **Programme roadmap:** [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../../../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md)
> **Compatibility policy:** [`release-compatibility-policy.md`](../../../reference/release-compatibility-policy.md)
> **Starting baseline:** `origin/master` @ `bbdbda646fdca3a73ee3cb1fdd4c80e791ea3acc` (`0.7.1-SNAPSHOT`); published `v0.7.0` @ `fe577ef8ec60f7fc0d4fb7f782aa2102b33b2c5e`

---

## 1. Task Overview

| Task ID | Title | Priority | Dependencies | Status |
|---|---|---|---|---|
| **R071-01** | Roadmap and compatibility ratification | P0 | — | 🟡 Active |
| **R071-02** | Platform/server publication continuity | P0 | R071-01 | ⚪ Planned |
| **R071-03** | Release documentation integrity | P0 (if reproduced) | R071-01 | ⚪ Planned |
| **R071-04** | Mutation release authority reconciliation | P0 | R071-01 | ⚪ Planned |
| **R071-05** | Signing, publication and consumer continuity | P0 | R071-02, R071-04 | ⚪ Planned |
| **R071-06** | Policy as Code qualification | P0 | R071-01 | ⚪ Planned |
| **R071-07** | Policy artifact publication enrollment | P0 (conditional) | R071-02, R071-06, Owner GO | ⚪ Planned |
| **R071-08** | External consumer reference experience | P0 (conditional) | R071-07 | ⚪ Planned |
| **R071-09** | Integrated release qualification | P0 | R071-02 – R071-08 | ⚪ Planned |
| **R071-10** | Publish and independently verify `0.7.1` | P0 | R071-09, Owner Release Auth | ⚪ Planned |

Status legend: `⚪ Planned` · `🟡 Active` · `🟣 Review` · `✅ Complete` · `⛔ Blocked`.

> **Optional / Non-blocking work:** PR `#674` (`ci(release): deduplicate local dry-run invocations`) remains **optional** outside the mandatory feature-delivery path unless concrete evidence establishes a release dependency and equivalence proof is complete.

---

## 2. Critical Path & Parallelism

```text
R071-01 (Ratify roadmap & policy)
  ├──► R071-02 (Platform/server continuity, #663) ──┐
  ├──► R071-03 (Docs integrity, #675)               ├──► R071-05 (Signing/pub/consumer) ──┐
  ├──► R071-04 (Mutation authority reconciliation) ─┘                                     ├──► R071-09 (Qualification) ──► R071-10 (Publish)
  └──► R071-06 (PAC qualification & GO/NO-GO) ──► [Owner Auth] ──► R071-07 (Enroll) ──► R071-08 (Consumer example) ────────┘
```

After `R071-01` merges, `R071-02`, `R071-03`, `R071-04`, and `R071-06` may proceed concurrently in isolated worktrees/branches targeting `master`.

---

## 3. Detailed Task Specifications

### R071-01 — Roadmap and compatibility ratification

- **Objective:** Deliver the documentation-only PR establishing the incremental `0.7.1`–`0.7.7` → `0.8.0` roadmap, pre-`1.0` additive compatibility policy, unambiguous `R*` task naming, and this execution board.
- **Acceptance criteria:**
  - Incremental roadmap (`0.7.1`–`0.7.7` → `0.8.0`) established across authoritative roadmap documents.
  - Pre-`1.0` compatibility policy and release lifecycle documented.
  - `0.7.1` release scope and execution board established under `docs/roadmap/releases/0.7.1/`.
  - Historical `0.7.1`–`0.7.8` sub-epic identifiers disambiguated from `0.7.1`–`0.7.7` release versions without rewriting historical records.
  - Current documentation (`ROADMAP.md`, `README.md`, `docs/STATUS.md`, long-term & 0.8.0 roadmaps, reference indexes) reconciled.
  - Documentation gates and `verifyPr -PchangeClass=documentation` pass.

---

### R071-02 — Platform/server publication continuity

- **Objective:** Restore supported `0.7.0` platform/server publication semantics on `master` (originally fixed on the `0.7.0` release line in `#652`). Evaluate and reuse open PR `#663` where appropriate; do **not** assume `#663` remains merge-ready without re-verification against current `master`.
- **Acceptance criteria:**
  - `tramai-server` publication status (`published`) and maturity (`preview`) reconciled in `config/quality/module-catalog.yml`.
  - `tramai-platform` exposes `tramai-server` as an `api` dependency matching `0.7.0` consumer expectations.
  - `tramai-bom` and publication catalogue are consistent.
  - Existing module boundary authority (`config/quality/module-boundaries.yml`) is preserved without introducing forbidden edges or relaxing generic published-to-internal rules.
  - An external consumer compiles cleanly against the expected platform/server dependency graph.
  - Existing `WorkflowRunStore` ownership protections (landed via `#662`) are preserved.

---

### R071-03 — Release documentation integrity

- **Objective:** Establish current `verifyReleaseDocumentationIntegrity` status on `master` and evaluate the remaining applicability of open PR `#675`.
- **Acceptance criteria:**
  - Reproduce any remaining broken relative links or hardcoded local user paths on current `master`.
  - Resolve genuine broken or non-portable release references while preserving historical evidence and verdicts intact.
  - Avoid duplicating corrections already delivered by `R071-01` (such as `ROADMAP.md`).
  - Close as unnecessary if `verifyReleaseDocumentationIntegrity` already passes on `master` and no release-critical documentation defect remains.

---

### R071-04 — Mutation release authority reconciliation

- **Objective:** Establish the exact release mutation comparison on the `0.7.1-SNAPSHOT` development line against the authoritative mutation baseline at **`config/quality/mutation-baseline.json`**.
- **Acceptance criteria:**
  - Run the canonical release mutation comparison and identify the exact failing diagnostics, if any.
  - Clearly distinguish genuine regressions (`KILLED → NON_KILLED`), historical baseline drift, population changes, classification changes, and PIT measurement nondeterminism.
  - Preserve existing mutation authority and ratchets (`M01`, `M31`–`M34`).
  - Resolve genuine release blockers through the smallest justified, evidence-backed fix.
  - Do **not** carry forward the version-specific `0.7.0` acceptance ledger (`#658`/`#659`).
  - Do **not** blindly refresh `config/quality/mutation-baseline.json` merely to make CI green.
  - Preserve historical mutation evidence and classifications.

---

### R071-05 — Signing, publication and consumer continuity

- **Objective:** Verify `0.7.1` release readiness against all supported `0.7.0` publication, signing, and consumer-resolution guarantees.
- **Acceptance criteria:**
  - Existing `verifySovereignRuntimeSignedBundle` verification is preserved and passing.
  - Publication and signing contracts (`publish.yml`, keyserver verification, Central Portal handoff, POM/sources/javadoc metadata) are verified for `0.7.1`.
  - Existing consumer smoke verification (`examples/sovereign-runtime-consumer-smoke`, `examples/kotlin-springboot-example`, `examples:java-consumer-smoke`, `examples:kotlin-consumer-smoke`) remains effective.
  - Release-specific workflow configuration is verified appropriate for `0.7.1` (no stale `0.7.0`-only baseline overrides).
  - Additional signing hardening proposed in `#651` and `#654` (`verify-published-signatures.py`) is evaluated separately as hardening rather than a `0.7.0` regression fix.
  - PR `#674` remains optional unless evidence establishes a concrete release dependency.
  - No weakening or removal of publication or release gates.

---

### R071-06 — Policy as Code qualification

- **Objective:** Qualify the existing PAC-3 (`tramai-policy`) and PAC-4 (`tramai-policy-runtime`) implementation for potential external publication. **This task does not automatically authorize publication.**
- **Acceptance criteria:**
  - Audit public API maturity and inspect `api/*.api` + compiled bytecode for accidental Kotlin/JVM exposure (internal helpers, default-arg synthetics, unintended public constructors or transitive types).
  - Inspect dependency isolation (`verifyTramaiPolicyDependencyIsolation`) and verify transitive dependency graphs for both modules.
  - Verify policy evaluation determinism (strong Kleene short-circuiting, UTF-8 canonical ordering, bounded resource budgets).
  - Verify canonical policy identity, content digest stability, and strict JSON codec round-trip equivalence.
  - Verify restrictive policy composition with existing `ProviderMinimizationPolicy` and `ProviderInputRelease`.
  - Verify provider-input enforcement across sync, streaming, fallback, and retry paths (recomputation on deployment change, zero transport calls on denial, no in-place mutation of canonical input).
  - Confirm fail-closed behavior on missing/stale/invalid facts, indeterminate results, evaluator failures, and missing minimizer handlers.
  - Document exact supported vs. unsupported capabilities and explicit `preview` (`tramai-policy`) / `experimental` (`tramai-policy-runtime`) compatibility commitments.
  - Assess and draft any required amendment to [`ADR-022`](../../../adr/adr-022-policy-as-code-constraint-library.md) or successor ADR.
  - Produce an explicit, evidence-backed publication **GO/NO-GO** recommendation for owner review.

---

### R071-07 — Policy artifact publication enrollment

- **Precondition:** Conditional on successful `R071-06` qualification and **explicit owner authorization**.
- **Acceptance criteria:**
  - Approved architecture (`ADR-022` amendment or successor) and publication decision recorded.
  - `tramai-policy` enrolled in `config/quality/module-catalog.yml` at its approved maturity (`preview`) and publication status (`published`).
  - `tramai-policy-runtime` enrolled at its approved maturity (`experimental`) and publication status (`published`).
  - Module catalogue, `config/quality/module-boundaries.yml`, `tramai-bom`, and generated `docs/reference/module-matrix.md` reconciled.
  - Publication metadata (POMs, sources, javadocs, transitive dependencies) verified.
  - API dumps (`api/*.api`) and compatibility migration evidence (`config/quality/api-migrations.yml`) complete without altering retained historical entries.
  - Existing published modules remain fully usable without adopting `tramai-policy` or `tramai-policy-runtime`.

---

### R071-08 — External consumer reference experience

- **Precondition:** Conditional on `R071-07` enrollment.
- **Objective:** Deliver a reproducible external-consumer example verified against qualified artifacts in an isolated local staging repository prior to Maven Central publication.
- **Acceptance criteria:**
  - Consumer project does **not** depend on the TramAI source checkout or `project(":...")` references.
  - Imports supported TramAI dependencies through `tramai-bom` from an isolated staging repository.
  - Defines a declarative provider-input policy (Kotlin DSL and/or canonical JSON).
  - Validates and installs the policy explicitly via `PolicyBackedProviderMinimizationPolicy`.
  - Demonstrates PII redaction before provider exposure.
  - Demonstrates a policy-denied request with **zero** provider transport calls.
  - Demonstrates inspection of available runtime governance evidence.
  - Explicitly documents current limitations (including PAC-4 D04 refusal granularity and `experimental` maturity of `tramai-policy-runtime`).
  - Provides deterministic, reproducible tests suitable for CI.
  - Relevant consumer verification is repeated against Maven Central after publication in `R071-10`.

---

### R071-09 — Integrated release qualification

- **Objective:** Execute full end-to-end qualification on the exact `0.7.1` release candidate commit and produce an explicit release **GO/NO-GO** recommendation.
- **Acceptance criteria:**
  - All applicable mandatory quality gates pass (`verifyPr`, `verify060MaintainabilityRelease`, `verify060Architecture`, `verifySovereignRuntimeClosure`, `verifySovereignRuntimePublication`, `verifySovereignRuntimeSignedBundle`, `verifyReleaseDocumentationIntegrity`).
  - Existing supported `0.7.0` consumer contracts remain compatible (verified via consumer smoke tests and API compatibility checks).
  - Publication and dependency metadata are verified across all published modules and `tramai-bom`.
  - All public API changes have verified authority in `api/*.api` and `config/quality/api-migrations.yml`.
  - Release notes (`docs/releases/0.7.1-release-notes.md`), readiness record, `CHANGELOG.md`, and migration guidance are complete.
  - Required signing and bundle-manifest evidence is generated and verified.
  - Exact release candidate commit SHA is recorded.
  - Known limitations and residual risks are explicitly documented.
  - Explicit release **GO/NO-GO** recommendation is submitted for owner review.

---

### R071-10 — Publish and independently verify `0.7.1`

- **Precondition:** Requires separate, explicit owner release authorization on the exact qualified commit from `R071-09`.
- **Acceptance criteria:**
  - Approved immutable release commit tagged as `v0.7.1` with `tramaiVersion=0.7.1`.
  - Signed artifacts published to Maven Central via `.github/workflows/publish.yml` and released through Central Portal.
  - Published Maven Central POMs, JARs, signatures, and `tramai-bom:0.7.1` verified independently (HTTP 200 and signature check).
  - External consumer verification (including `R071-08` reference scenario where enrolled) passes against live Maven Central artifacts.
  - GitHub Release `v0.7.1` published with accurate capabilities, Maven Central coordinates, and explicit known limitations.
  - `master` advanced to the next development snapshot (`0.7.2-SNAPSHOT`) with `0.7.1` release records committed.
