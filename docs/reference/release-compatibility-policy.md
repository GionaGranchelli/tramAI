# TramAI Incremental Release, Versioning, and Compatibility Policy

> **Status:** Authoritative release and compatibility policy for the `0.7.x` → `0.8.0` programme
> **Current published release:** TramAI `0.7.0` (`v0.7.0`)
> **Active development line:** `0.7.1-SNAPSHOT` (governed by `gradle.properties`)
> **Related:** [`ROADMAP.md`](../../ROADMAP.md), [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [`releasing.md`](./releasing.md)

---

## 1. Purpose

This document defines TramAI's pre-`1.0` incremental release model, automated API compatibility enforcement, module classification dimensions, naming conventions, and release lifecycle for the `0.7.x` programme leading to `0.8.0`.

Earlier repository documentation described `0.7.x` as a maintenance-only line for bug and security fixes. That guidance is superseded by this policy for the `0.7.1`–`0.7.7` → `0.8.0` incremental release train. Historical release records remain preserved verbatim as historical evidence.

---

## 2. Pre-`1.0` Incremental Release Convention

During the `0.7.x` incremental programme (`0.7.1` through `0.7.7`) progressing toward `0.8.0`:

- **Additive functionality is permitted in `0.7.x` releases.** Each intermediate release delivers one coherent, independently demonstrable consumer outcome while keeping release increments small and reviewable.
- **Supported consumer contracts must remain backward compatible.** Existing `0.7.0` consumers must be able to upgrade across `0.7.x` without unexpected breakage on supported public surfaces.
- **Automated verifier enforcement is binding.** Owner approval governs architectural, scope, and release decisions, but **owner approval cannot silently bypass existing `ApiCompatibilityVerifier` or module-catalogue enforcement**.
- **Experimental and preview APIs must carry explicit maturity boundaries.** Both `preview` and `experimental` surfaces must clearly document supported capabilities, known limitations, and compatibility expectations.
- **Experimental classification is not a blanket exemption from compatibility review.** Applicable `experimental` and `preview` API dump changes remain enforced by `ApiCompatibilityVerifier` and require explicit hash-bound migration entries and review.
- **Published coordinates and supported dependency graphs must remain usable.** Maven coordinates, BOM alignment (`tramai-bom`), and supported transitive dependency relationships (such as `tramai-platform` exposing `tramai-server`) must stay valid for external consumers.
- **Durable and serialized contracts must be assessed explicitly.** Persistence schemas, checkpoint/resume formats, replay envelopes, audit/evidence records, and serialized policy representations must be evaluated for upgrade and historical-read compatibility before release.
- **Release tags and published artifacts are immutable.** Previous release tags (`v0.7.0`, and each subsequent `v0.7.x` / `v0.8.0`) remain immutable; no released Maven Central artifact version may ever be overwritten.

### Scope of `0.8.0`

TramAI `0.8.0` is the **integrated Governance DX & Intelligence milestone**—the culmination of qualification, cross-module integration, and verification across the capabilities delivered in `0.7.1`–`0.7.7`.

- `0.8.0` does **not** automatically promote every `experimental` or `preview` API to `stable`.
- `0.8.0` does **not** constitute a `1.0` long-term API stability commitment.

---

## 3. Enforced API Compatibility & Migration Registry Authority

Public binary API compatibility is enforced by `ApiCompatibilityVerifier` (`build-logic/src/main/kotlin/dev/tramai/build/quality/ApiCompatibilityVerifier.kt`) against Binary Compatibility Validator dumps (`api/*.api`), the module catalogue (`config/quality/module-catalog.yml`), and the migration registry (`config/quality/api-migrations.yml`).

### 3.1 Enforced Contracts

1. **Contract-1 (Source ↔ Committed Dump):** Every module with a committed `api/<module>.api` dump must match generated `apiBuild` output byte-for-byte.
2. **Contract-2 (Base Dump ↔ Current Dump by `apiStability`):**
   - **`stable`:** Incompatible changes (removals or altered declarations) are **rejected** by the verifier. **Migration entries in `config/quality/api-migrations.yml` cannot authorize `stable` breakage.** Additive `stable` changes remain subject to Contract-1, `ApiDumpCompatibility` checks, and the stability-inversion leak scan (a stronger API may not newly expose types owned by a weaker TramAI module).
   - **`preview` and `experimental`:** **Every** applicable `base → current` API dump change—**including additive changes**—requires an exact hash-bound `ACTIVE` migration entry in `config/quality/api-migrations.yml`.
   - **`internal` and `excluded`:** No Contract-2 dump-compatibility gate applies.
3. **Stability-Inversion Leak Scan:** A stronger module's API dump must not newly reference types owned by a weaker TramAI module (`stable → preview`, `preview → experimental`, etc.). New inversions fail; pre-existing ones warn.
4. **Sovereign RC+ Stable Surface:** Store and runtime SPIs classified as **RC+ Stable** in [`docs/architecture/sovereign-api-stability-boundary.md`](../architecture/sovereign-api-stability-boundary.md) and [`docs/architecture/sovereign-api-stability-manifest.yml`](../architecture/sovereign-api-stability-manifest.yml) are additionally guarded by `verifySovereignRuntimeApiBoundary` and preserved across `0.7.x` → `0.8.0` unless an explicit P0 security/correctness migration is approved by the owner and reflected through the authoritative contracts.

### 3.2 API Migration Registry Lifecycle (`config/quality/api-migrations.yml`)

Every registry entry is valid in exactly two states; any orphan, stale, duplicate, hash-mismatched, wrong-version, cyclic, or ambiguously branched entry **fails** `verifyRegistryHygiene`:

- **`ACTIVE`:** Authorizes a live `base → current` transition for a `preview` or `experimental` module only when `module`, exact `fromSha256`, exact `toSha256`, and `targetVersion == releaseVersion` (derived from `gradle.properties`, e.g., `0.7.1` on `0.7.1-SNAPSHOT`) all match.
- **`LANDED` (Retained History):** An entry whose `toSha256` reaches the module's current base dump hash via an unambiguous acyclic sequence. `LANDED` entries **retain their original historical `targetVersion`** (`0.5.0`, `0.7.0`, etc.) and **authorize no new transition**. Existing `LANDED` entries must never be bulk-rewritten to a newer version.

---

## 4. Module Classification Dimensions & Publication Authority

[`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) (parsed by `ModuleCatalog` and `ModuleManifest`) governs six distinct, orthogonal dimensions. **API stability alone does not determine whether a module is published or enrolled in `tramai-bom`.**

| Dimension | Allowed Values | Authority & Effect |
|---|---|---|
| **Module maturity (`maturity`)** | `stable`, `preview`, `experimental`, `internal` | Communicates implementation readiness and adoption expectations. |
| **API stability (`apiStability`)** | `stable`, `preview`, `experimental`, `internal`, `excluded` | Governs `ApiCompatibilityVerifier` Contract-2 and stability-inversion enforcement; does **not** control Maven publication. |
| **Visibility (`visibility`)** | `public`, `internal`, `excluded` | Declares intended consumer visibility (`public` cannot pair with `publishability: internal`). |
| **Publishability (`publishability`)** | `published`, `internal`, `excluded` | Determines whether `TramaiPublishingPlugin` publishes the module as a Maven artifact (`published` requires a non-blank description and cannot pair with `apiStability: excluded`). |
| **Release inclusion (`releaseInclusion`)** | `included`, `internal_only`, `excluded` | Controls whether a module participates in the release deliverable set. |
| **BOM enrollment** *(derived)* | Enrolled / Excluded | Derived automatically by `ModuleManifest.bomModulePaths`: enrolled iff `path != ":tramai-bom"` **and** `publishability == published` **and** `releaseInclusion == included`. |

### Reference Verification Against Current `master` Catalogue (`bbdbda64`)

| Module | `maturity` | `apiStability` | `visibility` | `publishability` | `releaseInclusion` | BOM Enrolled | Notes |
|---|---|---|---|---|---|---|---|
| `:tramai-testing` | `internal` | `internal` | `public` | `published` | `included` | **Yes** | Demonstrates that `apiStability: internal` can still be `published` and BOM-enrolled. |
| `:tramai-policy` | `preview` | `preview` | `internal` | `internal` | `internal_only` | **No** | Demonstrates that `apiStability: preview` does **not** grant publication or BOM enrollment (gated on `R071-06`/`R071-07`). |
| `:tramai-policy-runtime` | `experimental` | `experimental` | `internal` | `internal` | `internal_only` | **No** | Internal-only PAC-4 adapter; excluded from publication and BOM pending `R071-06`/`R071-07`. |
| `:tramai-server` | `internal` | `internal` | `internal` | `internal` | `internal_only` | **No** | Current `master` state prior to `R071-02`; published as `preview` in `v0.7.0` (`#652`), reconciliation tracked in `R071-02` (`#663`). |
| `:tramai-platform` | `preview` | `preview` | `public` | `published` | `included` | **Yes** | Published `preview` module; depends on `:tramai-server` (`api` exposure restored in `R071-02`). |

---

## 5. Release Lifecycle

Every incremental release (`0.7.1` through `0.7.7`, and `0.8.0`) follows this lifecycle:

1. **Development snapshot** — `master` carries the active `-SNAPSHOT` version in `gradle.properties` (currently `0.7.1-SNAPSHOT`) and stays continuously releasable via short-lived PRs.
2. **Capability implementation** — Tasks execute from the version-specific execution board through focused, independently reviewable PRs with required tests and quality gates.
3. **Integrated qualification** — Mandatory verification gates (`verifyPr`, release maintainability/publication checks, consumer smoke tests, and capability-specific proofs) run against the candidate commit, producing a technical GO/NO-GO recommendation.
4. **Release candidate (where justified)** — Optional stabilization or RC verification when multi-module integration or risk warrants a dedicated checkpoint; stabilization branches are short-lived and explicitly bounded.
5. **Exact-commit release approval** — Repository owner explicitly approves release cut and publication against the exact verified commit SHA (distinct from the technical qualification recommendation).
6. **Signed publication** — Immutable version tag (`vX.Y.Z`) triggers signed Maven Central publication via `.github/workflows/publish.yml` (see [`releasing.md`](./releasing.md)).
7. **External consumer verification** — Published Maven Central artifacts and BOM resolution are independently verified outside the source checkout.
8. **Next development snapshot** — `master` advances to the next `-SNAPSHOT` version and records release notes/evidence.

Gradle's `gradle.properties` (`tramaiVersion` and `tramaiReleaseDate`) remains the single authoritative version source.

---

## 6. Historical Epic Identifiers vs. Release Versions

During the `0.7.0` programme, internal sub-epics were numbered `0.7.1` through `0.7.8` (documented under [`docs/roadmap/0.7.0/`](../roadmap/0.7.0/README.md) and `docs/roadmap/0.7.4/`–`0.7.8/`). All eight sub-epics were delivered inside the single published Maven release **`0.7.0` (`v0.7.0`)**.

To prevent any collision between historical `0.7.0` sub-epic identifiers and actual Maven/GitHub release versions:

- **Historical `0.7.1`–`0.7.8` sub-epic documents, IDs, and evidence remain unchanged** and continue to refer exclusively to the `0.7.0` release lineage.
- **New incremental release tasks use numbered `R<major><minor><patch>-<nn>` identifiers:**
  - `R071-01`, `R071-02`, … for release `0.7.1`
  - `R072-01`, `R072-02`, … for release `0.7.2`
  - `R073-01`, `R073-02`, … for release `0.7.3`
  - `R074-01`, `R074-02`, … for release `0.7.4`
  - `R075-01`, `R075-02`, … for release `0.7.5`
  - `R076-01`, `R076-02`, … for release `0.7.6`
  - `R077-01`, `R077-02`, … for release `0.7.7`
  - `R080-01`, `R080-02`, … for release `0.8.0` (numbered when the `0.8.0` board is opened)
- **Version-specific release scopes and execution boards live under `docs/roadmap/releases/<version>/`** (for example, [`docs/roadmap/releases/0.7.1/`](../roadmap/releases/0.7.1/EXECUTION-BOARD.md)), created only when a release becomes active.

---

## 7. Campaign Discipline (CLEAN Closure)

The dedicated CLEAN optimization campaign is **closed**. `CLEAN-02K` concluded **STOP** for further compiler-warning optimization, and no `CLEAN-02L` workstream will be opened. Remaining technical debt is addressed only when required by a concrete release dependency, correctness/security defect, or demonstrated consumer need—never by reopening general optimization campaigns.

---

## 8. Documentation Authority Hierarchy

| Document Layer | Authoritative Role | Primary Location |
|---|---|---|
| **Root roadmap** | Top-level navigation and release sequence overview | [`ROADMAP.md`](../../ROADMAP.md) |
| **Long-term roadmap** | Cross-release product strategy (`0.7.0` → `0.11.0`) | [`docs/LONG-TERM-ROADMAP-0.7-0.11.md`](../LONG-TERM-ROADMAP-0.7-0.11.md) |
| **Programme roadmap** | `0.8.0` outcomes, `0.7.1`–`0.7.7` sequence, and conditional scope | [`docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) |
| **Release scope** | Version-specific boundaries, acceptance demo, and exit criteria | `docs/roadmap/releases/<version>/RELEASE-SCOPE.md` |
| **Execution board** | Actionable `R*` tasks, dependencies, acceptance criteria, and status | `docs/roadmap/releases/<version>/EXECUTION-BOARD.md` |
| **Compatibility policy** | Pre-`1.0` versioning, API verifier rules, module dimensions, and release lifecycle | [`docs/reference/release-compatibility-policy.md`](./release-compatibility-policy.md) |
| **ADRs** | Accepted architectural decisions and implementation authority | [`docs/adr/README.md`](../adr/README.md) |
| **Release evidence** | Immutable historical qualification and release records | [`docs/releases/`](../releases/) |
