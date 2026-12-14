# PAC-4 Provider-Input Runtime Integration Qualification Report

**Date:** 2026-12-14
**Branch:** `feat/pac-4-provider-input-runtime-integration` (from master `c4479bce`)
**Scope:** Experimental provider-input runtime integration of the qualified standalone
Policy-as-Code library into TramAI's existing provider-input release path.

PAC-4 is an **experimental** development milestone. This report records the integration evidence
for the adapter and its runtime enforcement. It does not certify production readiness, stable
artifact compatibility, policy-module publication, BOM inclusion or complete PAC-specific audit
attribution. Those remain unauthorized.

## 1. What was built

One new thin integration module, `tramai-policy-runtime` (package `dev.tramai.policy.runtime`),
authorized as an exception to the earlier single-module standalone architecture (decision D01,
recorded in [PAC-4 Integration Plan §10](./POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md) and
[ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)).

The module owns only:

- the fixed host schema `tramai.provider-input` revision `1` (boundary `provider-input-release`,
  fact source `tramai.provider-input.runtime`), constructed through `PolicySchemaFactory` so its
  digest comes from the existing canonicalization authority;
- authoritative runtime fact mapping for the four required facts (`input.classification`,
  `provider.deployment-id`, `provider.trust-zone.name`, `provider.trust-zone.category`), supporting
  only EQUAL / NOT_EQUAL / IN_SET and `FreshnessRequirement.None`;
- immutable validated policy binding through the existing `TrustedSchemaPolicyValidator`, with a
  trusted resolver returning only the fixed schema and a capability view derived from the actual
  configured minimizer registry;
- the closed obligation catalogue (`redact-pii`, `redact-secrets`, `minimize-to-policy`, all
  zero-parameter, provider-input-release boundary only) mapped to the existing runtime
  `MinimizationObligation` values;
- the restrictive composition of policy results with the existing minimization requirement;
- one concrete additive `ProviderMinimizationPolicy` wrapper,
  `PolicyBackedProviderMinimizationPolicy`.

`tramai-policy` remains the single owner of policy expressions, schema, validation, evaluation and
canonicalization. No existing authority (`PolicyEngine`, `PolicyDecision`, `PolicyContext`,
`ProviderInputRelease`, `ProviderMinimizationPolicy`, `ProviderInputProjector`,
`ProviderInputTransportGate`) was replaced, duplicated or re-versioned.

## 2. Dependency graph and isolation

- `tramai-policy-runtime` depends on `tramai-policy` and `tramai-security` (which carries
  `tramai-core`). Registered in the module catalogue with a new `policy-runtime` dependency policy
  restricted to the `governance-security` layer; internal-only, excluded from publication and BOM.
- No production dependency was added from `tramai-engine`, `tramai-security` or `tramai-core` to
  `tramai-policy` or `tramai-policy-runtime`. The engine's use of the adapter is **test-scoped
  only** (`testImplementation(project(":tramai-policy-runtime"))` in `tramai-engine`), so it never
  enters a production classpath or published metadata.
- The standalone policy module retains zero production dependencies on other TramAI modules;
  `:tramai-policy:verifyTramaiPolicyDependencyIsolation` passes.
- No dependency cycle was introduced; the architecture gate reports no new cycles.

## 3. Configuration wiring

The adapter is installed through the existing host configuration path only:

```text
existing trusted minimization policy
  -> PolicyBackedProviderMinimizationPolicy
  -> ProviderRoutingConfiguration.withMinimization(...)
  -> ProviderGovernanceConfiguration.from(...)
  -> ProviderInputRelease -> ProviderInputProjector -> ProviderInputTransportGate
```

The `withMinimization` mutation semantics are preserved: the adapter and its minimizer registry are
configured after any required copies, and the D12 test proves the configured policy and minimizers
reach the actual engine path. When PAC is not configured, existing behaviour is unchanged (D11).
There is no automatic activation, global registry, service discovery, filesystem watcher, remote
policy retrieval or hot-reload.

## 4. Acceptance matrix

All tests use real production components for the decisive runtime paths; the evaluator is never
mocked in an enforcement test.

### Track A — adapter composition and validation (21 tests)

`tramai-policy-runtime` `PolicyAdapterCompositionTest`.

| ID | Scenario | Result |
|----|----------|--------|
| A01 | Base RawPermitted + empty PAC constraints | RawPermitted |
| A02 | Base Required(REDACT_PII) + empty PAC constraints | REDACT_PII preserved |
| A03 | Base MissingOrDenied; PAC not evaluated after existing denial | MissingOrDenied |
| A04 | PAC denial dominates Base RawPermitted | MissingOrDenied |
| A05 | PAC denial dominates existing minimization requirements | MissingOrDenied |
| A06 | RawPermitted + PAC redact-pii | Required(REDACT_PII) |
| A07 | Existing REDACT_PII + PAC redact-secrets | both present |
| A08 | Duplicate obligations accumulated without loss | preserved |
| A09 | Multiple PAC minimization constraints accumulated | union |
| A10 | Denial dominates with other minimization constraints also matching | MissingOrDenied |
| A11 | Indeterminate evaluation fails closed | MissingOrDenied (composition arm; runtime proof in D-track) |
| A12 | Failed evaluation fails closed (evaluator resource-limit scenario) | MissingOrDenied |
| A13 | Unsupported obligation prevents binding | PolicyBindingException |
| A14 | Parameterized obligation prevents binding | PolicyBindingException |
| A15 | Required handler absent at binding prevents binding | PolicyBindingException |
| A16 | Wrong scope / wrong schema identity prevents binding | IllegalArgumentException |
| A17 | Policy referencing unavailable runtime facts fails validation | PolicyBindingException |
| A18 | Defensive runtime mapping failure produces MissingOrDenied | closed catalogue boundary |
| A19 | Base policy invoked exactly once per resolution | counted |
| A20 | Adapter binding immutable after construction | digest/identity stable |

### Track B — fact authority and deployment binding (13 tests)

`tramai-policy-runtime` `PolicyAdapterFactAuthorityTest`.

| ID | Scenario | Result |
|----|----------|--------|
| B01 | Effective classification maps exactly to enum value | exact, all four members |
| B01b | Mismatched classification does not match | neutral |
| B02 | Deployment identifier from actual selected deployment | exact |
| B03 | Named trust-zone value preserved exactly and case-sensitively | exact |
| B04 | Trust-zone category from configured deployment object | exact |
| B05 | Provider brand / deployment name cannot override trust zone | configured category wins |
| B06 | Mapping exhaustive over runtime enums | all members declared |
| B07 | Distinct deployments evaluated independently | independent |
| B08 | Clock captured once per evaluation | counted = 1 |
| B09 | Scope and schema identity exactly bound | exact |
| B10 | No request metadata can fabricate a trusted fact | only the four adapter-derived facts, authenticated |
| B10b | Unauthenticated snapshot is not trusted | rejected |
| B11 | IN_SET membership uses exact enum-pair equality | exact |

### Track C — existing release and projector authority

Proven at the release authority and transport gate in `tramai-engine`
`PolicyRuntimeEnforcementTest`: C01 identity mismatch, C02 missing workload zone or
classification, C03 incompatible zone pair, C04 classification-zone prohibition and C05
permissive-PAC-cannot-override all refuse before (or independently of) the adapter. The
projector-side scenarios are proven by the existing security suites:
`ProviderInputProjectorTest` (C06 obligations reach the projector and are applied; C07 both
minimizers applied; C08 missing handler refuses without downgrade; C09 inspection exception
fails closed; C10 unsupported content refused under mandatory minimization; C11 canonical
input not modified in place; C12 projected request bound to the selected deployment) and
`ProviderInputReleaseTest` (release refusals and obligation preservation). A permissive or
empty PAC result cannot override these refusals.

### Track D — actual runtime enforcement (15 sync + 4 streaming tests)

`tramai-engine` `PolicyRuntimeEnforcementTest` and `PolicyStreamingRuntimeEnforcementTest`. Every
transport test verifies provider invocation counts and actual request contents.

| ID | Scenario | Result |
|----|----------|--------|
| D01 | Sync invocation denied by PAC | zero provider transport calls |
| D02 | Streaming invocation denied by PAC (incl. lazy collection) | zero provider transport calls |
| D03 | Sync with existing + PAC obligations | only projected request sent; both minimizers ran |
| D04 | Streaming with PAC obligation | only projected request sent |
| D05 | Retry re-enters release/projection boundary | re-evaluated per attempt |
| D06 | Fallback evaluates fallback deployment independently | fallback received its own evaluation |
| D07 | Fallback deployment denied by PAC | zero calls to both providers |
| D08 | Independently permitted fallback receives its own projected request | fallback projection applied its own obligation |
| D09 | Projected request not reused across deployments | denied deployment never receives a projection |
| D10 | Invalid binding cannot silently enable a raw invocation | PolicyBindingException at construction |
| D11 | Existing non-PAC configuration retains prior behaviour | unchanged |
| D12 | Engine configuration carries adapter and minimizers | carried through existing path |

### Track E — existing evidence contract

`PolicyRuntimeEnforcementTest` at the transport gate: E01 PAC denial produces the existing
DENIED outcome with MISSING_RELEASE_POLICY; E02 successful PAC minimization produces
MINIMIZED with the correct redaction count; E03 neutral PAC preserves RAW_PERMITTED; E04
projection refusal (missing handler) produces the existing refusal evidence.
`PolicyStreamingRuntimeEnforcementTest` E05 proves streaming denial evidence records the
selected deployment, run and attempt identity. Retry and fallback evidence per evaluated
attempt and deployment is proven by the existing `ProviderInputReleaseEvidenceTest`. E06:
no raw input, policy literals or resolved fact values enter evidence (asserted in E01/E02/E04/E05).
E07: no PAC-specific attribution is claimed beyond the existing fields.

## 5. End-to-end acceptance workload

`tramai-policy-runtime` `PolicyEndToEndExampleTest` authors a three-rule policy through the real
Kotlin DSL (deny one deployment; CONFIDENTIAL on EU_CLOUD requires redact-secrets; PUBLIC adds
minimize-to-policy) over a base policy that explicitly requires REDACT_PII for the confidential
scenario. Both authoring routes are proven equivalent:

1. DSL definition → adapter validation → runtime enforcement.
2. DSL definition → canonical JSON encode → decode → adapter revalidation → runtime enforcement.

Both routes bind the exact same immutable policy revision and digest and produce equivalent
enforcement for the same trusted runtime inputs. A forged definition referencing an unavailable
fact cannot be bound even after a codec round-trip.

## 6. Resource and performance observations

`tramai-policy-runtime` `PolicyAdapterPerformanceMeasurementTest` (representative measurements,
not a benchmark suite or a performance gate; no latency target or production guarantee is claimed).
Environment: Linux amd64, JVM 21.0.7; 2,000 iterations after 200 warmup per workload.

| Workload | Avg adapter resolution |
|----------|------------------------|
| Neutral policy (no rule matches) | ~115 µs |
| Denial policy (always deny) | ~71 µs |
| Multiple-minimization policy | ~79 µs |
| Trusted snapshot creation (isolated) | ~9 µs |

The existing standalone resource limits are used unchanged. No caching or optimization
infrastructure was added.

## 7. Quality gates

Local gates run on the implementation branch:

- `./gradlew verifyPr -PchangePolicyBase=origin/master` — **PASSED** (subproject tests,
  build-logic tests, maintainability baseline, change policy, module manifest/matrix drift, module
  doc contract, critical coverage, mutation ratchet, JUnit test signatures, spotless, static
  analysis, compiler warnings, static safety guards, cancellation safety, dependency hygiene).
- `./gradlew verify060Architecture` — **PASSED** (module catalogue, dependency policies, forbidden
  edges, cycles, API compatibility, module documentation contract).
- `./gradlew :tramai-policy:verifyTramaiPolicyDependencyIsolation` — **PASSED**.
- `./gradlew verifyModuleManifest verifyModuleMatrixDrift verifyModuleDocContract` — **PASSED**.
- `./gradlew verifyStaticAnalysis` — 0 new/unbaselined findings.
- `./gradlew spotlessCheck` — clean.
- Runtime-event-catalogue architecture guard — the adapter's fixed host-schema identifiers are
  declared in the guard's allowlist with a comment explaining they are adapter-owned policy
  vocabulary, not runtime telemetry.

Exact-head remote CI is reported separately in the completion report; it runs on the pushed PR head.

## 8. Disclosed limitations (accepted for this experimental integration)

- **Coarse refusal attribution.** `MinimizationRequirement.MissingOrDenied` maps to
  `ReleaseRefusal.MISSING_RELEASE_POLICY`, so a PAC denial, an indeterminate evaluation and an
  evaluation failure are indistinguishable from missing/incomplete minimization policy in the
  existing release evidence. No rule-level or policy-digest-to-enforcement-outcome attribution is
  claimed. Before any production integration or publication claim, the existing evidence contract
  must be evolved through a separately approved task.
- **Fact access scope.** `ProviderMinimizationPolicy.resolve` receives classification and
  deployment only. The adapter relies only on those authoritative inputs; workload/tenant identity,
  caller identity, raw request content, tool arguments, PII detection results, model-generated
  classifications, approval state and `PolicyContext.attributes` are not available and are not
  claimed.
- **No tenant-isolation proof.** The current minimization SPI does not receive workload or tenant
  identity, so the adapter cannot independently establish per-workload policy selection. The host
  is responsible for installing the adapter only in the configuration to which the explicit policy
  scope applies.
- **Experimental maturity.** The module is internal-only, excluded from publication and the BOM;
  the 0.7 release scope is unchanged.

## 9. Authorization boundaries (unchanged)

- Production readiness, stable artifact compatibility, policy-module publication, BOM inclusion:
  **unauthorized**.
- Owner-controlled merge authorization: **preserved**; no autonomous merge.

## 10. PAC-4-R1 corrections (independent acceptance review)

The first implementation passed CI but failed independent acceptance review with five findings.
Each was corrected with a regression test that distinguishes the defect, committed as a separate
work package on the same branch (base `c4479bce`).

| Finding | Correction | Regression evidence | Before → After |
|---|---|---|---|
| R01 | A11 asserted a neutral composition, not an indeterminate evaluation; B06 checked enum exhaustiveness, not the scalar bound. | `A11 indeterminate evaluation fails closed through composition` (real validator/evaluator/adapter; 4,096-byte identifier resolves with no matched deny → RawPermitted; 4,097-byte identifier → Indeterminate with `INVALID_FACT_VALUE` → MissingOrDenied, observations built by the real snapshot factory); engine-level `R01 out-of-bounds deployment identifier fails closed with denied evidence` (consistent topology, so the refusal comes from PAC evaluation, not identity mismatch: 0 transport calls, DENIED, MISSING_RELEASE_POLICY). Enum-exhaustiveness test renamed `B06a` so it no longer claims the scalar-bound requirement. | Neutral-composition placeholder asserting success → real out-of-bounds indeterminate failing closed |
| R02 | D07 denied the primary (fallback never reached); D09 used a successful primary (fallback projection isolation never exercised); D05 only asserted nonempty requests; streaming D04 did not prove existing + additional obligations together. | D07 now reaches the fallback (primary PAC-neutral and retryable, zero configured retries; fallback PAC-denied) and asserts primary=1, fallback=0 transport calls plus evidence proving the fallback was selected and evaluated (DENIED, MISSING_RELEASE_POLICY). D09 now exercises two independently permitted deployments with deployment-specific obligations and asserts the fallback receives a projection of the ORIGINAL canonical input (own obligation applied, other canary retained), both MINIMIZED with their own deployment identity, canonical input unchanged. D05 asserts 2 provider attempts, 2 base-policy invocations, independently expected minimized content, and evidence attempt identities (0, 1). Streaming D04 asserts base REDACT_SECRETS + PAC REDACT_PII both enforced; E05 asserts the streaming attempt identity. | Scenarios that did not exercise what they named → scenarios that do |
| R03 | Both `resolve` exception paths caught all `Exception`, swallowing `InterruptedException`. | `R03-A..R03-F` in `PolicyAdapterCompositionTest`. R03-B and R03-E were run against the previous production code first and failed there (interruption swallowed); they pass after the fix. R03-A/D pin unchanged cancellation propagation; R03-C/F pin ordinary fail-closed. | InterruptedException swallowed → interrupt flag preserved and exception propagated in both paths |
| R04 | The end-to-end test compared `adapter.resolve` results, proving adapter equivalence, not runtime enforcement equivalence. | Engine-level `R04 DSL and JSON policy routes produce equivalent runtime enforcement`: DSL route and canonical JSON round-trip route each driven through the real host configuration path to the recording provider. Scenario 1 (permitted CONFIDENTIAL EU): 1 call, both canaries redacted, MINIMIZED with deterministic redaction count. Scenario 2 (PAC-denied): 0 calls, DENIED, MISSING_RELEASE_POLICY. Scenario 3 (trust-zone-prohibited): 0 calls, existing refusal preserved, not a PAC refusal. Outcomes asserted independently per route, then compared; equal revision and digest. | Adapter-level equivalence → actual provider-transport equivalence |
| R05 | The capability view captured the caller's mutable minimizer map; there was no supported installation path that bound policy and minimizers consistently or refused incomplete configuration. | Defensive immutable snapshot (`Collections.unmodifiableMap`) with the capability view derived from the captured map; new `installProviderInputPolicy(routing, base, definition, scope, minimizers, clock)` performing the exact sequence (refuse missing/incomplete governed topology → capture → construct/validate → only then `withMinimization` → return configured routing). Tests `R05-A..R05-D` (missing topology, missing handler, mutable-registry isolation including projection through the configured registry, unknown capability without partial modification) and engine-level `R05-E` (supported installation drives real engine enforcement). Module card documents the supported installation and its cautions. | Caller-mutable capture, no supported path → defensive capture + explicit refusing installation path |

Provider invocation counts after the corrections: D05 = 2 (one retryable failure, one success);
D07 = primary 1, fallback 0; D09 = primary 1, fallback 1. Projected content assertions: D05 both
requests `hello [REDACTED]`; D09 primary `user [REDACTED] sk-secret-12345`, fallback
`user pii-canary [REDACTED]`; streaming D04 ends `input [REDACTED] and [REDACTED]`. DSL/JSON
runtime equivalence: identical projected content, provider call counts and meaningful evidence
fields across both routes for all three scenarios. Interruption tests: R03-B/R03-E discriminating
(fail pre-fix, pass post-fix); R03-A/C/D/F pin preserved behaviour. Installation tests: R05-A..E
all pass.

## 11. Owner acceptance and closure (CLOSED)

**PAC-4 and PAC-4-R1 are CLOSED.** The owner independently reviewed head `bc5988a7`, accepted the
integration as an experimental provider-input runtime integration, closed all five independent
review findings (R01–R05), and granted explicit merge authorization on 2026-12-14.

### Merge record

| Fact | Value |
|---|---|
| Reviewed implementation head | `bc5988a7bfb11e0422f8f325e7618d333f304bcb` |
| Rebased head (PAC-4 content byte-identical) | `a6965f40b9f62441f73a2dff35bb2bd69d03f7b3` |
| Integration base at rebase | `b59a33b8083a4b88be0552842ed3cc1db0cf64dc` (master; intervening PRs #642/#643 disjoint from PAC-4 scope) |
| Actual master base at merge | `c06d887f5b2ea7c1b599880938c743eacb589718` (master advanced via PR #644 between rebase and merge; disjoint spring/example scope) |
| Resulting squash-merge commit | `6c1c684254cfae0b27d4253ea02b135688e7d653` (PR #641, merged 2026-12-14T13:57:16Z) |
| Exact-head CI | 30/30 pass, 0 fail (two earlier transient runs failed on flaky tests in trees byte-identical to master: `JdbcClaimDeadlockStressTest`, `WorkflowAgentCliProcessEffectEvidenceTest` C12, build-logic wiring/dry-run tests; all reproduced green on rerun and at the pristine base; none in PAC-4-touched code) |
| Local mandatory gates | `spotlessCheck`, `verifyStaticAnalysis` (0 new findings), `verifyCompilerWarnings`, `verify060Architecture` PASSED; module tests `tramai-policy-runtime` 51, `tramai-engine` 1099, `tramai-security` 1358, `tramai-policy` 216 = 0 failures, 0 errors |

Master commit `6c1c6842` is the **qualified experimental provider-input Policy-as-Code integration
baseline**. All acceptance evidence (§1–§10) and disclosed limitations above are preserved.

### Authorization boundaries after closure (unchanged)

Still unauthorized: production readiness; stable artifact compatibility; publication of
`tramai-policy` or `tramai-policy-runtime`; BOM inclusion; dynamic policy activation; multi-tenant
policy selection; additional governance integrations; changes to the `release/0.7.0` scope. No
PAC-5 or other implementation milestone is authorized by this closure.

### Post-merge master verification note (disclosed)

The PAC-4 merge commit `6c1c6842` and the closure commits pass every CI job except
`contract-tests (static-analysis)`, which fails (25 tests, 15 failed) on every executed run. This
is **not attributable to the PAC-4 change**, and the earlier attribution of it to PR #644 is
**withdrawn** — that claim was not supported by the evidence:

- VERIFIED: the PAC-4 diff touches no `build-logic/` file, and the failure reproduces at
  `c06d887f`, which predates the PAC-4 merge. PR #644's diff also does not touch `build-logic/`
  (it changed CHANGELOG, `api-migrations.yml` rationale/migration text, docs and
  `examples/spring` test support).
- VERIFIED: the job is green only when `:build-logic:test` is served `FROM-CACHE` (a replay of an
  older passing result) or on the single executed run at `5c857229`; every executed run from
  `c06d887f` onward is red. The failure is build-cache/environment dependent.
- VERIFIED: the failure does not reproduce in the local environment — the full
  `StaticAnalysis*Test` suite passes (25/25) under JDK 25, and the p0-a gate scenario passes in a
  clean worktree. The local "Kotlin 2.3.0 back-end crash" observed earlier was a stale Kotlin
  compile daemon under JDK 21 and does not match the CI failure mode.
- UNRESOLVED: the definitive CI-side root cause. The test assertion truncates the worktree gate
  output, hiding the actual gate error, so the failing reason is not yet established. It requires a
  CI-side investigation and is unrelated to PAC-4.

The `tests` job failure observed on the first merge attempt was a transient Maven Central resolution
error (`spring-boot-starter-test` version empty, `ReserveCacheError`) and passed on rerun. Neither
failure originates from the PAC-4 change; both are disclosed here rather than silently absorbed.