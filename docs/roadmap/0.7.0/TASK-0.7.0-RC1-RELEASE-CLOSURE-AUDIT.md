# TASK-0.7.0-RC1 — Release Closure Audit

**Target integration branch:** `release/0.7.0`  
**Audited head:** `fbfc55dfedad5476a56284b839a78969f4d59ddc` (PR #619 merged)  
**Umbrella promotion PR:** [#400](https://github.com/GionaGranchelli/tramAI/pull/400) (`release/0.7.0` → `master`)  
**Authoritative release cut:** [`docs/ROADMAP-0.7.0-RELEASE-CUT.md`](../../ROADMAP-0.7.0-RELEASE-CUT.md)

---

## 1. Executive Verdict

- **Epic implementation:** **8/8 epics** (`0.7.1`–`0.7.8`) + `P0-A` (`P0-A1`–`P0-A4`) are implemented and merged onto `release/0.7.0` (`fbfc55df`). Feature development for `0.7.0` is complete; no Wave E exists.
- **Release promotion (`release/0.7.0` → `master`):** **NO-GO** until `RC2`–`RC5` close the remaining formal obligations and promotion-gate blockers:
  1. **`RC2` (`XR1` disposition):** **✅ Closed (Bounded)** in PR [#621](https://github.com/GionaGranchelli/tramAI/pull/621) (`48c5320e`, head `8f3f32de`): post-approval continuation proof (A1–A10) landed; `DECLARED` provenance (Criterion 7, Issue `#524`) and bounded `RuntimeEvidenceRecord` export limitation remain explicitly accepted for `0.7.0`.
  2. **`RC3` (`0.7.4` residual risk `R1` — CI enrollment):** `TASK-0.7.4h3-GOVERNANCE-EVIDENCE-INTEGRATION-CLOSURE.md` leaves `R1` open because `verifyCiGateEnrollment` cannot independently detect its own removal from `.github/workflows/ci.yml`. *(Distinct from the `0.7.5h` / `otel-exception-privacy` `model_attempt_observations` retention obligation.)*
  3. **`RC4` (Promotion authority reconciliation on PR #400):**
     - **Architecture Authority (`verify060Architecture`):** 10 modules have chained `0.7.x` entries in `config/quality/api-migrations.yml` instead of consolidated `master → release/0.7.0` exact hash-bound entries.
     - **Maintainability Baseline (`B1`):** `build-logic (release-sovereign)` passed all **197** tests, failing only on the stale pin (`expected 179, discovered 197`).
     - **Maintainability Baseline (`B2`):** `verifyChangePolicy` against `master` fails on `analyzer-runtime-separation` (cumulative `0.7.x` delta mixes `build-logic` analyzer changes with runtime production modules).
     - **Mutation Ratchet (`M45`):** `M45` certificate `authority-base` SHA mismatch failed on the preceding release head; current-head `verifyMutationRatchet` disposition remains pending (passing `Mutation Authority Integration` does not establish `verifyMutationRatchet`).
     - **Note on `B3`:** `build-logic (quality-static-safety)` **passed** in CI on `fbfc55df` (`46s`), retiring `B3` as a local daemon-contention artifact.
  4. **`RC5` (Exact-head certification & `0.7.8` closure):** Produce the formal `0.7.8` closure record alongside exact-head `G0`–`G9` certification.

---

## 2. Epic-by-Epic Closure Matrix (`fbfc55df`)

| Epic | Implementation | Formal Closure Status | Source Evidence & Remaining Obligations |
|---|---|---|---|
| **0.7.1** — Control-plane authority | ✅ Delivered | 🟡 Promotion gates (`0.7.1i`) | `0.7.1a–h`, `0.7.1g1*`, `0.7.1g1P2` merged (PR #440, #481). `TASK-0.7.1i-INTEGRATION-CLOSURE.md` promotion-time gates (`B1`, `B2`, API hash binding) open on PR #400. |
| **0.7.2** — Policy & trust zones | ✅ Delivered | ✅ Complete | `0.7.2b–e` + `P0-A1..A4` (PRs #599–#602) merged; closed in `AUDIT-0.7.0-P0A-CLOSURE.md` (PR #603). |
| **0.7.3** — Authorized selection | ✅ Delivered | ✅ Complete (with `XR1` open) | `0.7.3a–h` merged (PR #508). `XR1` Phase 1 merged (PR #512); post-approval continuation deferred (`RC2`). |
| **0.7.4** — Evidence & projection | ✅ Delivered | 🟡 Conditional (`R1` open) | `0.7.4a–h3` merged (PR #543). Residual risk `R1` (`verifyCiGateEnrollment` self-removal not independently detected) requires `RC3` before promotion. |
| **0.7.5** — Timeline & reconstruction | ✅ Delivered | ✅ Closed (bounded) | `0.7.5a–h` merged (PR #552, blocker PR #554). 5 MET / 3 PARTIAL / 0 NOT MET; `model_attempt_observations` retention tracked as `R1-action` for promotion review. |
| **0.7.6** — Auth & runtime control | ✅ Delivered | ✅ Risks accepted | `0.7.6a–i` merged; `ACCEPTANCE-0.7.6-SECURITY-RISKS.md` ratified (PR #595). `F3`, `F5` → `0.8.0`; `L4` → `1.0`; Issue `#524` (Slice 2 attestation) deferred. |
| **0.7.7** — Suspended-run cancellation | ✅ Delivered | ✅ Complete | `D7-A..F` + `0.7.7m` merged (PR #596); `AUDIT-0.7.7-ACCEPTANCE.md` merged (PR #597). |
| **0.7.8** — Dashboard 2.0 integration | ✅ Delivered | 🟡 Certification pending | `0.7.8a–h` + hardening merged (PRs #604, #605, #608–#619). Missing formal `0.7.8` closure record assigned to **`RC5`**; `README.md` board synced. |
| **XR1** — Spring AI authority proof | ✅ Delivered (Bounded) | ✅ Complete (Bounded — PR #621 `48c5320e`) | `examples/spring-ai-authority-boundary/` proves all 8 criteria within the bounded `DECLARED` provenance profile (post-approval continuation + `toolCallIdDigest` audit linkage landed in PR #621 `48c5320e`; Issue `#524` attestation deferred to `0.8.0`). |

### 2.1 XR1 Criterion-by-Criterion Status (`CHECKPOINT-0.7-XR1-EXTERNAL-RUNTIME-AUTHORITY-PROOF.md`)

| # | Criterion | Status | Evidence / Gap |
|---|---|---|---|
| 1 | **ALLOW** | ✅ Proven | `GovernedToolCallback` records `ALLOW` before delegating (`GovernanceBoundaryTest`, `FrameworkDispatchTest`). |
| 2 | **DENY** | ✅ Proven | Returns structured `BoundaryRefusal` without execution (`GovernanceBoundaryTest`, `FrameworkDispatchTest`, `AdversarialDiscriminatorTest`). |
| 3 | **REQUIRE_APPROVAL** | ✅ Proven (Bounded) | Pre-approval refusal (`REFUSED_REQUIRE_APPROVAL`) + post-approval continuation (`SUSPENDED_REQUIRE_APPROVAL` → `continueAfterApproval`, A1–A10) proven in PR #621 (`48c5320e`). |
| 4 | **Identity continuity** | ✅ Proven | `GovernedRunIdentity` + `correlationId` + `policyVersion` carried via `identity.*` attributes (`0.7.4b1`) and `toolCallIdDigest` audit linkage. |
| 5 | **Failure semantics** | ✅ Proven | Governance/approval/audit unavailability fails closed (`REFUSED_GOVERNANCE_UNAVAILABLE`, `APPROVAL_UNCERTAIN_OUTCOME` post-effect). |
| 6 | **No second policy model** | ✅ Proven | All decisions delegate to `PolicyEngine.evaluate(PolicyContext)` + existing `ApprovalGateCoordinator` / `ApprovalContinuationStore`. |
| 7 | **Evidence provenance** | 🟡 Qualified (`DECLARED`) | Emits `boundary.id = "spring-ai-tool-callback"`, capped at `DECLARED` / `declared` under `0.7.6g1` (Issue `#524` deferred to `0.8.0`). |
| 8 | **No projection bypass** | ✅ Proven | Writes no read-model, control-plane, or UI state; emits `AuditEngine` evidence only. |

---

## 3. Live PR #400 Gate Findings (`fbfc55df` → `master`)

### 3.1 `Architecture Authority / api-architecture (verify060Architecture)` — FAILED (`2m56s`)
10 modules on `release/0.7.0` have chained intermediate entries in `config/quality/api-migrations.yml` instead of exact `fromSha256(master) → toSha256(release/0.7.0)` entries:

| Module | `master` (`fromSha256`) | `release/0.7.0` (`toSha256`) |
|---|---|---|
| `:tramai-control-plane` | `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855` | `1f332b40559d6b555f4875e972c727af6c8884ae388012af0bdeaf571719c7d9` |
| `:tramai-engine` | `2be18464bc69a5c9c0b387d7a88cf6701066f5f4bf31c4e93ec8d9a82aa45dfc` | `8b47c0e299253bd9395094ddd868b8a0fe77432a53aff68d0729e604b303ee8c` |
| `:tramai-orchestration` | `64c1ff59baae3a49faa0f1d1c8a617ab7cc7773413c302203b230e1ac2c8a733` | `75ce808e6b5a3918fed293d0236111c65ed4245dc9ba0cc7d04b7a0b1305429b` |
| `:tramai-persistence-file` | `2c116948a04c020d41bb3e8af5339b542f1398f8ddfc706b5b0ecfde0f6e583d` | `577e7cec3d33e1e2f1d6ffd8d3fafa43341b2bc73ae6e8f6ef51f1c382a3034c` |
| `:tramai-persistence-jdbc` | `ced39e6c362b4d0fe3d49dac8d83957569cd203ca4fdb3526c6c5a65103b4af1` | `cbe4baf35c332ea81aa5a58517960ea4e85bc7f6abf6cbaf443cb7878acb3578` |
| `:tramai-security` | `3c8c378d46640e2ee840bb6690d9a2686a0d536ba024c723a72d5b604d479ecc` | `b1eda2a55ef16789a1e749b8e28ac4903e9d36c69bb9e60107d7083347ed8c57` |
| `:tramai-spring-boot-starter-sovereign-ops` | `7100484d4ea3e5a5e84b19abce1b1046de4aceab5c01722186f9450d2d24e416` | `b44568df64edf625669a3131dd7011dd4fc632e4b1ae7f991e2c08173ee31af4` |
| `:tramai-spring-boot-starter-sovereign-ops-rest` | `557d7bc526deabc861690bd3ddd925985e436de59c4326e0f11107d14006c712` | `a6d2151b1c52b3c9cd7ed52c795a84740dc7a65b0c2ee0268e1151f591f57c36` |
| `:tramai-spring-boot-starter-sovereign-persistence-file` | `e992d59be9f21e441843cfda66ec9037b8a9c7b324c814afe378e0017c18273c` | `1e5a58969350182d840a03cdf09e289ebb3d4fbb0ff08885c02613e690db682e` |
| `:tramai-spring-boot-starter-sovereign-persistence-jdbc` | `c12710086064ec051631dfef7fdadf268daf9ae1f43aedb1f7e00d90ed2d1da7` | `f491e11855bf5c43e1b70a93d56f0e1d3aa072dd2841d57041e9d1ea2e5bea92` |

### 3.2 `Maintainability Baseline` — 2 Failing Jobs
- `build-logic (release-sovereign)`: all **197** tests passed; failed only on stale pin (`expected 179, discovered 197`).
- `Verify Maintainability Baseline`: failed on `verifyChangePolicy` (`analyzer-runtime-separation` against `master`).
- All other `Maintainability Baseline` lanes (`quality-formatting`, `quality-compiler-deps`, `policy-maintainability`, `quality-static-analysis`, `quality-static-safety`, `scanners-coverage`) **passed**.

### 3.3 `Mutation Authority` & `Sovereign Runtime Release Candidate`
- `Mutation authority transport` — **PASSED** (`1m41s`) *(does not prove `verifyMutationRatchet`)*.
- `Mutation Ratchet (M45)` — **PENDING** (`authority-base` SHA mismatch failed on preceding release head; current-head disposition tracked in `RC4`).
- `Sovereign Runtime Release Candidate / validate` — **PASSED** (`3m7s`).

---

## 4. Recommended Closure Sequence (`RC2`–`RC6`)

1. **`RC2` — `XR1` Continuation Proof (Option A):**
   - Implement narrow post-approval continuation proof inside `examples/spring-ai-authority-boundary/` (no `tramai-*` public API changes, no duplicate authority, `DECLARED` provenance kept explicit).
2. **`RC3` — Independent CI Gate Enrollment (`0.7.4` `R1` Closure):**
   - Implement an independently controlled/executed check proving `verifyCiGateEnrollment` and required governance gates cannot be silently removed/disabled/masked in `.github/workflows/ci.yml`. *(Distinct from `0.7.5h` `model_attempt_observations` retention disposition.)*
3. **`RC4` — Promotion Authority Reconciliation (`PR #400`):**
   - `RC4a`–`RC4f`: Frozen `master`/`release/0.7.0` comparison & sequencing plan, separated analyzer/build-logic transition, consolidated 10-module `api-migrations.yml` entries, `release-sovereign` pin remeasurement after `RC3`, and `M45` mutation certificate reconciliation.
4. **`RC5` — Exact-Head Release Certification & `0.7.8` Closure:** Run full `G0`–`G9` certification on `PR #400` and produce the formal `0.7.8` closure record.
5. **`RC6` — Promotion & Publication:** Merge `PR #400` (`release/0.7.0` → `master`), tag `v0.7.0`, and publish release artifacts/notes.
