# TramAI Incremental Release, Versioning, and Compatibility Policy

> **Status:** Authoritative release and compatibility policy for the `0.7.x` → `0.8.0` programme
> **Current published release:** TramAI `0.7.0` (`v0.7.0`)
> **Active development line:** `0.7.1-SNAPSHOT` (governed by `gradle.properties`)
> **Related:** [`ROADMAP.md`](../../ROADMAP.md), [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [`releasing.md`](./releasing.md)

---

## 1. Purpose

This document defines TramAI's pre-`1.0` incremental release model, backward-compatibility guarantees, naming conventions, and release lifecycle for the `0.7.x` programme leading to `0.8.0`.

Earlier repository documentation described `0.7.x` as a maintenance-only line for bug and security fixes. That guidance is superseded by this policy for the `0.7.1`–`0.7.7` → `0.8.0` incremental release train. Historical release records remain preserved verbatim as historical evidence.

---

## 2. Pre-`1.0` Incremental Release Convention

During the `0.7.x` incremental programme (`0.7.1` through `0.7.7`) progressing toward `0.8.0`:

- **Additive functionality is permitted in `0.7.x` releases.** Each intermediate release delivers one coherent, independently demonstrable consumer outcome while keeping release increments small and reviewable.
- **Supported consumer contracts must remain backward compatible.** Existing `0.7.0` consumers must be able to upgrade across `0.7.x` without unexpected breakage on supported public surfaces.
- **Existing stability classifications remain authoritative.** Module and surface maturity is declared in [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml), [`docs/workflow-api-stability-boundary.md`](../workflow-api-stability-boundary.md), and [`docs/architecture/sovereign-api-stability-boundary.md`](../architecture/sovereign-api-stability-boundary.md).
- **Experimental and preview APIs must carry explicit maturity boundaries.** Both `preview` and `experimental` surfaces must clearly document supported capabilities, known limitations, and compatibility expectations.
- **Experimental classification is not a blanket exemption from compatibility review.** Changes to `experimental` or `preview` published surfaces still require explicit API review, binary-compatibility inspection (`api/*.api`), and migration accounting where applicable.
- **Breaking changes require an explicit migration and owner decision.** No breaking change to a supported published API may land silently; any approved transition must follow the API migration registry contract (`config/quality/api-migrations.yml`) without rewriting retained historical entries.
- **Published coordinates and supported dependency graphs must remain usable.** Maven coordinates, BOM alignment (`tramai-bom`), and supported transitive dependency relationships (such as `tramai-platform` exposing `tramai-server`) must stay valid for external consumers.
- **Durable and serialized contracts must be assessed explicitly.** Persistence schemas, checkpoint/resume formats, replay envelopes, audit/evidence records, and serialized policy representations must be evaluated for upgrade and historical-read compatibility before release.
- **Release tags and published artifacts are immutable.** Previous release tags (`v0.7.0`, and each subsequent `v0.7.x` / `v0.8.0`) remain immutable; no released Maven Central artifact version may ever be overwritten.

### Scope of `0.8.0`

TramAI `0.8.0` is the **integrated Governance DX & Intelligence milestone**—the culmination of qualification, cross-module integration, and verification across the capabilities delivered in `0.7.1`–`0.7.7`.

- `0.8.0` does **not** automatically promote every `experimental` or `preview` API to `stable`.
- `0.8.0` does **not** constitute a `1.0` long-term API stability commitment.

---

## 3. Stability Classifications & Compatibility Expectations

| Classification | Authority Source | `0.7.x` → `0.8.0` Compatibility Rule |
|---|---|---|
| **`stable`** | `module-catalog.yml` / `api/*.api` | Backward-compatible additive changes only; breaking changes forbidden without explicit major/minor migration authority and owner sign-off. |
| **`RC+ Stable`** | [`sovereign-api-stability-boundary.md`](../architecture/sovereign-api-stability-boundary.md) | Preserved across `0.7.x` → `0.8.0` unless an explicit P0 security/correctness migration is approved by the owner. |
| **`preview`** | `module-catalog.yml` / `api/*.api` | Additive evolution preferred; any breaking signature change requires an active `api-migrations.yml` entry, migration guidance, and owner decision. |
| **`experimental`** | `module-catalog.yml` / `@Experimental*` | Explicitly bounded scope; API shape may evolve between releases, but changes still undergo compatibility review and must not silently break unrelated consumers. |
| **`internal` / `internal_only`** | `module-catalog.yml` | Not published to Maven Central and excluded from `tramai-bom`; no external compatibility promise. |

---

## 4. Release Lifecycle

Every incremental release (`0.7.1` through `0.7.7`, and `0.8.0`) follows this lifecycle:

1. **Development snapshot** — `master` carries the active `-SNAPSHOT` version in `gradle.properties` (currently `0.7.1-SNAPSHOT`) and stays continuously releasable via short-lived PRs.
2. **Capability implementation** — Tasks execute from the version-specific execution board through focused, independently reviewable PRs with required tests and quality gates.
3. **Integrated qualification** — Mandatory verification gates (`verifyPr`, release maintainability/publication checks, consumer smoke tests, and capability-specific proofs) run against the candidate commit.
4. **Release candidate (where justified)** — Optional stabilization or RC verification when multi-module integration or risk warrants a dedicated checkpoint; stabilization branches are short-lived and explicitly bounded.
5. **Exact-commit release approval** — Repository owner approves release cut and publication against the exact verified commit SHA and explicit GO/NO-GO evidence.
6. **Signed publication** — Immutable version tag (`vX.Y.Z`) triggers signed Maven Central publication via `.github/workflows/publish.yml` (see [`releasing.md`](./releasing.md)).
7. **External consumer verification** — Published Maven Central artifacts and BOM resolution are independently verified outside the source checkout.
8. **Next development snapshot** — `master` advances to the next `-SNAPSHOT` version and records release notes/evidence.

Gradle's `gradle.properties` (`tramaiVersion` and `tramaiReleaseDate`) remains the single authoritative version source.

---

## 5. Historical Epic Identifiers vs. Release Versions

During the `0.7.0` programme, internal sub-epics were numbered `0.7.1` through `0.7.8` (documented under [`docs/roadmap/0.7.0/`](../roadmap/0.7.0/README.md) and `docs/roadmap/0.7.4/`–`0.7.8/`). All eight sub-epics were delivered inside the single published Maven release **`0.7.0` (`v0.7.0`)**.

To prevent any collision between historical `0.7.0` sub-epic identifiers and actual Maven/GitHub release versions:

- **Historical `0.7.1`–`0.7.8` sub-epic documents, IDs, and evidence remain unchanged** and continue to refer exclusively to the `0.7.0` release lineage.
- **New incremental release tasks use `R<major><minor><patch>-<nn>` identifiers:**
  - `R071-01`, `R071-02`, … for release `0.7.1`
  - `R072-01`, `R072-02`, … for release `0.7.2`
  - `R073-01`, `R073-02`, … for release `0.7.3`
  - `R074-01`, `R074-02`, … for release `0.7.4`
  - `R075-01`, `R075-02`, … for release `0.7.5`
  - `R076-01`, `R076-02`, … for release `0.7.6`
  - `R077-01`, `R077-02`, … for release `0.7.7`
  - `R080-01`, `R080-02`, … for release `0.8.0`
- **Version-specific release scopes and execution boards live under `docs/roadmap/releases/<version>/`** (for example, [`docs/roadmap/releases/0.7.1/`](../roadmap/releases/0.7.1/EXECUTION-BOARD.md)), created only when a release becomes active.

---

## 6. Campaign Discipline (CLEAN Closure)

The dedicated CLEAN optimization campaign is **closed**. `CLEAN-02K` concluded **STOP** for further compiler-warning optimization, and no `CLEAN-02L` workstream will be opened. Remaining technical debt is addressed only when required by a concrete release dependency, correctness/security defect, or demonstrated consumer need—never by reopening general optimization campaigns.

---

## 7. Documentation Authority Hierarchy

| Document Layer | Authoritative Role | Primary Location |
|---|---|---|
| **Root roadmap** | Top-level navigation and release sequence overview | [`ROADMAP.md`](../../ROADMAP.md) |
| **Long-term roadmap** | Cross-release product strategy (`0.7.0` → `0.11.0`) | [`docs/LONG-TERM-ROADMAP-0.7-0.11.md`](../LONG-TERM-ROADMAP-0.7-0.11.md) |
| **Programme roadmap** | `0.8.0` outcomes, `0.7.1`–`0.7.7` sequence, and conditional scope | [`docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md) |
| **Release scope** | Version-specific boundaries, acceptance demo, and exit criteria | `docs/roadmap/releases/<version>/RELEASE-SCOPE.md` |
| **Execution board** | Actionable `R*` tasks, dependencies, acceptance criteria, and status | `docs/roadmap/releases/<version>/EXECUTION-BOARD.md` |
| **Compatibility policy** | Pre-`1.0` versioning, compatibility rules, and release lifecycle | [`docs/reference/release-compatibility-policy.md`](./release-compatibility-policy.md) |
| **ADRs** | Accepted architectural decisions and implementation authority | [`docs/adr/README.md`](../adr/README.md) |
| **Release evidence** | Immutable historical qualification and release records | [`docs/releases/`](../releases/) |
