# TASK-0.7.0-RC5-RELEASE-CERTIFICATION — TramAI 0.7.0 Release Certification Record

- **Release:** TramAI `0.7.0` — Governed AI Control Plane
- **Integration Branch:** `release/0.7.0`
- **Master Promotion Base:** `0f19b01a46d1dddd65fbc14ca7bbc62408d21a2b`
- **Status:** `RC5 scope certification and master promotion complete` — PR `#400` merged on 2026-12-09; its head was `a0b097ec8858ce2f17a46dfa888a1274aca605bd`, merge commit `3a3cfc80ff5c52f05b088ab5c7e0b9e56b5931f3`. The exact PR run recorded all required release gates as successful. This certifies the RC5 source scope and integration; it does not by itself establish the later tag or publication. The current 0.7.0 release state is recorded in the [campaign closure update](../../releases/campaign-closure-2026-12-14.md).

As recorded in the 2026-12-15 campaign audit, the later release-cut PR `#633` was a separate candidate at `d00106758de4cfc3d661e84a869a4f5eaeca9063`. Its exact-head checks had passed, but the PR remained open and conflicted with its advanced `master` base; its signed bundle and external published-artifact consumer checks were not complete at that audit. See the [campaign closure record](../../releases/campaign-closure-2026-12-14.md) for that historical evidence and the current 0.7.0 release update.

---

## 1. Epic & Checkpoint Closure Summary

| Epic / Checkpoint | Final Status | Evidence / Closure Record |
| :--- | :--- | :--- |
| `0.7.1` — Control-plane authority | `✅ Complete` | `TASK-0.7.1i-INTEGRATION-CLOSURE.md`; `RC4` promotion reconciliation landed via PRs `#624`, `#629`, `#630` |
| `0.7.2` — Policy & trust zones | `✅ Complete` | `AUDIT-0.7.0-P0A-CLOSURE.md` (PR `#603`) |
| `0.7.3` — Authorized selection | `✅ Complete` | PR `#508` |
| `XR1` — External-runtime authority proof | `✅ Complete (Bounded)` | `CHECKPOINT-0.7-XR1-EXTERNAL-RUNTIME-AUTHORITY-PROOF.md` (PRs `#512`, `#621`; `DECLARED` provenance bounded; `#524` deferred to `0.8.0`) |
| `0.7.4` — Evidence & projection (`R1`) | `✅ Complete` | PR `#543` + `RC3` independent gate enrollment (PR `#622` / `5101a970`) + active GitHub Rulesets (`17116579`, `29133828`) |
| `0.7.5` — Timeline & reconstruction | `✅ Complete (Bounded)` | PRs `#552`, `#554`; `R1-action` (`model_attempt_observations` retention) disposed below |
| `0.7.6` — Auth & runtime control | `✅ Complete (Risks Accepted)` | `ACCEPTANCE-0.7.6-SECURITY-RISKS.md` (PR `#595`) |
| `0.7.7` — Suspended-run cancellation | `✅ Complete` | `AUDIT-0.7.7-ACCEPTANCE.md` (PRs `#596`, `#597`) |
| `0.7.8` — Dashboard 2.0 integration | `✅ Complete` | `AUDIT-0.7.8-CLOSURE.md` (PRs `#616`–`#619`) |

---

## 2. Formal Dispositions

### 2.1 `model_attempt_observations` Retention (`0.7.5h` / `otel-exception-privacy` `R1-action`)
- **Finding:** `model_attempt_observations` records attempt-level metadata without an automated in-library TTL/purge scheduler in `0.7.0`.
- **0.7.0 Disposition (Bounded Accepted Limitation):** Bounded to the `0.7.0` operational deployment boundary where operators govern storage retention/rotation at the PostgreSQL/filesystem persistence layer alongside `audit_outbox` / `audit_events`. Automated retention/TTL enforcement is targeted for `0.8.0`.

### 2.2 `#416` — `WorkflowRunStore` Idempotency Scope
- **Owner-Ratified Bound:** For `tramai-server`, `0.7.0` configures one `ServerGovernance` deployment identity and one default singleton `WorkflowRunStore` per Spring context. Cross-deployment store sharing is unsupported; deployment-scoped `IdempotencyKey` / `RunKey` (`WorkloadDeploymentIdentity`) is deferred to `0.8.0` under Issue `#416`.
- **Qualification Limit:** This does not establish one deployment per platform project. `TenantWorkflowRunStores` keys stores by `(teamId, projectId)`, `PlatformWorkflowService` accepts no deployment identity, and its isolation test proves separation between teams only. `WorkflowRunStore` itself keys idempotency by `(workflowName, idempotencyKey)` with no deployment dimension. Treat the platform behavior as project-scoped idempotency; do not claim deployment isolation within a project. Whether the owner intends each project to represent exactly one logical deployment remains unverified. Keep #416 open until that boundary is explicit or deployment-scoped keys are implemented; re-evaluate before supporting multiple deployments in one project or sharing stores across deployments.

### 2.3 `RC3` / `R1` — Repository Ruleset Boundary
- **Active Enforcement:** `Protect Master` (`17116579`) and `Protect Release 0.7.0` (`29133828`) both actively require 9 status checks including `independent-gate-enrollment (verifyIndependentCiGateEnrollment)` and `quality (governance-integration, verifyModuleMatrixDrift verifyModuleDocContract verifyNoPublishe...`.
- **Trusted-Owner Boundary:** `bypass_actors` (`RepositoryRole` id `5`) remains enabled as an explicit trusted-owner boundary. Required status check names alone do not protect against a malicious owner/contributor modifying both the workflow and verifier inside a single PR unless protected by repository code-owner/admin boundaries.

---

## 3. Open-Issue Disposition

- **Closed with Verification Evidence:** `#568` (PR `#625`), `#411` (PR `#626` + `WorkerShutdownCoordinatorTest`), `#509` & `#515` (PR `#627`), `#418` (`8/8` + `2/2`), `#421` (`2/2`).
- **Closed on promotion:** `#414` (consolidated `api-migrations.yml` in PR `#630`) and `#511` (separated tooling/runtime promotion in PRs `#624`, `#629`, `#630`) were closed after PR `#400` merged with the exact integration gates successful.
- **Open / Deferred:** `#416` (server boundary accepted; platform project-to-deployment boundary unverified; do not claim deployment isolation), `#571` (enum schema fix `f4a2cb1a` landed on `release/0.7.0`; external KTConf demo repo re-run unconfirmed), `#524` (`0.8.0` attestation), `#510` (future API registry), `#347` (compiler-warning hardening).

---

## 4. `G0–G9` Gate & Sovereign Runtime Release Closure Checklist

| Gate | Requirement | Status on `release/0.7.0` |
| :--- | :--- | :--- |
| `G0` | Feature freeze & clean `master` (`0f19b01a`) merge-base | `✅ Verified` (`9c776881`) |
| `G1` | `verifyChangePolicy` (`0` analyzer/runtime violations) | `✅ Verified` (`PR #630` + `PR #400`) |
| `G2` | `verifyMaintainabilityBaseline` + `verifyRuntimeNondeterminism` | `✅ Verified` (`114 findings, 0 unclassified, 0 stale`) |
| `G3` | `verify060Architecture` & consolidated `api-migrations.yml` | `✅ Verified` (12 direct `0.7.0` entries) |
| `G4` | `verifyMutationRatchet` (`M35`/`M45` promotion against `0f19b01a`) | `✅ Verified` (`admissions: 67`, `certificates: 1`) |
| `G5` | `verifyCiGateEnrollment` & `verifyIndependentCiGateEnrollment` | `✅ Verified` (`PR #622`, `17116579`, `29133828`) |
| `G6` | `spotlessCheck`, `verifyStaticAnalysis`, `verifyStaticSafetyGuards`, `verifyCompilerWarnings`, `verifyDependencyHygiene` | `✅ Verified` (`CI` green on `PR #630` / `PR #400`) |
| `G7` | `build-logic` matrix (`197` / `448` / `273`) & `contract-tests` | `✅ Verified` |
| `G8` | Full subproject test suite + `SovereignRuntimeReleaseCandidate` + `consumer-smoke` | `✅ Verified` (exact-head CI on `PR #400`) |
| `G9` | `zero-egress`, SBOM (`cyclonedx-sbom`), and release artifact prep | `✅ Verified` (exact-head CI on `PR #400`) |
