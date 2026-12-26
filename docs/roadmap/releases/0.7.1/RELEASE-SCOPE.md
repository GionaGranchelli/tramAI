# TramAI 0.7.1 — Release Scope

> **Release:** `0.7.1` — Release Continuity & Policy as Code Preview
> **Status:** Active planning & execution (current development version `0.7.1-SNAPSHOT`)
> **Baseline:** Published `v0.7.0` (`fe577ef8ec60f7fc0d4fb7f782aa2102b33b2c5e`) and `master` (`bbdbda646fdca3a73ee3cb1fdd4c80e791ea3acc`)
> **Programme roadmap:** [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../../../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md)
> **Compatibility policy:** [`release-compatibility-policy.md`](../../../reference/release-compatibility-policy.md)
> **Execution board:** [`EXECUTION-BOARD.md`](./EXECUTION-BOARD.md)

---

## 1. Release Purpose & Primary Consumer Outcome

TramAI `0.7.1` is the first incremental release in the `0.7.1`–`0.7.7` → `0.8.0` programme. It closes post-`0.7.0` release continuity gaps on `master` and—subject to explicit qualification (`R071-06`) and separate owner authorization (`R071-07`)—makes Policy as Code consumable by external JVM developers for declarative provider-input governance.

**Primary consumer outcome:**

> A developer can define, validate, install, and enforce declarative provider-input policies through qualified TramAI artifacts published to Maven Central.

---

## 2. Scope Boundaries

### 2.1 In Scope (Continuity & Qualification)

- **Roadmap and compatibility ratification (`R071-01`):** Establish the incremental `0.7.1`–`0.7.7` → `0.8.0` roadmap, pre-`1.0` additive compatibility policy, unambiguous `R071-*` task naming, and `0.7.1` execution board.
- **Platform/server publication continuity (`R071-02`):** Restore the supported `0.7.0` `tramai-platform` → `tramai-server` `api` dependency relationship, `tramai-server` preview publication, and BOM alignment on `master` (evaluating and reusing PR `#663` where appropriate).
- **Release documentation integrity (`R071-03`):** Verify `verifyReleaseDocumentationIntegrity` status, evaluate remaining applicability of PR `#675`, and resolve genuine broken or non-portable release references without rewriting historical verdicts or duplicating `R071-01` (or close with verified evidence if no remaining correction is required).
- **Mutation release authority reconciliation (`R071-04`):** Establish and reconcile the exact release mutation comparison against `config/quality/mutation-baseline.json` on `master` without carrying forward `v0.7.0`'s version-scoped acceptance ledger.
- **Signing, publication, and consumer continuity (`R071-05`):** Preserve `verifySovereignRuntimeSignedBundle`, consumer smoke verification, and publication contracts after `R071-02`, `R071-03`, and `R071-04` converge; evaluate additional signing hardening (`#651`/`#654`) separately from `0.7.0` regression correction; keep PR `#674` optional outside the mandatory feature-delivery path.
- **Policy as Code qualification (`R071-06`):** Audit the existing PAC-3 (`tramai-policy`) and PAC-4 (`tramai-policy-runtime`) implementation—specifically public API maturity, accidental Kotlin/JVM surface exposure, dependency isolation, evaluation determinism, canonical serialization, restrictive composition, provider-input enforcement, streaming/fallback/retry behavior, fail-closed semantics, and `ADR-022` amendment/successor requirements—producing an explicit technical **GO/NO-GO** qualification recommendation.

### 2.2 Gated Publication Scope (Requires `R071-06` Qualification & Explicit Owner Approval)

Publication of Policy-as-Code artifacts is **not** authorized by this document or by `R071-06` alone. Enrollment occurs only after `R071-06` passes **and** the repository owner explicitly grants PAC publication approval:

- **`tramai-policy`** — candidate for `preview` publication and BOM enrollment (`R071-07`).
- **`tramai-policy-runtime`** — candidate for `experimental` publication and BOM enrollment (`R071-07`), with explicit compatibility boundaries and documented limitations.
- **External-consumer reference experience (`R071-08`)** — reproducible standalone consumer example verified first against an isolated staging repository and subsequently against Maven Central (`R071-10`).

### 2.3 PAC NO-GO Governance Rule

A `NO-GO` qualification recommendation from `R071-06`—or withheld owner PAC publication approval—**blocks the currently approved `0.7.1` release scope**:

- `R071-07` and `R071-08` must **not** be silently skipped to reach `R071-09`.
- Any revised `0.7.1` scope—including pivoting to a continuity-only release—requires **explicit owner approval** before updating this scope and proceeding to `R071-09`.
- Unsuccessful PAC qualification must **never** be interpreted as permission to publish experimental artifacts.

### 2.4 Explicit Exclusions & Non-Goals

The following are explicitly **excluded** from `0.7.1`:

- **Studio 3.0 external publication:** `tramai-dashboard` remains an internal-only module excluded from Maven Central publication and `tramai-bom`.
- **Dynamic policy activation, hot-reload, or remote policy fetching.**
- **Multi-tenant policy selection or generalized policy engine expansion.**
- **Advanced PAC-5 expressions, parameterized obligations, policy simulation, or contract testing** (tracked for `0.7.2` and `0.7.3`).
- **Rule/digest-level PAC evidence redesign** (the temporary coarse refusal boundary accepted under PAC-4 integration decision `D04` in [PAC-4 Integration Plan §10](../../../design/POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md#d04--experimental-refusal-attribution)—distinct from runtime qualification test `D04`—remains documented until `0.7.2` policy explanations).
- **Deployment-scoped `WorkflowRunStore` idempotency (`#416`) and authenticated event-origin attribution (`#524`)** (tracked for `0.7.7`).
- **Reopening the closed CLEAN optimization campaign** (`CLEAN-02K` concluded STOP; PR `#674` remains optional).

---

## 3. Target External-Consumer Acceptance Demonstration

Once `R071-06` succeeds, owner PAC approval is granted, and `0.7.1` is published, an external developer—without needing the TramAI source repository—must be able to:

1. Import TramAI `0.7.1` artifacts through Maven Central (via `tramai-bom`).
2. Define a declarative provider-input policy using the Kotlin DSL or the supported canonical JSON representation.
3. Validate that policy against the fixed host schema before installation.
4. Bind and install the validated policy explicitly onto TramAI's provider-input governance path (`PolicyBackedProviderMinimizationPolicy`).
5. Demonstrate PII redaction before provider exposure without mutating canonical input.
6. Demonstrate a policy-denied request executing with **zero** provider transport calls.
7. Inspect the available governance evidence emitted by the existing authoritative runtime.
8. Execute the full demonstration deterministically in a standalone project outside the TramAI source checkout.

---

## 4. Compatibility & Architectural Invariants

- Existing `0.7.0` consumers must continue to compile and run without adopting `tramai-policy` or `tramai-policy-runtime`.
- `tramai-core`, `tramai-engine`, and `tramai-security` retain zero production dependencies on `tramai-policy` or `tramai-policy-runtime`.
- `tramai-policy` retains zero production dependencies on other TramAI runtime modules.
- Existing TramAI runtime governance (`ProviderInputRelease`, `ProviderInputProjector`, `ProviderInputTransportGate`, `PolicyEngine`) remains strictly authoritative; policy evaluation contributes restrictions only and fails closed.
- Historical `config/quality/api-migrations.yml` `LANDED` entries (`0.5.0`, `0.7.0`, etc.) remain unmodified; every new applicable `preview`/`experimental` API dump change requires a new exact hash-bound `ACTIVE` `0.7.1` entry.

---

## 5. Release Exit Criteria

`0.7.1` is ready for separate owner release authorization (`R071-10`) only when:

1. The full dependency chain on [`EXECUTION-BOARD.md`](./EXECUTION-BOARD.md) is satisfied: `R071-01` → (`R071-02`, `R071-03`, `R071-04`, `R071-06`) → `R071-05` and (with explicit owner PAC approval) `R071-07` → `R071-08` → `R071-09` (unless an explicit owner decision re-scopes the release after a PAC NO-GO).
2. `R071-06` has delivered a verified technical GO recommendation, any required `ADR-022` amendment/successor has been accepted, and the owner has explicitly authorized PAC publication prior to `R071-07`.
3. `R071-09` has passed all mandatory quality, architecture, API compatibility, mutation, publication, signing, documentation-integrity, and consumer smoke gates at the exact release candidate commit and produced an explicit release GO recommendation.
4. Known limitations (including `experimental` maturity of `tramai-policy-runtime`, PAC-4 integration decision `D04` refusal granularity, internal-only status of `tramai-dashboard`, and open `#416`/`#524` boundaries) are explicitly documented in `0.7.1` release notes.
5. Separate, explicit owner release approval is granted on the exact qualified commit prior to immutable tagging and Maven Central publication (`R071-10`).
