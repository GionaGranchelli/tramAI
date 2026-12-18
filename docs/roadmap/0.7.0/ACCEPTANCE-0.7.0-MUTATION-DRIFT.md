# 0.7.0 — Formal Mutation-Drift Risk Acceptance Record

**Status:** RATIFIED — PRE-EXISTING MUTATION-AUTHORITY DRIFT ACCEPTED (BOUNDED, VERSION-SCOPED TO 0.7.0) BY REPOSITORY OWNER
**Target:** `chore/0.7.0-release-cut`
**Release candidate:** `c415c782a505c7c67e4ec00a6ec659f627bf7a77`
**Certified RC5:** `a0b097ec8858ce2f17a46dfa888a1274aca605bd`
**Committed mutation authority:** `5856530e0fa4a9538b0828b89d730812f4cc5cac` (measured 2026-09-03)
**Governing campaign:** [TASK-MUTATION-AUTHORITY-POPULATION-REFRESH.md](TASK-MUTATION-AUTHORITY-POPULATION-REFRESH.md)
**Diagnosis evidence:** TASK 08g (failure inventory + root cause), TASK 08h (measured RC5-vs-candidate comparison)

---

## 1. Executive Summary & Governance Context

The 0.7.0 release-candidate `verifyReleaseMutation` gate fails closed against the committed
mutation authority. Independent diagnosis (TASK 08g/08h) establishes that this failure is
**pre-existing mutation-authority drift** — not a release-candidate regression, not an
incomplete measurement, and not an analyzer defect.

The committed mutation baseline (`5856530e`, 2026-09-03) predates roughly three months of
merged approval-resume and runtime-evidence development. Those changes legitimately re-identified
and extended the measured mutant population. A fresh canonical mutation measurement of the
0.7.0 release candidate reproduces the **identical** population discrepancy as certified RC5,
with **zero KILLED→NON_KILLED regressions** across 2140 common mutation identities.

Under TramAI's strict engineering governance (`AGENTS.md`), green CI builds and test suites prove
technical implementation and test passage; they never constitute authorization to accept residual
quality risk on behalf of the repository owner. This record is the formal, bounded, version-scoped
acceptance of the pre-existing drift for **0.7.0 only**. It is **not** a permanent gate relaxation.

## 2. Measured Evidence (TASK 08g / 08h)

Isolated canonical mutation measurement of certified RC5 (`a0b097ec`) under JDK 21, compared
identity-by-identity against the committed authority:

| Metric | Count |
| :--- | :--- |
| Committed authority mutants | 2384 |
| RC5 fresh-measurement mutants | 2753 |
| Common identities | 2140 |
| KILLED→KILLED (pass) | 1487 |
| **KILLED→NON_KILLED regression (M01)** | **0** |
| NON_KILLED→KILLED (improvement) | 42 |
| NON_KILLED→NON_KILLED (persistent survivor) | 611 |
| RC5-only identities (new) | 613 (418 KILLED, 195 NON_KILLED) |
| Authority-only identities (removed) | 244 |

The release-candidate gate failure decomposes into:

- **M21 — 244 removals:** committed-authority identities absent from the fresh candidate
  (108 KILLED, 136 NON_KILLED). Every class with a removed KILLED identity retains strong
  mutation enforcement under new identities in RC5 — no enforcement was silently lost.
- **M06/M34 — 195 new NON_KILLED survivors:** identities in evolved approval/evidence code
  absent from the stale committed baseline (`:tramai-engine` 152, `:tramai-security` 43).
- **M01 — 0 regressions:** no common identity regressed from KILLED to NON_KILLED.

The 244 removals and 195 new survivors are concentrated in the same evolved classes named by the
population-refresh campaign (`ApprovalResumeCoordinator`, `ApprovalSuspensionCoordinator`,
`RuntimeEvidenceContractValidator`, `RuntimeEvidenceBundleWriter`, `DefaultApprovalGateway`,
`AuditEnginePolicyDecisionAuditEmitter`, `DefaultPolicyEngine`).

## 3. Residual Risk Profile

| Attribute | Specification |
| :--- | :--- |
| **Risk Identifier** | **Mutation-Authority Drift (0.7.0)** |
| **Classification** | Pre-existing test-quality measurement debt; bounded historical identity churn |
| **Original Origin** | TASK 08g failure inventory; TASK 08h measured RC5-vs-candidate comparison |
| **Exact Residual Exposure** | 195 new NON_KILLED mutants in evolved approval/evidence code lack per-identity admission proof; the committed authority is ~3 months stale. This is un-tested new code paths and a stale measurement authority — **not** a broken security control. |
| **Delivered Verification Evidence** | Fresh canonical RC5 measurement (BUILD SUCCESSFUL, 2753 mutants); zero M01 regressions across 2140 common identities; removed-KILLED classes retain enforcement under new identities; the 0.7.0 `verifyReleaseMutation` gate passes with all 439 drift identities accepted as visible warnings and 0 failures. |
| **Proposed Disposition** | **BOUNDED ACCEPTANCE (RATIFIED BY OWNER), VERSION-SCOPED TO 0.7.0** |
| **Proposed Target Milestone** | Full MINT→CONSUME authority refresh **before 0.7.1** ([TASK-MUTATION-AUTHORITY-POPULATION-REFRESH.md](TASK-MUTATION-AUTHORITY-POPULATION-REFRESH.md)) |
| **Compensating Controls** | The 0.7.0 release still runs a fresh canonical mutation measurement; the acceptance downgrades only ledger-named historical drift to visible warnings; M01 regressions, analyzer/semantics/schema drift, family/target narrowing, and every identity not named in the ledger remain blocking. |
| **Unsupported Conditions** | This acceptance does **not** extend to any other version, any identity outside `mutation-release-acceptance.yml`, or any future release. It is invalid if a KILLED→NON_KILLED regression is introduced. |
| **Tracked Follow-up & Ownership** | MINT→CONSUME authority refresh campaign (pre-0.7.1), owned by the Quality & Test-Infrastructure working group. |
| **Enforceable Scope & Closure Criteria** | The committed mutation authority is regenerated through the MINT→CONSUME ceremony so that the 0.7.1+ ratchet judges against a current authority with per-identity adjudication; `verifyReleaseMutation` passes with no release-acceptance ledger active. |
| **Invalidation Conditions** | Any KILLED→NON_KILLED regression in a future measurement; any attempt to apply this ledger to a version other than 0.7.0; any expansion of the accepted identity set beyond the measured historical drift. |

## 4. Enforcement Mechanism (Narrowest Auditable Exception)

The acceptance is implemented as a version-scoped, ledger-driven downgrade — **not** a gate bypass:

- `config/quality/mutation-release-acceptance.yml` names the 439 historically established
  identities (244 M21 removals + 195 M06/M34 new survivors), each with an adjudication reason
  and owner audit fields. The set is an exact match to the measured historical drift — no
  blanket acceptance, no wildcards.
- `MutationReleaseAcceptanceLoader` parses and validates the ledger (schema, version, canonical
  identities, kinds, uniqueness).
- `verifyReleaseMutation` downgrades **only** the drift diagnostics whose canonical identity is
  named in the ledger (M21 removal, M06/M34 new survivor) from FAILURE to a visible WARNING, and
  **only** when `tramaiVersion` equals the ledger's declared version (0.7.0).

Guarantees preserved by construction:

1. The fresh canonical mutation measurement still runs; the ledger never replaces or suppresses it.
2. Diagnostics remain visible (logged as `RELEASE-ACCEPTED (0.7.0)` warnings with owner attribution).
3. Only independently established historical identities are eligible (the exact measured set).
4. KILLED→NON_KILLED regressions (M01), analyzer/semantics/schema drift, family/target narrowing,
   and any unlisted identity remain blocking.
5. With no ledger, or any version other than 0.7.0, the gate fails closed exactly as before.
6. All other publication gates (architecture, doc-integrity, signing, tests, zero-egress) are unchanged.

## 5. Verification Results

| Check | Result |
| :--- | :--- |
| `verifyReleaseMutation` @ `tramaiVersion=0.7.0` | **PASSED** — 439 drift identities accepted as warnings, 0 M01 accepted, 0 failures, BUILD SUCCESSFUL |
| `verifyReleaseMutation` @ `tramaiVersion=0.7.1` (negative) | **FAILS CLOSED** — ledger does not apply; drift remains blocking |
| Loader unit tests (`MutationReleaseAcceptanceLoaderTest`) | 8/8 pass (absent ledger, valid load, kind validation, canonical identity, duplicate/missing/version/schema rejection) |
| Ledger identity set vs measured drift | Exact match (439 = 244 + 195; 0 extra, 0 missing) |
| `spotlessCheck` / `git diff --check` | Pass |

## 6. Formal Owner Ratification Ledger

The bounded, version-scoped acceptance of the pre-existing 0.7.0 mutation-authority drift, the
exact 439-identity accepted set, the zero-regression finding, and the pre-0.7.1 refresh follow-up
were ratified by the repository owner on 2026-12-18:

```text
========================================================================================
0.7.0 MUTATION-DRIFT RISK ACCEPTANCE DECISION LEDGER
========================================================================================
Mutation-Authority Drift (0.7.0):           APPROVED (Bounded Acceptance, 0.7.0 only)
Accepted Identity Set (439 = 244+195):      ACCEPTED (exact measured historical drift)
M01 Regressions:                            NONE (0 across 2140 common identities)
Fresh-Measurement Requirement:              RETAINED (measurement still mandatory)
Diagnostics Visibility:                     RETAINED (RELEASE-ACCEPTED warnings)
Other-Version Fail-Closed Behavior:         RETAINED (ledger applies to 0.7.0 only)
Pre-0.7.1 MINT->CONSUME Refresh Follow-up:  TRACKED
----------------------------------------------------------------------------------------
Overall 0.7.0 Mutation-Drift Acceptance:    RATIFIED & CLOSED (Bounded, Version-Scoped)
Repository Owner Decision:                  APPROVED BY REPOSITORY OWNER
Decision Date:                              2026-12-18
========================================================================================
```

With the repository owner's explicit ratification, the 0.7.0 release may proceed with the
pre-existing mutation-authority drift accepted in a bounded, version-scoped manner. The full
authority refresh remains a tracked prerequisite before 0.7.1.
