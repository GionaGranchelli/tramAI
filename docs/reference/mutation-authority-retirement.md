# Mutation Authority Retirement Lifecycle (`M48–M55`)

> **Status notice:** This reference documents the reusable, base-authorized mutation authority retirement mechanism implemented in `build-logic` (`R071-04B3B-1`). It introduces **no live retirement** in `config/quality/` and does not by itself resolve the release mutation gate. Retiring any live repository cohort requires subsequent independent base-authorized proposal and execution transitions.

## 1. Purpose and Trust Model

TramAI's mutation ratchet treats committed `config/quality/` state at the **authority base** (`baseSha`) as trusted, and treats the candidate working tree as untrusted. Pending population admissions (`config/quality/mutation-population-admissions.yml`) and digest-migration certificates (`config/quality/mutation-authority-digest-certificates.yml`) carry removal custody (`M37` and `M47`): they may not be deleted silently, because silent deletion would allow a candidate to discard governance authority without audit.

When a previously admitted cohort and its bound digest-migration certificate are superseded (for example, after code or test improvements alter identities or resolve instability), the repository needs a controlled way to **subtract** that obsolete authority without weakening `M37`/`M47`, bypassing `M42`, or allowing self-authorization.

**Core principle:** Retirement **only subtracts authority**. It never authorizes a survivor, classification, enrollment, baseline refresh, replacement admission, certificate mint, promotion, or population evolution.

### Trust Boundaries

| Boundary | Enforcement Mechanism |
| --- | --- |
| Base vs. candidate separation | `MutationRatchetAuthorityLoader` loads `config/quality/mutation-authority-retirements.yml` from git `baseSha` into `MutationRatchetAuthority.retirements`; Gradle tasks load the working-tree ledger into `MutationRatchetCandidate.retirements`. |
| Absent historical ledger | A base revision predating the ledger resolves to `MutationAuthorityRetirements.NONE` (zero retirement authority). A present but malformed, duplicate, overlapping, or unknown-key file fails closed with `GradleException`. |
| Unforgeable execution fact | `RetirementExecution.Valid` uses a `private` constructor with `@ConsistentCopyVisibility` (keeping `copy()` private). The sole production constructor path is `RetirementExecution.Valid.verify`, called exclusively through `MutationAuthorityRetirementCeremony.evaluate`. |
| Single transition evaluation | `MutationRatchetVerifier.verify` invokes `MutationAuthorityRetirementCeremony.evaluate` once per transition and passes the resulting `validExecutions` set identically to both `M37` (admissions) and `M47` (certificates). |

## 2. Lifecycle State Machine

```mermaid
flowchart LR
    A["Active Authority (Base Admissions + Bound Certificates)"] -->|PR 1: PROPOSE (M49, M51, M52)| B["Pending Retirement (Frozen Authority, M54)"]
    B -->|Unrelated PRs: RETAIN (M54)| B
    B -->|Optional PR: WITHDRAW (M55)| A
    B -->|PR 2: EXECUTE (M48, M50, M51, M53)| C["Executed History (Immutable, Replay-Blocked, M52)"]
```

1. **PROPOSE (Transition 1):** A candidate PR adds a pending entry under `retirements:` in `config/quality/mutation-authority-retirements.yml`, bound to the exact transition `fromBaseSha`, exact `populationDigest`, exact `admissionCount`, exact `admissionSetDigest`, exact `admissionPayloadDigest`, and complete enforced payload of every bound certificate. Proposal creation is isolated: baseline, topology, classifications, enrollments, admissions (including the complete `M42`-bound admission set), certificates, executed history, withdrawals, evolution records, and any inactive historical promotion declaration must remain unchanged (`M48`, `M50`, `M54`).
2. **RETAIN (Intermediate transitions):** While a proposal is pending on the base, genuinely unrelated commits pass untouched, but the pending proposal is immutable and its complete cohort binding must remain valid against the candidate's admissions and certificates — rejecting mutations or additions to the pending digest's cohort, new certificates binding that digest or conflicting `M42` custody, and any `M42`-set change when a certificate is bound (`M54`).
3. **WITHDRAW (Optional recovery):** An unexecuted pending proposal may be removed only with **exactly one** matching new entry in `withdrawals:`, leaving all admissions, certificates, baseline, classifications, enrollments, historical promotion/evolution declarations, and other retirement records unchanged (`M55`). Every new withdrawal record is validated individually regardless of ordering; duplicate or conflicting records fail. Withdrawal leaves the underlying authority intact and permits clean `withdraw → re-propose → withdraw` cycles under distinct provenance (preventing permanent deadlock).
4. **EXECUTE (Transition 2):** Once the proposal exists on the trusted base, a separate transition removes the exact authorized admission cohort, removes all atomically bound certificates, removes the pending proposal, and records an immutable matching entry in `executed:` while preserving any unchanged inactive historical promotion or evolution declarations (`M48`, `M50`, `M51`, `M53`).
5. **REPLAY BLOCKED (All subsequent transitions):** The immutable `executed:` record permanently blocks re-proposing, re-executing, re-minting, or resurrecting the retired `populationDigest` or retired certificate source digests — including through `MutationPopulationPromotion` (`M52`).

## 3. Invariants (`M48–M55`)

All `M48–M55` failures emit `DiagnosticCode.MUTATION_RATCHET_AUTHORITY_INVALID`.

| Rule | Name | Enforced Guarantee |
| --- | --- | --- |
| `M48` | Independent base authorization | Execution reads authorization exclusively from the trusted `baseSha`. Same-transition propose+execute and candidate-only `executed:` entries fail. |
| `M49` | Exact authority binding | Membership is derived from actual base admissions and certificates (never inferred from a digest alone). Validates non-empty cohort, exact `admissionCount`, exact `admissionSetDigest`, exact `admissionPayloadDigest`, and exact bound certificate enforced payload. |
| `M50` | Strict authority reduction & transition isolation | `PROPOSE` and `EXECUTE` must leave `mutation-baseline.json`, classifications, enrollments, target topology, `FORBID` evolution mode / unchanged historical evolution records, unchanged inactive historical promotion declarations, and every unrelated retained admission, certificate, pending retirement, and withdrawal multiset unchanged. Rejects simultaneous minting, refresh, enrollment, active or modified promotions, or multi-cohort execution. |
| `M51` | Atomic certified-unit retirement | Respects `M42` coupling over the complete base admission identity set. Rejects omitting a bound certificate, partial cohort removal, certificate-only removal, orphaned certificates, or retiring a cohort that invalidates `M42` admission-set custody on any remaining live certificate. |
| `M52` | Proposal provenance & durable replay prevention | New proposals must bind `fromBaseSha == baseSha` with no `MutationPopulationPromotion` exemption. Durable `executed:` history is immutable and blocks re-proposing, re-minting, or promotion-based resurrection of retired population or certificate digests. |
| `M53` | Single use | Execution consumes the matching base pending proposal once and writes an exact matching `executed:` record (`proposedFromBaseSha` + `executedFromBaseSha`). Retaining a pending entry alongside `executed:` or re-executing an already-retired digest fails. |
| `M54` | Pending authority immutability & M42 freeze | Pending proposals cannot be rewritten in any enforced field. From initial proposal creation onward and while pending, affected admissions, bound certificates, and (for certified retirements) the complete `M42`-bound admission set are frozen until execution or audited withdrawal. |
| `M55` | Controlled removal / audited withdrawal | Silent deletion of a pending proposal fails. Explicit withdrawal requires **exactly one** matching new `withdrawals:` entry (`proposedFromBaseSha` + `withdrawnFromBaseSha`), validates every new withdrawal record individually regardless of ordering, rejects duplicates/conflicts/fabricated history, keeps withdrawal history append-only and immutable, and leaves all underlying admissions, certificates, baseline, classifications, enrollments, historical promotion/evolution declarations, and other retirements unchanged. |

## 4. Distinction Across Mutation Governance Operations

| Operation | Governing Rules | Purpose | Changes Baseline? | Grants New Allowance? |
| --- | --- | --- | --- | --- |
| **Population admission** | `M30–M39` | Pre-authorize specific newly appearing non-killed mutants for a measured transition | No (mint); Yes (consumption) | Yes (exact bound cohort) |
| **Digest-migration certificate** | `M40–M47` | Bridge `raw-v1` base admissions to an `authority-v2` fresh measurement digest | No (mint); Yes (consumption) | No (preserves exact `M42` set) |
| **Survivor classification & enrollment** | `M04–M05`, `M22–M29` | Adjudicate durable non-killed mutants (`equivalent-mutant`, `tool-limitation`, etc.) | No | Yes (base-enrolled IDs only) |
| **Population promotion** | `MutationPopulationPromotion` | Carry an active, unretired cohort across an intermediate base advance | No | No (carries existing cohort; blocked for retired digests by `M52`) |
| **Authority retirement** | `M48–M55` | Atomically remove superseded pending admissions and bound certificates | **Never (`M50`)** | **Never (strictly subtractive)** |
| **Baseline refresh (`RECORDED_EVOLUTION`)** | `M21`, `M34` | Commit a freshly measured population matching raw-exact proof + authority projection | Yes | Only via separately base-authorized admissions |

## 5. Ledger Schema and Synthetic Worked Example

Ledger path: `config/quality/mutation-authority-retirements.yml`. Unknown keys are rejected at every level; wildcard or release-version exemptions do not exist.

Audit metadata (`authorizedBy`, `authorizedAt`) is required by the loader for accountability and excluded from enforced payloads so authority never depends on mutable actor or timestamp strings.

### Synthetic Example (3-Admission Certified Cohort)

#### Phase 1 — `PROPOSE` (against base `1111...1111`)

```yaml
schemaVersion: "1"
retirements:
  - populationDigest: "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    admissionCount: 3
    admissionSetDigest: "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
    admissionPayloadDigest: "fedcba0987654321fedcba0987654321fedcba0987654321fedcba0987654321"
    certificates:
      - fromAlgorithm: "raw-v1"
        fromDigest: "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        toAlgorithm: "authority-v2"
        toDigest: "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        admissionSetDigest: "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        fromBaseSha: "0000000000000000000000000000000000000000"
        reason: "synthetic digest migration"
    fromBaseSha: "1111111111111111111111111111111111111111"
    reason: "Retire superseded synthetic 3-admission cohort and bound certificate"
    issue: "#700"
    targetPhase: "0.7.1"
    authorizedBy: "repo-owner"
    authorizedAt: "2026-10-10T00:00:00Z"
```

#### Phase 2 — `EXECUTE` (against merged proposal base `2222...2222`)

In the execution PR:
1. Remove the 3 admissions for `aaaa...aaaa` from `config/quality/mutation-population-admissions.yml`.
2. Remove the bound certificate for `aaaa...aaaa` from `config/quality/mutation-authority-digest-certificates.yml`.
3. Move the pending entry from `retirements:` to `executed:` in `config/quality/mutation-authority-retirements.yml`:

```yaml
schemaVersion: "1"
retirements: []
executed:
  - populationDigest: "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    admissionCount: 3
    admissionSetDigest: "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
    admissionPayloadDigest: "fedcba0987654321fedcba0987654321fedcba0987654321fedcba0987654321"
    certificates:
      - fromAlgorithm: "raw-v1"
        fromDigest: "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        toAlgorithm: "authority-v2"
        toDigest: "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        admissionSetDigest: "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        fromBaseSha: "0000000000000000000000000000000000000000"
        reason: "synthetic digest migration"
    proposedFromBaseSha: "1111111111111111111111111111111111111111"
    executedFromBaseSha: "2222222222222222222222222222222222222222"
    reason: "Retire superseded synthetic 3-admission cohort and bound certificate"
    issue: "#700"
    targetPhase: "0.7.1"
    authorizedBy: "repo-owner"
    authorizedAt: "2026-10-11T00:00:00Z"
```

#### Alternative — `WITHDRAW` (cancelling an unexecuted proposal against `2222...2222`)

Leave `mutation-population-admissions.yml` and `mutation-authority-digest-certificates.yml` untouched, remove the pending entry from `retirements:`, and append a matching entry to `withdrawals:` with `proposedFromBaseSha` and `withdrawnFromBaseSha`.

## 6. Replay Prevention vs. Legitimate Future Re-Measurement

`M52` blocks re-introducing any admission or certificate referencing a retired `populationDigest` (and blocks `MutationPopulationPromotion` from carrying a retired digest). It does **not** permanently blacklist a mutant identity: if a later fresh PIT campaign independently measures a new population with a **new** `populationDigest`, that mutant may be authorized through the normal base-authorized admission lifecycle (`M30–M39`) and consumed under `RECORDED_EVOLUTION` (`M34`).

## 7. Failure Recovery and Rollback

- **Before proposal merge:** Close or amend the proposal PR; base authority is untouched.
- **After proposal merge, before execution:** Do not delete the proposal silently (`M55` rejects silent deletion). Submit an audited withdrawal PR (`withdrawals:`) that leaves all underlying admissions and certificates untouched. A fresh proposal can be submitted later without deadlock.
- **After execution merge:** Executed retirement history is immutable (`M52`). Never revert by deleting `executed:` or replaying the retired digest; if a surviving mutant still needs authorization, run a fresh canonical measurement and mint a new admission cohort under the new `populationDigest`.
