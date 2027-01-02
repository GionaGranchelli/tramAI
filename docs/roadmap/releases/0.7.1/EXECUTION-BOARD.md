# TramAI 0.7.1 — Execution Board

> **Release:** `0.7.1` — Release Continuity & Policy as Code Preview
> **Release scope:** [`RELEASE-SCOPE.md`](./RELEASE-SCOPE.md)
> **Programme roadmap:** [`ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`](../../../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md)
> **Compatibility policy:** [`release-compatibility-policy.md`](../../../reference/release-compatibility-policy.md)
> **Starting baseline:** `origin/master` @ `bbdbda646fdca3a73ee3cb1fdd4c80e791ea3acc` (`0.7.1-SNAPSHOT`); published `v0.7.0` @ `fe577ef8ec60f7fc0d4fb7f782aa2102b33b2c5e`

---

## 1. Task Overview

| Task ID | Title | Priority | Dependencies | Owner Gate | Status |
|---|---|---|---|---|---|
| **R071-01** | Roadmap and compatibility ratification | P0 | — | PR review/merge | 🟡 Active |
| **R071-02** | Platform/server publication continuity | P0 | R071-01 | PR review/merge | ⚪ Planned |
| **R071-03** | Release documentation integrity | P0 (if reproduced) | R071-01 | PR review/merge (or verified closure) | ⚪ Planned |
| **R071-04** | Mutation release authority reconciliation | P0 | R071-01 | PR review/merge | ⚪ Planned |
| **R071-05** | Signing, publication and consumer continuity | P0 | R071-02, R071-03, R071-04 | PR review/merge (if changes needed) | ⚪ Planned |
| **R071-06** | Policy as Code qualification | P0 | R071-01 | Produces GO/NO-GO recommendation only | ✅ Complete (`#703` -> `802ec678`) |
| **R071-07** | Policy artifact publication enrollment | P0 | R071-02, R071-06, **Explicit Owner PAC Approval** | **Mandatory Owner PAC Approval** | 🟡 In Progress (PAC approval + `ADR-023` accepted) |
| **R071-08** | External consumer reference experience | P0 | R071-07 | PR review/merge | ⚪ Planned |
| **R071-09** | Integrated release qualification | P0 | R071-05, R071-08 | Produces Release GO/NO-GO recommendation only | ⚪ Planned |
| **R071-10** | Publish and independently verify `0.7.1` | P0 | R071-09, **Explicit Owner Release Approval** | **Mandatory Owner Release Approval** | ⚪ Planned |

Status legend: `⚪ Planned` · `🟡 Active` · `🟣 Review` · `✅ Complete` · `⛔ Blocked`.

> **Optional / Non-blocking work:** PR `#674` (`ci(release): deduplicate local dry-run invocations`) remains **optional** outside the mandatory feature-delivery path unless concrete evidence establishes a release dependency and equivalence proof is complete.

---

## 2. Dependency Graph & Governance Gates

```mermaid
flowchart TD
    R071_01["R071-01: Roadmap & Compatibility Ratification"]
    R071_02["R071-02: Platform/Server Publication Continuity (#663)"]
    R071_03["R071-03: Release Documentation Integrity (#675)"]
    R071_04["R071-04: Mutation Release Authority Reconciliation"]
    R071_05["R071-05: Signing, Publication & Consumer Continuity"]
    R071_06["R071-06: Policy as Code Qualification (GO/NO-GO Rec)"]
    GATE_PAC{{"Owner Decision: Explicit PAC Publication Approval"}}
    R071_07["R071-07: Policy Artifact Publication & BOM Enrollment"]
    R071_08["R071-08: External Consumer Reference Experience"]
    R071_09["R071-09: Integrated Release Qualification (GO/NO-GO Rec)"]
    GATE_REL{{"Owner Decision: Explicit 0.7.1 Release Approval"}}
    R071_10["R071-10: Signed Publish & Maven Central Verification"]

    R071_01 --> R071_02
    R071_01 --> R071_03
    R071_01 --> R071_04
    R071_01 --> R071_06

    R071_02 --> R071_05
    R071_03 --> R071_05
    R071_04 --> R071_05

    R071_02 --> R071_07
    R071_06 --> GATE_PAC
    GATE_PAC --> R071_07
    R071_07 --> R071_08

    R071_05 --> R071_09
    R071_08 --> R071_09
    R071_09 --> GATE_REL
    GATE_REL --> R071_10
```

### Shared Governance & PAC NO-GO Rules

- **Qualification recommendation ≠ Owner approval:** `R071-06` (PAC qualification) and `R071-09` (release qualification) produce technical **GO/NO-GO** recommendations backed by exact-head evidence. Neither task grants authorization to publish artifacts or cut a release; explicit owner approval is always a separate gate.
- **PAC NO-GO behavior:** If `R071-06` concludes **NO-GO**, or if the owner withholds PAC publication approval:
  1. The currently approved `0.7.1` release scope is **blocked**.
  2. `R071-07` and `R071-08` must **not** be silently skipped.
  3. Any revised scope—including a continuity-only `0.7.1` release—requires **explicit owner approval** before re-scoping `RELEASE-SCOPE.md` and advancing to `R071-09`.
  4. Unsuccessful PAC qualification must **never** be interpreted as permission to publish experimental artifacts.
- **Shared verification baseline (all PR tasks):** Every code/build/docs PR targets `master` from a clean isolated worktree, runs `./gradlew verifyPr` with the canonical `-PchangeClass=<class>` and `-PchangePolicyBase=<base-sha>` under JDK 21 (with local `ORG_GRADLE_PROJECT_tramaiPublish*` / `TRAMAI_PUBLISH_*` shell vars unset so TestKit fixtures stay isolated), passes remote CI on the exact head, and stops before merge.
- **Shared parallel execution model:** After `R071-01` merges, **`R071-02`**, **`R071-03`**, **`R071-04`**, and **`R071-06`** may execute in parallel in separate worktrees. Once `R071-02`/`R071-03`/`R071-04` land and owner PAC approval is granted, **`R071-05`** and **`R071-07` → `R071-08`** can run in parallel before converging at **`R071-09`**.

---

## 3. Per-Task Planning Matrix (`R071-01` – `R071-10`)

| Task | Affected Modules & Principal Files | Required Verification | Compatibility Implications | Evidence for Closure | Risk & Rollback | Parallel Opportunities |
|---|---|---|---|---|---|---|
| **R071-01** | Root & `docs/`: `ROADMAP.md`, `README.md`, `docs/STATUS.md`, `docs/LONG-TERM-ROADMAP-0.7-0.11.md`, `docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md`, `docs/reference/release-compatibility-policy.md`, `docs/roadmap/releases/0.7.1/{RELEASE-SCOPE,EXECUTION-BOARD}.md` | `git diff --check`; relative link check; docs guards; `verifyReleaseDocumentationIntegrity` base-vs-head diff; `verifyPr -PchangeClass=documentation`; remote CI | None (docs-only; `gradle.properties`, API dumps, and `api-migrations.yml` unchanged) | Merged PR `#683`, exact-head green CI, 0 new docs-integrity failures | Low: stale cross-links; rollback via single PR revert | Foundational gate; unblocks `R071-02`, `R071-03`, `R071-04`, `R071-06` |
| **R071-02** | `:tramai-platform`, `:tramai-server`, `:tramai-bom`, `config/quality/{module-catalog,module-boundaries}.yml`, `docs/modules/tramai-{platform,server}.md`, `docs/reference/module-matrix.md` | `verifyPr -PchangeClass=public-api`; `verify060Architecture`; `verifySovereignRuntimePublication`; external consumer compile against `tramai-platform` + `tramai-server`; `:tramai-server:test` & `:tramai-mcp:test` | Restores `v0.7.0` (`#652`) `tramai-platform` → `tramai-server` `api` graph & BOM inclusion; preserves `#662` ownership protections; requires exact `api-migrations.yml` authority if any preview dump changes | Merged PR (reusing/re-verifying `#663`), consumer compilation proof, exact-head green CI | Medium: stale `#663` conflicts or catalogue/matrix drift; rollback via PR revert before tagging | Parallel with `R071-03`, `R071-04`, `R071-06` |
| **R071-03** | Historical docs failing `verifyReleaseDocumentationIntegrity` (currently `docs/historical/SOVEREIGN-AGENT-RUNTIME-ROADMAP.md`, `docs/releases/{campaign-closure-2026-12-14,sovereign-runtime-release-readiness}.md`, `docs/roadmap/0.7.0/*`, `docs/roadmap/0.7.4/*`) | `verifyReleaseDocumentationIntegrity`; `verifyPr -PchangeClass=documentation`; `git diff --check` | None (docs-only; historical verdicts preserved verbatim) | Passing `verifyReleaseDocumentationIntegrity` on `master` via merged PR (evaluating `#675`) OR recorded verification proving 0 remaining failures | Low: accidental alteration of historical qualification meaning; rollback via PR revert | Parallel with `R071-02`, `R071-04`, `R071-06` |
| **R071-04** | `config/quality/mutation-baseline.json` (read/reconciled only with evidence), `config/quality/mutation-*.yml`, mutation-targeted subprojects (`:tramai-core`, `:tramai-engine`, `:tramai-security`, `:tramai-orchestration`) if a real defect is found | Canonical `verify060MaintainabilityRelease` / `verifyReleaseMutation` on `master`; diagnostic classification (regression vs. drift vs. nondeterminism); `verifyPr` with appropriate `-PchangeClass` | None on consumer APIs; preserves `M01`/`M31`–`M34` mutation ratchets and historical classifications | Recorded canonical measurement output, root-cause classification report, green `verifyReleaseMutation` without `0.7.0`-only acceptance ledger | High: misclassifying a real regression as drift or blindly refreshing baseline; rollback via commit revert and re-measurement | Parallel with `R071-02`, `R071-03`, `R071-06` |
| **R071-05** | `.github/workflows/publish.yml`, `docs/reference/releasing.md`, `examples/{sovereign-runtime-consumer-smoke,kotlin-springboot-example,java-consumer-smoke,kotlin-consumer-smoke}` | `verifySovereignRuntimePublication`; `verifySovereignRuntimeSignedBundle`; local `publishToMavenLocal` + all consumer smoke suites; `publish.yml` `local-dry-run` review | Preserves `v0.7.0` publication, signing, and consumer-resolution contracts | Green local publication/signed-bundle/smoke logs; written disposition of `#651`/`#654` (hardening) and `#674` (optional) | Medium: workflow regressions breaking release upload; rollback via workflow PR revert before tagging | Parallel with `R071-07` → `R071-08` once `R071-02`–`04` land |
| **R071-06** | `:tramai-policy`, `:tramai-policy-runtime`, `:tramai-engine` (test scope), `docs/adr/adr-022-policy-as-code-constraint-library.md`, `docs/design/POLICY-AS-CODE-*.md` | `:tramai-policy:test`; `:tramai-policy-runtime:test`; `:tramai-policy:verifyTramaiPolicyDependencyIsolation`; `api/*.api` + bytecode (`javap`) exposure audit; sync/streaming/fallback/retry & fail-closed tests | Audits accidental Kotlin/JVM exposure before any publication freeze; makes **zero** publication changes | Published qualification report + explicit **GO/NO-GO** recommendation + draft `ADR-022` amendment/successor if needed | High: publishing immature/leaked Kotlin/JVM APIs; mitigated by blocking `R071-07` on audit + owner approval | Parallel with `R071-02`, `R071-03`, `R071-04` |
| **R071-07** | `config/quality/{module-catalog,module-boundaries,api-migrations}.yml`, `docs/adr/adr-022-policy-as-code-constraint-library.md` (or successor ADR), `docs/modules/tramai-policy*.md`, `docs/reference/module-matrix.md`, `:tramai-bom` (derived) | `verifyPr -PchangeClass=public-api`; `verify060Architecture`; `verifyModuleManifest`; `verifyModuleMatrixDrift`; `verifySovereignRuntimePublication`; `publishToMavenLocal` + POM/sources/javadoc checks | Enrolls `:tramai-policy` (`preview`) & `:tramai-policy-runtime` (`experimental`) in publication & BOM; existing published modules remain usable without PAC; `LANDED` `api-migrations.yml` entries untouched | Recorded owner PAC approval + accepted ADR + merged enrollment PR + verified POM/BOM metadata | Medium: unwanted transitive deps or accidental API freeze; rollback via PR revert prior to `0.7.1` tag | Parallel with `R071-05` after `R071-02`, `R071-06`, and owner PAC approval |
| **R071-08** | New standalone external consumer example/harness (no `project(":...")` deps), staging verification script/docs, `examples/README.md` (if linked) | Isolated staging-repo publication + standalone build & test (PII redaction, zero-transport denial, evidence inspection); `verifyPr` | Proves external consumer compatibility with `tramai-bom` + published PAC artifacts | Reproducible standalone example + green CI-suitable test log against isolated staging repo | Low: example depending on monorepo internals; rollback/fix isolated to example | Feeds `R071-09` (runs after `R071-07`, parallel with `R071-05`) |
| **R071-09** | `CHANGELOG.md`, `docs/releases/0.7.1-release-notes.md`, `docs/releases/0.7.1-release-readiness.md`, `README.md`, `docs/STATUS.md` (release-cut prep) | Full `verifyPr`; `verify060MaintainabilityRelease`; `verify060Architecture`; `verifySovereignRuntimeClosure`; `verifySovereignRuntimePublication`; `verifySovereignRuntimeSignedBundle`; `verifyReleaseDocumentationIntegrity`; all consumer smoke suites | Certifies backward compatibility with `0.7.0` consumers and complete `api/*.api` + `api-migrations.yml` authority | Exact candidate commit SHA, complete gate transcripts, release notes with explicit limitations, explicit Release **GO/NO-GO** recommendation | High: incomplete qualification before immutable tag; rollback = hold tag and remediate on `master` | Sequential convergence gate (`R071-05` + `R071-08`) |
| **R071-10** | `gradle.properties` (`0.7.1` → `0.7.2-SNAPSHOT`), release commit/tag `v0.7.1`, GitHub Release `v0.7.1` | Signed `publish.yml` tag run; Maven Central HTTP 200 & `.asc` verification; live Maven Central execution of `R071-08` & consumer smoke tests | Immutable `v0.7.1` release tag & Central artifacts (never overwritten) | Owner release approval, passing `publish.yml` run URL, Central HTTP 200 & signature proof, external consumer pass log, `0.7.2-SNAPSHOT` bump commit | High: Maven Central artifacts are immutable; rollback = yank impossible, fix forward in `0.7.2` | Sequential terminal gate |

---

## 4. Detailed Task Scope, Exclusions & Acceptance Criteria

### R071-01 — Roadmap and compatibility ratification
- **Objective & Outcome:** Ratify the incremental `0.7.1`–`0.7.7` → `0.8.0` roadmap, pre-`1.0` additive compatibility policy aligned with `ApiCompatibilityVerifier`, six-dimension module classification model, unambiguous `R*` naming, and this execution board.
- **Scope / Exclusions:** Documentation-only PR targeting `master`. Excludes runtime code, `gradle.properties`, `api-migrations.yml`, `module-catalog.yml`, historical release record rewrites, and PAC publication authorization.
- **Dependencies:** None. **Owner Decision:** PR review and merge approval.
- **Acceptance Criteria:** Incremental roadmap, compatibility policy, `0.7.1` release scope, and execution board established; historical `0.7.1`–`0.7.8` sub-epics disambiguated; active docs reconciled; `verifyPr -PchangeClass=documentation` and exact-head remote CI pass with 0 new `verifyReleaseDocumentationIntegrity` failures.

### R071-02 — Platform/server publication continuity
- **Objective & Outcome:** Restore supported `0.7.0` (`#652`) platform/server publication semantics on `master` so external `tramai-platform` consumers resolve `tramai-server` cleanly from `tramai-bom` and Maven Central.
- **Scope / Exclusions:** Evaluate and reuse open PR `#663` where appropriate; do **not** assume `#663` remains merge-ready without re-verification against current `master`. Excludes changing `tramai-server` runtime authentication perimeter or implementing `#416`.
- **Dependencies:** `R071-01`. **Owner Decision:** PR review and merge approval.
- **Acceptance Criteria:** `tramai-server` publication (`published`) and maturity (`preview`) reconciled; `tramai-platform` exposes `api(project(":tramai-server"))`; `tramai-bom` and `module-catalog.yml` consistent; `module-boundaries.yml` preserves generic published-to-internal rules; external consumer compiles against the dependency graph; `#662` `WorkflowRunStore` ownership protections preserved.

### R071-03 — Release documentation integrity
- **Objective & Outcome:** Bring `verifyReleaseDocumentationIntegrity` to green on `master` (or confirm it already passes with verified evidence).
- **Scope / Exclusions:** Reproduce remaining broken relative links and hardcoded local user paths on current `master`; evaluate remaining applicability of open PR `#675`; avoid duplicating `ROADMAP.md` fixes already landed in `R071-01`. Excludes rewriting historical qualification verdicts or expanding into general doc rewrites.
- **Dependencies:** `R071-01`. **Owner Decision:** PR review/merge (or closure acceptance if verified unnecessary).
- **Acceptance Criteria:** All genuine broken/non-portable release references resolved with historical evidence preserved, OR closed as unnecessary with verified passing `verifyReleaseDocumentationIntegrity` output.

### R071-04 — Mutation release authority reconciliation
- **Objective & Outcome:** Establish and reconcile the exact release mutation comparison on the `0.7.1-SNAPSHOT` development line against the authoritative mutation baseline **`config/quality/mutation-baseline.json`**.
- **Scope / Exclusions:** Run canonical release mutation verification and classify every failing diagnostic. Excludes carrying forward `v0.7.0`'s version-scoped acceptance ledger (`#658`/`#659`), weakening `M01`/`M31`–`M34` ratchets, or blindly refreshing `config/quality/mutation-baseline.json` merely to obtain a green build.
- **Dependencies:** `R071-01`. **Owner Decision:** Review of root-cause diagnosis and any baseline/classification PR.
- **Acceptance Criteria:** Exact failing diagnostics identified; genuine regressions, baseline drift, population changes, classification changes, and PIT nondeterminism distinguished; release blockers resolved via the smallest evidence-backed fix; historical mutation evidence and classifications preserved.

### R071-05 — Signing, publication and consumer continuity
- **Objective & Outcome:** Verify `0.7.1` release mechanics preserve all supported `0.7.0` signing, publication, and consumer-resolution guarantees once `R071-02`, `R071-03`, and `R071-04` are reconciled.
- **Scope / Exclusions:** Preserve `verifySovereignRuntimeSignedBundle`, consumer smoke suites, and `publish.yml` contracts; evaluate `#651`/`#654` (`verify-published-signatures.py`) separately as additional signing hardening (not as a `0.7.0` regression); keep PR `#674` optional unless evidence shows a concrete release dependency. Excludes weakening release gates, key rotation (`0.9.0`), or speculative CI rewrites.
- **Dependencies:** `R071-02`, `R071-03`, `R071-04`. **Owner Decision:** Disposition of optional hardening (`#651`/`#654`) and `#674`.
- **Acceptance Criteria:** `verifySovereignRuntimeSignedBundle`, `verifySovereignRuntimePublication`, and consumer smoke suites pass; `publish.yml` has no stale `0.7.0`-only baseline overrides; hardening/optional PR dispositions recorded.

### R071-06 — Policy as Code qualification
- **Objective & Outcome:** Qualify the existing PAC-3 (`tramai-policy`) and PAC-4 (`tramai-policy-runtime`) implementation for potential external consumption and deliver an explicit technical **GO/NO-GO** publication recommendation.
- **Scope / Exclusions:** Audit public API maturity, accidental Kotlin/JVM exposure, dependency isolation, evaluation determinism, canonical serialization/digests, restrictive composition, provider-input enforcement across sync/streaming/fallback/retry, fail-closed semantics, compatibility boundaries, and `ADR-022` amendment/successor need. **Does not authorize publication**, enroll modules in BOM, or implement PAC-5 features.
- **Dependencies:** `R071-01`. **Owner Decision:** None inside `R071-06` (output feeds the separate Owner PAC Approval gate before `R071-07`).
- **Acceptance Criteria:** Public API & bytecode exposure review complete; dependency isolation verified; determinism, canonical round-trip, restrictive composition, sync/streaming/fallback/retry enforcement, and fail-closed invariants verified; supported vs. unsupported capabilities and experimental commitments documented (including PAC-4 integration decision `D04` in [PAC-4 Integration Plan §10](../../../design/POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md#d04--experimental-refusal-attribution), distinct from runtime test `D04`); `ADR-022` amendment/successor requirement determined; explicit **GO/NO-GO** recommendation published.

### R071-07 — Policy artifact publication enrollment
- **Objective & Outcome:** Enroll `tramai-policy` (`preview`) and `tramai-policy-runtime` (`experimental`) in Maven publication and `tramai-bom` following successful `R071-06` qualification and explicit owner PAC approval.
- **Scope / Exclusions:** Record accepted `ADR-022` amendment/successor and owner approval; update `module-catalog.yml`, `module-boundaries.yml`, module docs, generated `module-matrix.md`, and any required `ACTIVE` `0.7.1` `api-migrations.yml` entries. Excludes publishing `tramai-dashboard`, adding production dependencies from core/engine/security to policy modules, or altering historical `LANDED` migration entries.
- **Dependencies:** `R071-02`, `R071-06`, **Explicit Owner PAC Approval**. **Owner Decision:** Mandatory explicit PAC publication approval + ADR acceptance prior to start/merge.
- **Acceptance Criteria:** Approved architecture & publication decision recorded; both modules enrolled at approved maturity/publishability/releaseInclusion; BOM and publication metadata verified; API/compatibility evidence complete; existing published modules remain usable without PAC adoption.

### R071-08 — External consumer reference experience
- **Objective & Outcome:** Deliver a reproducible standalone external-consumer example exercising qualified `0.7.1` PAC artifacts from an isolated local staging repository prior to Maven Central publication.
- **Scope / Exclusions:** Standalone project (zero `project(":...")` or TramAI source-checkout dependencies) proving BOM import, declarative policy authoring, explicit validation and installation, PII redaction before provider exposure, zero-transport denial, and governance evidence inspection. Excludes live network/provider credentials, dynamic policy loading, or production deployment packaging.
- **Dependencies:** `R071-07`. **Owner Decision:** PR review and merge approval.
- **Acceptance Criteria:** All 8 steps of the [`RELEASE-SCOPE.md` §3](./RELEASE-SCOPE.md#3-target-external-consumer-acceptance-demonstration) demonstration pass deterministically against an isolated staging repo; limitations (PAC-4 integration decision `D04` refusal granularity and `experimental` maturity of `tramai-policy-runtime`) explicitly documented; CI-suitable tests included; verification repeated against live Maven Central in `R071-10`.

### R071-09 — Integrated release qualification
- **Objective & Outcome:** Certify the exact `0.7.1` release candidate commit across all mandatory gates and produce an explicit technical Release **GO/NO-GO** recommendation.
- **Scope / Exclusions:** Run all mandatory quality, architecture, compatibility, mutation, documentation-integrity, publication, signing, and consumer smoke gates; prepare `0.7.1` release notes, readiness record, and `CHANGELOG.md`. **Does not tag or publish `0.7.1`.**
- **Dependencies:** `R071-05`, `R071-08` (or explicit owner re-scope decision after a PAC NO-GO). **Owner Decision:** Output feeds the separate Owner Release Approval gate before `R071-10`.
- **Acceptance Criteria:** All mandatory gates pass on the exact candidate SHA; `0.7.0` consumer compatibility verified; publication/BOM/POM metadata and API migration authority complete; release docs, known limitations, and residual risks complete; signed-bundle evidence verified; explicit Release **GO/NO-GO** recommendation submitted.

### R071-10 — Publish and independently verify `0.7.1`
- **Objective & Outcome:** Cut the immutable `v0.7.1` release, publish signed artifacts to Maven Central, independently verify external consumption against Maven Central, and advance `master` to `0.7.2-SNAPSHOT`.
- **Scope / Exclusions:** Requires separate explicit owner release authorization on the exact `R071-09` commit. Excludes pulling unverified commits or beginning `0.7.2` feature implementation.
- **Dependencies:** `R071-09`, **Explicit Owner Release Approval**. **Owner Decision:** Mandatory explicit release authorization for immutable tagging and Central Portal publication.
- **Acceptance Criteria:** Immutable `v0.7.1` tag cut with `tramaiVersion=0.7.1`; signed Maven Central upload and release succeed via `publish.yml`; published POMs, JARs, signatures, and `tramai-bom` verified independently (HTTP 200); external consumer verification (including `R071-08` scenario) passes against live Maven Central; GitHub Release `v0.7.1` published with accurate boundaries/limitations; `master` advanced to `0.7.2-SNAPSHOT`.

---

## 5. Outstanding Issue Disposition

Open repository issues evaluated against `0.7.1` scope (preserved at their actual dependency and priority classifications; backlog issues are **not** promoted into `0.7.1` blockers without concrete evidence):

| Issue | Summary | Priority / Class | Disposition | Rationale |
|---|---|---|---|---|
| **#416** | `WorkflowRunStore` idempotency is not deployment-scoped | Deferred `0.7.7` | **Not a `0.7.1` blocker** | Explicitly bounded in `v0.7.0` release notes (`#662` enforces single-deployment ownership on `master`); resolution or bounded disposition scheduled for `0.7.7`. |
| **#524** | Verified event-origin attribution for enforcement-boundary provenance (security) | Deferred `0.7.7` | **Not a `0.7.1` blocker** | Explicitly bounded (`DECLARED` provenance for XR1) in `v0.7.0` release notes; scheduled for `0.7.7` cross-runtime assurance. |
| **#510** | Integration-aware registry authority for cross-line integration merges | Build-logic backlog | **Backlog (`0.7.2+`)** | Applies only to long-lived cross-line integration merges; short-lived PRs targeting `master` do not require it for `0.7.1`. |
| **#635** | `GlobalStateInventory` flags instance-scoped collections as global mutable state | Build-logic backlog | **Backlog (`0.7.2+`)** | Pre-existing static-scanner false positive; promote into `0.7.1` only if a concrete `0.7.1` task hits a blocking false positive. |
| **#571** | Investigate Enuma failure observed during KTConf demo (reproduction needed) | Triage / reproduction | **Backlog (triage)** | Unreproduced external demo observation with no verified TramAI defect; does not block `0.7.1` continuity or PAC qualification. |
| **#347** | Harden parallel compiler-warning collection (`FileCollection` snapshot) | P3 maintenance backlog | **Backlog (`0.7.2+`)** | Low-urgency `build-logic` hardening; CLEAN campaign is closed (`CLEAN-02K` STOP) and no `0.7.1` release dependency exists. |
