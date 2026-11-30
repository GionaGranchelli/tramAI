# AUDIT-0.7.0-P0A-CLOSURE — Provider-Input Release Audit Closure & Downstream Integration Assessment

**Status:** RATIFIED AUDIT CLOSURE & DOWNSTREAM INTEGRATION ASSESSMENT
**Target Branch:** `release/0.7.0`
**Working Branch:** `task/0.7.0-p0a-audit-closure`
**Verified Baseline Commit:** `a71f237c33a011ff71f7bb53bb2b8a157aa5d080`
**Primary Change Class:** `documentation`
**Production Code Changes:** None (`0` files)
**Governing Release Authority:** [`docs/ROADMAP-0.7.0-RELEASE-CUT.md`](../../ROADMAP-0.7.0-RELEASE-CUT.md)
**Governing Epics & Records:**
- [`docs/roadmap/0.7.0/README.md`](README.md)
- [`docs/roadmap/0.7.0/EPIC-0.7.2-POLICY-TRUST-ZONES.md`](EPIC-0.7.2-POLICY-TRUST-ZONES.md)
- [`docs/roadmap/0.7.0/EPIC-0.7.3-AUTHORIZED-SELECTION.md`](EPIC-0.7.3-AUTHORIZED-SELECTION.md)
- [`docs/roadmap/0.7.0/EPIC-0.7.4-EVIDENCE-PROJECTION.md`](EPIC-0.7.4-EVIDENCE-PROJECTION.md)
- [`docs/roadmap/0.7.0/EPIC-0.7.5-TIMELINE-RECONSTRUCTION.md`](EPIC-0.7.5-TIMELINE-RECONSTRUCTION.md)
- [`docs/roadmap/0.7.0/EPIC-0.7.8-DASHBOARD-INTEGRATION.md`](EPIC-0.7.8-DASHBOARD-INTEGRATION.md)
- [`docs/roadmap/0.7.6/ACCEPTANCE-0.7.6-SECURITY-RISKS.md`](../0.7.6/ACCEPTANCE-0.7.6-SECURITY-RISKS.md)
- [`docs/roadmap/0.7.7/AUDIT-0.7.7-ACCEPTANCE.md`](../0.7.7/AUDIT-0.7.7-ACCEPTANCE.md)

---

## 1. Executive Closure Verdict

The **TASK-0.7.0-P0A Provider-Input Release Enforcement Audit** (originally opened in PR #598 at `be98c1d5e799bccb28b3b831a6e2873e64895396`) identified that while binary zone-and-classification release gating (`ProviderInputRelease.refusalFor`) was enforced during `CandidateAuthorization`, pre-transport provider-specific data-release/minimization (`DENY` vs `ALLOW_RAW` vs `ALLOW_WITH_MINIMIZATION`), canonical-input projection (`providerBoundInput = projection(canonicalInput, selectedDeployment, effectivePolicy)`), fail-closed minimization enforcement across synchronous and streaming transport boundaries, and content-free provider-input release evidence did not exist.

Following the merge of **PRs #599 (P0-A1), #600 (P0-A2), #601 (P0-A3), and #602 (P0-A4)** into `release/0.7.0` at baseline commit `a71f237c33a011ff71f7bb53bb2b8a157aa5d080`:

> **Can an authorized provider receive input before the required provider-specific release/minimization decision has been successfully enforced?**
> **NO (VERIFIED_CLOSED).**

Every governed invocation (`ProviderGovernanceConfiguration != null && GovernedRunIdentity != null`) on both synchronous (`ProviderAttemptExecutor`) and streaming (`StreamingExecutionCoordinator`) execution paths must pass through `ProviderInputTransportGate.authorizeAndProject(...)` **after** `OperationInterceptor.interceptRequest(...)` and **immediately before** `provider.complete(...)` or `streamCapable.stream(...)`, re-evaluating the release decision and deriving an isolated `ModelRequest` projection on every retry attempt and every cross-deployment fallback transition.

### Principal Architectural Decision (P0-A5 Disposition)

```text
========================================================================================
TASK-0.7.0-P0A CLOSURE & P0-A5 DOWNSTREAM INTEGRATION VERDICT
========================================================================================
Baseline Commit (release/0.7.0):     a71f237c33a011ff71f7bb53bb2b8a157aa5d080
P0-A1 (Typed Release Decision):      VERIFIED_CLOSED (PR #599, merge 342b970c)
P0-A2 (Deterministic Projection):    VERIFIED_CLOSED (PR #600, merge 6ecaf657)
P0-A3 (Pre-Transport Enforcement):   VERIFIED_CLOSED (PR #601, merge 25bc0460)
P0-A4 (Safe Release Evidence):       VERIFIED_CLOSED (PR #602, merge a71f237c)
All 10 Original Audit Invariants:    10 / 10 VERIFIED_CLOSED
P0.6 Release Contract Compliance:    SATISFIED (Engine emits typed, safe release evidence)
P0.11 Release Contract Compliance:   SATISFIED ("where supported" qualifier + 0.7.4/0.7.5 bounds)
P0-A5 Downstream Projection Task:    NOT_REQUIRED (Optional post-0.7.0 enhancement only)
Dashboard 0.7.8a Inventory Verdict:  GO
Dashboard 0.7.8b-f Implementation:   GO
0.7.0 Release Readiness Verdict:     NO_GO (Pending Epic 0.7.8, Issue #551, & 0.7.1i promotion)
========================================================================================
```

---

## 2. Authoritative Baseline Record (Phase A)

### 2.1 Branch and Commit Provenance

- **Target branch:** `release/0.7.0`
- **Exact baseline SHA:** `a71f237c33a011ff71f7bb53bb2b8a157aa5d080`
- **Working branch:** `task/0.7.0-p0a-audit-closure`

### 2.2 Reconciled Pull Request Ledger (#598–#602)

| PR | Slice | Title | Branch | Head SHA | Merge Commit on `release/0.7.0` | Status |
|---|---|---|---|---|---|---|
| **#598** | **P0-A0** | `docs(audit): TASK-0.7.0-P0A provider-input release enforcement audit` | `task/0.7.0-p0-provider-input-release-audit` | `be98c1d5e799bccb28b3b831a6e2873e64895396` | *(Unmerged)* | **OPEN** (Superseded by this closure record) |
| **#599** | **P0-A1** | `feat(security): typed ProviderInputReleaseDecision contract (P0-A1)` | `task/0.7.0-p0-a1-release-decision-contract` | `162effe2298036a4c8ca2de1e77888d803447b22` | `342b970c0475d3a385ad726dfa7806c313a7e6ee` | **MERGED** (`2026-11-18T22:31:32Z`) |
| **#600** | **P0-A2** | `feat(security): deterministic fail-closed ProviderInputProjector (P0-A2)` | `task/0.7.0-p0-a2-provider-input-projection` | `5beccb9d61bfb396454eeaec32ce9fca99525886` | `6ecaf6572d35cee94d2282679bb5358ce0da37df` | **MERGED** (`2026-11-19T14:59:14Z`) |
| **#601** | **P0-A3** | `feat(engine): enforce pre-transport provider-input release and projection (P0-A3)` | `task/0.7.0-p0-a3-provider-input-enforcement` | `4dc2b104949d236d0bb0986852cb695e28bcfb08` | `25bc0460c0d1b28f9860824a2ce49828254105d7` | **MERGED** (`2026-11-20T16:20:07Z`) |
| **#602** | **P0-A4** | `feat(engine): safe provider-input release evidence (P0-A4)` | `task/0.7.0-p0-a4-provider-input-release-evidence` | `473a15f3c7f9d3778f886ac192ca5d9c318762c9` | `a71f237c33a011ff71f7bb53bb2b8a157aa5d080` | **MERGED** (`2026-11-30T15:08:04Z`) |

### 2.3 Documentation Drift Identified at Baseline

1. **[`docs/roadmap/0.7.0/README.md`](README.md):** The epic board table listed Epics `0.7.2`, `0.7.3`, `0.7.4`, and `0.7.5` as `⚪ Planned` and Epic `0.7.7` as `🟡 Implementation Complete; Cancellation Blocker Pending`, whereas their authoritative epic specs and closure records show `0.7.2` implemented (with P0-A1..A4 merged), `0.7.3` complete (`0.7.3h`), `0.7.4` implemented (`0.7.4h3`), `0.7.5` closed (`0.7.5h`, PR #552), and `0.7.7` accepted and closed (`AUDIT-0.7.7-ACCEPTANCE.md`, PRs #596/#597).
2. **[`docs/roadmap/0.7.0/EPIC-0.7.2-POLICY-TRUST-ZONES.md`](EPIC-0.7.2-POLICY-TRUST-ZONES.md):** Listed status as `⚪ Planned` and did not yet record the completed delivery ledger for `0.7.2b–e` plus `P0-A1..A4`.
3. **[`docs/roadmap/0.7.0/PROMOTION-BLOCKERS.md`](PROMOTION-BLOCKERS.md) (§"0.7.2 delivered — adds no promotion blocker", lines 127–131):** Contained a historical note stating that *"The deferred half of the epic's criteria (provider-input minimization and the provider-bound projection, typed evidence/reasons, and enforcement of 'release before invocation') belongs with 0.7.3 authorized selection"*, which has now been superseded and closed by PRs #599–#602.

---

## 3. Historical Preservation of Original P0-A Audit Findings (PR #598)

To preserve the complete audit trail without requiring PR #598 to be merged as a separate, outdated "OPEN" gap report, the original findings from `be98c1d5e799bccb28b3b831a6e2873e64895396` (`TASK-0.7.0-P0A-PROVIDER-INPUT-RELEASE-AUDIT.md`) are preserved here verbatim in summary form and reconciled in Section 4:

1. **Pre-P0-A Synchronous Path Gap:** `ProviderExecutionCoordinator.governedCandidateSet` invoked `CandidateAuthorization` (which checked `ProviderInputRelease.refusalFor(workloadZone, classification, candidate.deployment.trustZone.category)`), and `ProviderAttemptExecutor.execute` ran `operationInterceptor.interceptRequest`, `authorizationService.authorize`, `beforeProviderInvocation`, and `requireVisionSupport` before calling `provider.complete(...)`, with `responseSanitizer.sanitize(...)` running on `DlpContentType.MODEL_OUTPUT` only. No per-deployment release decision (`DENY | ALLOW_RAW | ALLOW_WITH_MINIMIZATION`) or input projection ran before `provider.complete(...)`.
2. **Pre-P0-A Streaming Path Gap:** `StreamingExecutionCoordinator.execute` constructed `GovernedProviderEnvelope` and in `executeStreamingRoute` / `collectStreamingRoute` ran `operationInterceptor.interceptRequest` and immediately invoked `streamCapable.stream(request)` without a pre-transport release or minimization gate.
3. **Pre-P0-A Input Construction & DLP Gap:** `OperationDefinition.toRequest` applied optional `promptSanitizer` prior to provider selection without deployment, trust-zone, or policy awareness, and `RuleBasedDlpInterceptor` supported only `MODEL_OUTPUT` and `TOOL_RESULT`.
4. **Original 10-Invariant Assessment (at `be98c1d5`):**
   - Invariants 1 (Classification before eligibility) & 10 (No silent downgrade to legacy path): `VERIFIED`
   - Invariants 2, 3, 5, 6, 8, 9: `PARTIAL`
   - Invariants 4 (Minimization produces provider-specific representation) & 7 (Failed required inspection/minimization prevents invocation): `MISSING`
5. **Original 4-Slice Remediation Plan:** P0-A1 (Decision contract), P0-A2 (Projector), P0-A3 (Sync & streaming transport gate), P0-A4 (Safe content-free release evidence).

---

## 4. Requirements-to-Evidence Traceability Matrix (Phase B)

| ID | Original P0-A Invariant & Audit Finding | Implementation PR(s) | Production Classes & Methods | Test Classes & Methods | Qualification Evidence & Remaining Limitations | Closure Verdict |
|---|---|---|---|---|---|---|
| **INV-01** | **Classification occurs before provider eligibility is finalized.** *(Original: VERIFIED)* | Pre-existing (`0.7.2c1`, `0.7.3h`) | `WorkloadGovernanceResolver.resolve` (`WorkloadGovernanceResolver.kt`); `ProviderExecutionCoordinator.governedCandidateSet` (`ProviderExecutionCoordinator.kt#L350-L435`); `governProviderExecution` (`GovernedProviderEnvelope.kt#L129-L196`) | `WorkloadGovernanceResolverTest` (15 tests); `ProviderGovernedExecutionPathTest`; `StreamingExecutionCoordinatorTest` | Classification is resolved from `ExecutionSecurityContext` before `CandidateAuthorization.authorizedSet` is computed on both sync and streaming paths. Refused classification throws non-retryable `ProviderException` before any candidate is authorized. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-02** | **Provider authorization and data-release authorization are distinct.** *(Original: PARTIAL — only binary `refusalFor` existed inside `CandidateAuthorization`)* | **PR #599** (P0-A1), **PR #601** (P0-A3) | `ProviderInputRelease.decide` (`ProviderInputRelease.kt#L95-L129`); `ProviderInputReleaseDecision` (`AllowRaw`, `AllowWithMinimization`, `Deny`); `CandidateAuthorization.releaseDecisionFor` (`CandidateAuthorization.kt#L238-L250`); `ProviderInputTransportGate.authorizeAndProject` (`ProviderInputTransportGate.kt#L36-L89`) | `ProviderInputReleaseTest`: `two deployments with different obligations produce deny, allow raw, and allow with minimization`; `CandidateAuthorizationTest`; `ProviderInputTransportGateTest` | Candidate authorization determines whether a route enters `AuthorizedCandidates`; `ProviderInputRelease.decide` separately evaluates `ProviderMinimizationPolicy` at the pre-transport gate per selected deployment to produce `AllowRaw`, `AllowWithMinimization(obligations)`, or `Deny(refusal)`. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-03** | **Every supported governed invocation requires an explicit data-release result.** *(Original: PARTIAL — no typed outcome required before transport)* | **PR #599** (P0-A1), **PR #601** (P0-A3) | `ProviderInputRelease.decide` (`ProviderInputRelease.kt#L95-L153`); `ProviderRoutingConfiguration.withMinimization` (`ProviderRoutingConfiguration.kt#L112-L133`); `ProviderGovernanceConfiguration.from` (`ProviderGovernanceConfiguration.kt#L41-L63`) | `ProviderInputReleaseTest`: `missing policy facts, omitted minimization policy, and cross-deployment reuse fail closed`; `ProviderInputTransportGateTest`: `production configuration without minimization policy fails closed`, `production configuration withMinimization projects secret and copy reverts to default-deny` | Default `ProviderMinimizationPolicy` in `ProviderInputRelease`, `ProviderRoutingConfiguration`, and `ProviderGovernanceConfiguration` returns `MinimizationRequirement.MissingOrDenied`, which `decide()` maps to `Deny(MISSING_RELEASE_POLICY)`. Even `.copy(...)` on `ProviderRoutingConfiguration` reverts to fail-closed default unless `.withMinimization(...)` is explicitly configured. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-04** | **Required minimization/redaction produces a provider-specific representation.** *(Original: MISSING)* | **PR #600** (P0-A2) | `ProviderInputProjector.project` (`ProviderInputProjector.kt#L27-L58`); `projectWithMinimization` (`#L60-L93`); `runMinimization` (`#L102-L143`); `projectMessage` (`#L145-L191`); `projectToolDefinition` (`#L193-L205`) | `ProviderInputProjectorTest`: `configured redaction removes sensitive canaries across messages, tool calls, and schemas` | Derives a deployment-bound `ModelRequest` applying configured `ObligationMinimizer`s in deterministic enum-ordinal order (`decision.obligations.sortedBy { it.ordinal }`) across `Message.content`, `ContentPart.TextPart`, `ToolCall.argumentsJson`, `ToolDefinition.description`, and `ToolDefinition.inputSchemaJson`. Limitation: Binary/image parts under mandatory minimization fail closed (`UNSUPPORTED_CONTENT_PART`). | **`VERIFIED_CLOSED`** |
| **INV-05** | **Canonical input remains unchanged.** *(Original: PARTIAL — untested under projection)* | **PR #600** (P0-A2), **PR #601** (P0-A3) | `ProviderInputProjector.isolateRequest` (`ProviderInputProjector.kt#L248-L280`); `runMinimization` (`#L122-L126`, unmodifiable lists and defensive byte-array copies) | `ProviderInputProjectorTest`: `allow raw produces isolated representation without minimization`, `configured redaction removes sensitive canaries across messages, tool calls, and schemas` | `AllowRaw` deep-copies messages, content parts (including `ImagePart.data.copyOf()`), tool calls, and tool definitions into unmodifiable collections; `AllowWithMinimization` constructs new `Message`, `ToolCall`, `ToolDefinition`, and `ModelRequest` instances while leaving `canonicalInput` untouched. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-06** | **A changed provider deployment triggers a new release decision and projection.** *(Original: PARTIAL — no per-attempt or per-fallback recomputation)* | **PR #600** (P0-A2), **PR #601** (P0-A3), **PR #602** (P0-A4) | `ProviderInputRelease.decide` (`expectedDeploymentId` check, `#L102-L109`); `ProviderInputProjector.project` (`decision.deploymentId != selectedDeployment.deploymentId` check, `#L41-L46`, `#L68-L73`); `ProviderExecutionCoordinator.releaseEnforcementFor` (`#L440-L452`); `StreamingGovernedWalk.kt` (`#L125-L132`) | `ProviderInputReleaseTest`: `missing policy facts, omitted minimization policy, and cross-deployment reuse fail closed`; `ProviderInputProjectorTest`: `cross-deployment decision reuse is rejected`; `ProviderInputTransportGateTest`: `sync retry reevaluates release policy and projection on every attempt`, `sync cross-deployment fallback projects independently for fallback deployment`, `sync cross-deployment fallback denial makes zero fallback provider calls`; `StreamingExecutionCoordinatorTest`: `streaming startup retry re-evaluates release policy and projection on every attempt`, `streaming cross-deployment fallback projects independently for fallback deployment`, `streaming cross-deployment fallback denial makes zero fallback stream calls` | Both sync and streaming coordinators bind `releaseEnforcement` to the specific selected `ProviderCandidate.deployment` and invoke it inside the per-attempt execution loop. Every retry and every fallback route re-runs `ProviderInputTransportGate.authorizeAndProject` for that attempt's deployment. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-07** | **Failed required inspection or minimization prevents invocation.** *(Original: MISSING)* | **PR #600** (P0-A2), **PR #601** (P0-A3) | `ProviderInputProjector` (`MISSING_OBLIGATION_HANDLER`, `UNSUPPORTED_CONTENT_PART`, `TRANSFORMATION_FAILED`, `ensureIdentifierSafe`, `validateJson`, `assertJsonStructurePreserved`, `check(outcome.inspectionCompleted)`); `ProviderInputTransportGate.authorizeAndProject` (throws `ProviderInputReleaseException`); `ProviderFallbackPolicy.kt` (`ProviderInputReleaseException -> Stop`) | `ProviderInputProjectorTest`: `missing minimizer or unsupported obligation refuses projection without downgrade`, `inspection exception fails closed without exposing sensitive values`, `mixed text and image content fails closed under mandatory minimization`, `incomplete inspection fails closed`, `empty, scalar, trailing-token, dropped-key, blank-to-nonblank, or malformed json fails closed`, `sensitive canaries in tool or message identifiers fail closed`, `nested json schema key removal fails closed`; `ProviderInputTransportGateTest`: `sync coordinator missing policy makes zero provider calls without retry or breaker poisoning`; `StreamingExecutionCoordinatorTest`: `streaming missing minimization policy makes zero stream calls and zero emitted tokens` | Any missing obligation handler, image/binary content part under minimization, thrown exception (except `CancellationException`, which is rethrown unmodified), `inspectionCompleted == false`, JSON structure/key corruption, identifier redaction, or count overflow returns `ProviderInputProjectionResult.Refused` and throws `ProviderInputReleaseException` before provider transport, with neutral circuit-breaker disposition (`onAbandoned`). Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-08** | **Safe evidence records release outcomes without leaking sensitive values.** *(Original: PARTIAL — no provider-input release evidence)* | **PR #602** (P0-A4) | `ProviderInputReleaseEvidence`, `ProviderInputReleaseOutcome` (`RAW_PERMITTED`, `MINIMIZED`, `DENIED`), `ProviderInputReleaseProvenance` (`TRAMAI_ENFORCED`), `ProviderInputReleaseEvidenceRecorder` (`ProviderInputReleaseEvidence.kt`); `ProviderInputTransportGate.recordDenied` & `recordEvidence` (`ProviderInputTransportGate.kt#L91-L136`); `TramaiEngine` constructor (`TramaiEngine.kt#L355-L390`) | `ProviderInputReleaseEvidenceTest` (6 tests): `permitted raw release records RAW_PERMITTED evidence with zero redactions`, `required minimization records MINIMIZED evidence without secret canary`, `denied release records DENIED evidence with safe reason code`, `retry and fallback record separate evidence per evaluated attempt and deployment`, `evidence recorder failure propagates and blocks transport`, `public TramaiEngine construction delivers release evidence to configured recorder`; `ProviderInputTransportGateTest`: `sync coordinator records correlated safe release evidence`; `StreamingExecutionCoordinatorTest`: `streaming coordinator records correlated safe release evidence` | `ProviderInputReleaseEvidence` carries only safe identifiers and metrics (`workloadId`, `runId`, `selectedDeploymentId`, `outcome`, `reasonCode`, `redactionCount`, `attempt`, `provenance`). Neither raw sensitive values nor replacement tokens appear in `ProviderInputReleaseEvidence`, `MinimizationOutcome.toString()`, or `ProviderInputProjectionResult.toString()`. Limitation: In-memory callback sink by default; see Section 6 for downstream surface analysis. | **`VERIFIED_CLOSED`** |
| **INV-09** | **Neither synchronous nor streaming execution can bypass the release decision.** *(Original: PARTIAL — both bypassed pre-transport release/minimization)* | **PR #601** (P0-A3), **PR #602** (P0-A4) | `ProviderAttemptExecutor.execute` (`ProviderAttemptExecutor.kt#L97-L98`, post-`interceptRequest` in `startAttempt` `#L225`); `StreamingExecutionCoordinator.collectStreamingRoute` (`StreamingExecutionCoordinator.kt#L416-L437`, post-`interceptRequest` `#L416`); `InvocationExecutionCoordinator.providerGovernance` (`InvocationExecutionCoordinator.kt#L116-L121`) | `ProviderInputTransportGateTest`: `sync coordinator projects interceptor-injected secret before provider complete`, `sync governed configuration with admitted run identity cannot bypass release enforcement`; `StreamingExecutionCoordinatorTest`: `streaming interceptor-injected secret is redacted before streamCapable stream` | On both sync and streaming paths, `enforceRelease` / `enforceStreamingRelease` executes after `operationInterceptor.interceptRequest(...)` and before `callProvider(...)` / `collectStreamingRouteChunks(...)`. Even secrets injected late by an `OperationInterceptor` are projected before reaching the provider. Limitation: none. | **`VERIFIED_CLOSED`** |
| **INV-10** | **Governed execution cannot silently downgrade to an ungoverned path.** *(Original: VERIFIED)* | Pre-existing (`0.7.3h`), strengthened in **PR #601** (P0-A3) | `ProviderExecutionCoordinator.execute` (`ProviderExecutionCoordinator.kt#L181-L185`); `StreamingExecutionCoordinator.execute` (`StreamingExecutionCoordinator.kt#L164`); `ProviderFallbackPolicy.decide` (`ProviderFallbackPolicy.kt`) | `ProviderGovernedExecutionPathTest`; `ProviderInputTransportGateTest`: `sync governed configuration with admitted run identity cannot bypass release enforcement`; `StreamingExecutionCoordinatorTest`: `a governed streaming execution with a missing required fact fails closed` | Once a governed topology and `GovernedRunIdentity` are present, any missing fact or release refusal throws a terminal exception (`ProviderException` or `ProviderInputReleaseException`) and never falls back to `executeLegacy`. Limitation: none. | **`VERIFIED_CLOSED`** |

---

## 5. Detailed Verification of P0-A1 through P0-A4 (Phase B)

### 5.1 P0-A1 — Typed Release Decision (`tramai-security`, PR #599)

- **Decision Vocabulary:** `ProviderInputReleaseDecision` (`tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputRelease.kt#L216-L256`) is a sealed interface with three exhaustive outcomes:
  1. `AllowRaw(override val deploymentId: String)`
  2. `AllowWithMinimization(override val deploymentId: String, obligations: Set<MinimizationObligation>)` — enforces `obligations.isNotEmpty()` on construction and wraps `obligations` in `Collections.unmodifiableSet(obligations.toSet())` so caller mutation of the input set cannot strip obligations after construction.
  3. `Deny(override val deploymentId: String?, val refusal: ReleaseRefusal)` — where `ReleaseRefusal` enumerates `ZONE_PAIR_NOT_ALLOWED`, `CLASSIFICATION_ZONE_NOT_PERMITTED`, `MISSING_RELEASE_POLICY`, and `INCONSISTENT_DEPLOYMENT_IDENTITY`.
- **Fail-Closed Semantics & Policy Authority:** `ProviderInputRelease.decide(workloadZone, classification, deployment, expectedDeploymentId)` (`#L95-L129`):
  - Refuses with `INCONSISTENT_DEPLOYMENT_IDENTITY` if `deployment == null`, `expectedDeploymentId.isNullOrBlank()`, or `deployment.deploymentId != expectedDeploymentId`.
  - Refuses with `MISSING_RELEASE_POLICY` if `workloadZone == null` or `classification == null`.
  - Evaluates `refusalFor(workloadZone, classification, deployment.trustZone.category)` against `TrustZonePolicy` and `ClassificationRoutingRule.allowedZones` (deliberately ignoring `allowedFallbackZones`).
  - Delegates to `minimizationPolicy.resolve(classification, deployment)`, whose default implementation returns `MinimizationRequirement.MissingOrDenied` (`Deny(MISSING_RELEASE_POLICY)`).
- **Verdict:** **`VERIFIED_CLOSED`**.

### 5.2 P0-A2 — Deterministic Provider-Input Projection (`tramai-security`, PR #600)

- **Deterministic Execution:** `ProviderInputProjector` (`tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputProjector.kt#L18-L281`) sorts required obligations by `MinimizationObligation.ordinal` (`#L65`) and applies each registered `ObligationMinimizer` sequentially.
- **Comprehensive Structural Coverage:** Under `AllowWithMinimization`, `ProviderInputProjector` inspects and transforms:
  - `Message.content` (when non-empty)
  - `Message.contentParts` (`ContentPart.TextPart`)
  - `Message.toolCallId` (via `ensureIdentifierSafe` — fails closed if a minimizer would redact or alter the identifier)
  - `Message.toolCalls` (`id` and `name` via `ensureIdentifierSafe`; `argumentsJson` via `applyMinimizers` + strict Jackson tree structural equivalence `validateJson`)
  - `ModelRequest.tools` (`ToolDefinition.name` via `ensureIdentifierSafe`; `description` via `applyMinimizers`; `inputSchemaJson` via `applyMinimizers` + `validateJson`)
- **Fail-Closed Guarantees:**
  - `Deny` decision -> `ProviderInputProjectionResult.Refused(RELEASE_DENIED)`.
  - `decision.deploymentId != selectedDeployment.deploymentId` -> `Refused(DEPLOYMENT_MISMATCH)`.
  - Any required `MinimizationObligation` missing from `minimizers` -> `Refused(MISSING_OBLIGATION_HANDLER)`.
  - Presence of `ContentPart.ImagePart` or `ContentPart.ImageUrlContent` under `AllowWithMinimization` -> `Refused(UNSUPPORTED_CONTENT_PART)`.
  - Minimizer returning `inspectionCompleted == false`, throwing any non-cancellation `Exception`, corrupting JSON syntax/node types/object keys/array lengths (`DeserializationFeature.FAIL_ON_TRAILING_TOKENS` + recursive `assertJsonStructurePreserved`), redacting a protocol identifier, or overflowing `Math.addExact` -> `Refused(TRANSFORMATION_FAILED)`.
  - `CancellationException` is rethrown directly (`#L136-L137`) to preserve structured concurrency cancellation safety.
- **Content-Free Diagnostics:** `MinimizationOutcome.toString()` and `ProviderInputProjectionResult.Projected.toString()` omit `minimizedText` and `providerBoundRequest`.
- **Verdict:** **`VERIFIED_CLOSED`**.

### 5.3 P0-A3 — Pre-Transport Enforcement (`tramai-engine` & `tramai-security`, PR #601)

- **Synchronous Transport Boundary (`ProviderAttemptExecutor.kt#L85-L151`):**
  - `startAttempt(request)` (`#L216-L248`) runs `operationInterceptor.interceptRequest(context, request.request.messages)` and `authorizationService.authorize(...)`.
  - Inside the `try` block, after `beforeProviderInvocation` and `requireVisionSupport`, line 97 executes:
    `val releasedRequest = enforceRelease(request, attempt.request, attempt.context.attempt)`
  - Only `releasedAttempt = attempt.copy(request = releasedRequest)` is passed to `recordingObservation(...)` (line 99) and `callProvider(...)` (line 100).
  - If `ProviderInputReleaseException` is thrown (line 112), `observation.onCallCompleted(parseSuccess = null)` and `circuitBreaker.onAbandoned(request.permit)` are invoked (neutral breaker disposition, no retry, no attempt observation recorded in `AttemptObservationStore`).
- **Streaming Transport Boundary (`StreamingExecutionCoordinator.kt#L405-L448`):**
  - `collectStreamingRoute` runs `operationInterceptor.interceptRequest(callContext, request.messages)` (line 416).
  - Line 434 executes `val releasedRequest = enforceStreamingRelease(call, interceptedRequest, callContext.attempt)` immediately before `collectStreamingRouteChunks(streamCapable, releasedRequest, ...)` (line 435).
  - If `ProviderInputReleaseException` is thrown (line 444), `observation.onCallCompleted(parseSuccess = null)` and `circuitBreaker.onAbandoned(permit)` run and the exception propagates before any stream call or chunk emission.
- **Retry & Fallback Fencing:**
  - `ProviderFallbackPolicy` (`ProviderFallbackPolicy.kt`) classifies `ProviderInputReleaseException` as non-retryable (`Stop`), while retryable provider/transport failures (`ProviderException(retryable = true)`, `TimeoutException`, `CircuitBreakerOpenException`) that advance to a retry or fallback candidate re-invoke `releaseEnforcement` bound to the new candidate's `ProviderDeployment`.
- **Verdict:** **`VERIFIED_CLOSED`**.

### 5.4 P0-A4 — Content-Free Evidence (`tramai-engine`, PR #602)

- **Evidence Contract (`ProviderInputReleaseEvidence.kt`):**
  - Public types in `dev.tramai.engine.provider`: `ProviderInputReleaseOutcome` (`RAW_PERMITTED`, `MINIMIZED`, `DENIED`), `ProviderInputReleaseProvenance` (`TRAMAI_ENFORCED`), `ProviderInputReleaseEvidence`, and `fun interface ProviderInputReleaseEvidenceRecorder`.
  - Fields: `workloadId: String?`, `runId: String?`, `selectedDeploymentId: String`, `outcome: ProviderInputReleaseOutcome`, `reasonCode: String?`, `redactionCount: Int?`, `attempt: Int?`, `provenance: ProviderInputReleaseProvenance = TRAMAI_ENFORCED`.
- **Public Composition & Fail-Closed Delivery:**
  - `TramaiEngine` exposes a public constructor accepting `releaseEvidenceRecorder: ProviderInputReleaseEvidenceRecorder` (`TramaiEngine.kt#L355-L390`), wired through `EngineComponentFactory` -> `SecurityComponents` -> `InvocationExecutionCoordinator.providerGovernance` -> `ProviderInputTransportGate`.
  - `ProviderInputTransportGate` invokes `evidenceRecorder.record(...)` synchronously on every release evaluation (`RAW_PERMITTED`, `MINIMIZED`, and `DENIED`). If the recorder throws, the exception propagates and blocks provider transport (`ProviderInputReleaseEvidenceTest`: `evidence recorder failure propagates and blocks transport`).
- **Verdict:** **`VERIFIED_CLOSED`**.

---

## 6. Downstream Integration Assessment (Phase C)

### 6.1 End-to-End Evidence Flow Trace in Current Repository (`a71f237c`)

Tracing every evidence pipeline from emission to consumption across the codebase establishes that TramAI 0.7.0 maintains **four distinct, non-interchangeable evidence/observation pipelines**:

```text
Pipeline 1 — Authoritative Audit Stream & 0.7.4 Governance Read Model:
  PolicyEnforcementHelper / GovernedToolCallback / DlpRedaction / ApprovalLifecycle
    → AuditEngine.emit(AuditEmission)
    → AuditStore (InMemoryAuditStore / FileAuditStore / JdbcAuditStore) [Durable Hash-Chained Stream]
    → AuditBackedGovernanceDecisionFactSource (recognizes DecisionKind: POLICY_DECISION, TOOL_PERMISSION;
        recognizes non-decisions: DLP_MODEL_OUTPUT, DLP_TOOL_RESULT, APPROVAL_*;
        declares PROVIDER_ROUTE as FactAuthority.NOT_PRODUCED)
    → GovernanceProjectionReader / GovernanceProjectionMaterializer
    → JdbcGovernanceProjectionStore (V1__governance_projection_read_model.sql) [Materialized Read Model]
    → GovernanceQueryService.query(GovernanceQueryRequest) [0.7.4e Headless Query API]
    → GovernanceExposureMapper / GovernanceTelemetryExporter [0.7.4f Safe OTEL Mapping]

Pipeline 2 — 0.7.5 Model Attempt Observation, Timeline & Reconstruction:
  ProviderAttemptExecutor.recordingObservation (non-streaming, post-release gate)
    → AttemptRecordingObserver
    → AttemptObservationStore (InMemory / JdbcModelAttemptObservationStore) [Durable Telemetry Store]
    → SemanticTimelineQuery.timeline(TimelineRequest) [0.7.5c — joins AttemptObservationStore + GovernanceQueryService]
    → EvidenceBackedReconstructor.reconstruct(...) [0.7.5e — wraps SemanticTimeline + HistoricalConfigurationSource]

Pipeline 3 — Sovereign Runtime Evidence Bundle Export (runtime-evidence.v1):
  PolicyDecisionRuntimeEvidenceExporter / ToolPermissionRuntimeEvidenceExporter /
  ApprovalDecisionRuntimeEvidenceExporter / ProviderRoutingRuntimeEvidenceExporter /
  GovernanceDecisionEnvelope.toRuntimeEvidenceRecord
    → RuntimeEvidenceContractValidator (closed schema: policy.decision, approval.decision,
        provider.route, tool.permission, governance.decision)
    → RuntimeEvidenceBundleWriter (writes JSONL files into runtime-evidence/)

Pipeline 4 — P0-A4 Provider-Input Release Evidence Recorder:
  ProviderAttemptExecutor / StreamingExecutionCoordinator
    → GovernedReleaseContext.enforce(...)
    → ProviderInputTransportGate.authorizeAndProject(...)
    → ProviderInputReleaseEvidenceRecorder.record(ProviderInputReleaseEvidence) [Synchronous In-Process Callback]
```

### 6.2 Distinction Across Evidence Capabilities

| Capability | Current Status for `ProviderInputReleaseEvidence` | Mechanism |
|---|---|---|
| **1. Evidence generation** | **IMPLEMENTED (`tramai-engine`)** | `ProviderInputTransportGate` constructs `ProviderInputReleaseEvidence` on every governed attempt (sync and streaming). |
| **2. Evidence recording** | **IMPLEMENTED (`tramai-engine`)** | Delivered synchronously to `ProviderInputReleaseEvidenceRecorder` (fail-closed: recorder exception aborts transport). |
| **3. Durable persistence** | **CALLER-SUPPLIED / NOT BUILT-IN** | No `AuditEvent` is emitted to `AuditStore`, and no dedicated JDBC table exists for `ProviderInputReleaseEvidence`. Applications can persist records by supplying a custom `ProviderInputReleaseEvidenceRecorder`. |
| **4. Governance projection** | **NOT PROJECTED (`tramai-security`)** | `DecisionKind` (`GovernanceQueryContract.kt#L195-L201`) has 3 values (`POLICY_DECISION`, `TOOL_PERMISSION`, `PROVIDER_ROUTE`). Even if release events were written to `AuditStore`, `AuditBackedGovernanceDecisionFactSource` (`#L180-L203`) would classify an unrecognized enforcement point as `EventOutcome.UNCLASSIFIED`, downgrading stream decision completeness to `Completeness.UNKNOWN`. |
| **5. Authorized querying** | **NOT IN `GovernanceQueryService`** | `GovernanceProjectionView` exposes `registration`, `declaredRunIdentity`, `decisions` (the 3 `DecisionKind`s), and `telemetry`. |
| **6. Timeline presentation** | **NOT IN `SemanticTimeline`** | `SemanticTimeline` (`SemanticTimeline.kt#L192-L216`) joins `GovernanceSection` (from `GovernanceQueryService`) and `invocations: List<InvocationTimeline>` (from `AttemptObservationStore`). Denied release attempts occur *before* `recordingObservation` (`ProviderAttemptExecutor.kt#L97-L99`), so refused release attempts intentionally produce no `ModelAttemptObservation`. |
| **7. Evidence reconstruction** | **NOT IN `ReconstructionResult`** | `EvidenceBackedReconstructor` wraps `SemanticTimeline` and `HistoricalConfigurationReference`. |

### 6.3 Surface-by-Surface Normative Assessment

| Surface | Normative Requirement Reference | Existing Implementation & Qualification Evidence | Identified Gap (If Any) | Security & Authority Implications | Release-Blocking Status |
|---|---|---|---|---|---|
| **1. Evidence recorder** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.2 (*"Safe evidence may record rule/reason identifiers, counts, digests, or equivalent non-sensitive metadata, but must not persist raw matched sensitive values"*), §P0.6 (*"The runtime emits typed evidence sufficient to explain supported decisions, including where applicable: ... provider-input data-release/minimization outcome and safe rule/reason metadata"*); `EPIC-0.7.2` (*"emit safe typed evidence for provider-input release/minimization without persisting raw matched sensitive values"*) | `ProviderInputReleaseEvidence`, `ProviderInputReleaseEvidenceRecorder`, `ProviderInputTransportGate`, `TramaiEngine` public constructor (`PR #602`). Qualified by `ProviderInputReleaseEvidenceTest` (6 tests), `ProviderInputTransportGateTest` (9 tests), `StreamingExecutionCoordinatorTest` (6 tests). | None at the runtime emission/recording boundary. Note: `TramaiEngine`'s 31-parameter full constructor does not yet include a `releaseEvidenceRecorder` parameter (a 3-parameter public constructor `(providerRegistry, policyEngine, releaseEvidenceRecorder)` was added to preserve existing JVM binary compatibility). | Fail-closed synchronous invocation before provider transport ensures a broken or rejecting evidence sink prevents data release. Content-free fields guarantee zero sensitive payload leakage. | **NON-BLOCKING (SATISFIED)** |
| **2. Governance read model** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.7 (*"Authoritative runtime state/events project into a stable read model"*); `EPIC-0.7.4` (`CHECKPOINT-0.7.4b`, `TASK-0.7.4d`, `TASK-0.7.4h3`) | `GovernanceProjectionSnapshot`, `JdbcGovernanceProjectionStore` (`V1__governance_projection_read_model.sql`), `AuditBackedGovernanceDecisionFactSource`. Qualified and closed in `TASK-0.7.4h3` (262 governance tests). | `GovernanceProjection` models only `POLICY_DECISION`, `TOOL_PERMISSION`, and `PROVIDER_ROUTE` (`NOT_PRODUCED`). Neither `CandidateAuthorization` (`0.7.3f`) nor `ProviderInputReleaseEvidence` (`P0-A4`) is projected into `JdbcGovernanceProjectionStore`. | Epic 0.7.4 explicitly established that `PROVIDER_ROUTE` has no live audit producer (`FactAuthority.NOT_PRODUCED`, `0.7.4b6-G4`) and closed with `governance-classification.v1` and `V1__governance_projection_read_model.sql` frozen. Forcing per-attempt release outcomes into the run-level latest-decision fold (`GovernanceDecisionFold`) would conflate per-attempt transport projections with run-level policy authorization records. | **NON-BLOCKING (OUTSIDE FROZEN 0.7.4 SCHEMA)** |
| **3. Headless query API** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.7; `EPIC-0.7.4` (`TASK-0.7.4e`) | `GovernanceQueryService`, `GovernanceProjectionView`, `GovernanceDecisionFact` (`GovernanceQueryContract.kt`, `GovernanceQueryView.kt`). Qualified in `TASK-0.7.4e` and `0.7.4g`. | `GovernanceProjectionView` does not expose `ProviderInputReleaseEvidence`. | `GovernanceQueryService` is a read-only view over `JdbcGovernanceProjectionStore`. Adding release outcomes would require a public API change in `:tramai-security`, a Flyway schema change, and a `classificationRevision` bump, invalidating existing snapshots. | **NON-BLOCKING (NOT REQUIRED BY 0.7.4e)** |
| **4. Execution timeline** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.8 (*"A governed run is rendered as a typed governance timeline rather than a flat log"*); `EPIC-0.7.5` (`qualification.md` §4) | `SemanticTimelineQuery`, `SemanticTimeline`, `InvocationTimeline`, `ModelAttemptObservation` (`SemanticTimeline.kt`). Qualified and closed in `0.7.5h` (PR #552). | `SemanticTimeline` joins `GovernanceQueryService` and `AttemptObservationStore` (`ModelAttemptObservation` for non-streaming provider calls). It does not include `ProviderInputReleaseEvidence`. | Epic 0.7.5 (`qualification.md` §4 Criterion 1 & §8.3) explicitly scored timeline transition rendering as **PARTIAL** and closed the epic on the grounds that *"Routing, approval/control and tool transitions are not rendered as timeline events: no event log exists to read, which 0.7.5c recorded as deferred and 0.7.5d/e did not invent."* | **NON-BLOCKING (EXPLICITLY BOUNDED IN 0.7.5 CLOSURE)** |
| **5. Evidence reconstruction** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.10 (*"When required evidence exists, TramAI can reconstruct a historical governed run without invoking providers, tools, approvals, network actions, or workflow side effects"*); `EPIC-0.7.5` (`TASK-0.7.5d/e`) | `EvidenceBackedReconstructor`, `ReconstructionResult`, `ReconstructionLimitation` (`ReconstructionContract.kt`, `EvidenceBackedReconstructor.kt`). Qualified in `0.7.5e–h`. | `ReconstructionResult` wraps `SemanticTimeline` and `HistoricalConfigurationReference`; it does not reconstruct per-attempt provider-input projections. | `ROADMAP-0.7.0-RELEASE-CUT.md` §4 (lines 290–291) explicitly excludes *"policy simulation / decision preview, including preview of the provider-bound representation a deployment would receive"* and *"public deterministic policy replay"* (targeting 0.8.0). Re-running projections during reconstruction would also violate `reconstruction != re-execution`. | **NON-BLOCKING (EXCLUDED BY §4 / 0.8.0 SCOPE)** |
| **6. Dashboard 2.0** | `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.11 (*"Minimum supported surface: ... provider/model authorization and selection reasons where supported; provider-input data-release/minimization outcome where supported, using safe metadata only"*); `EPIC-0.7.8` | Not yet implemented (`Epic 0.7.8` is the next planned epic). | Headless control-plane query endpoints do not currently project `ProviderInputReleaseEvidence`; Note that `EPIC-0.7.8-DASHBOARD-INTEGRATION.md` (§Scope, §Tasks, §Acceptance criteria) does not list provider-input release/minimization as an Epic 0.7.8 deliverable, and `ROADMAP-0.7.0-RELEASE-CUT.md` §P0.11 explicitly qualifies the bullet with **"where supported"**. | Per `EPIC-0.7.8` core invariants, Dashboard 2.0 is strictly a consumer of existing headless contracts (`0.7.1`, `0.7.4`, `0.7.5`, `0.7.6`, `0.7.7`) and must never fabricate or reconstruct decisions not returned by those contracts. Where the headless projection reports `PROVIDER_ROUTE` as `NOT_PRODUCED` and omits per-attempt release evidence, Dashboard 2.0 truthfully reflects the headless read model's supported scope. | **NON-BLOCKING (COVERED BY "WHERE SUPPORTED" CLAUSE & EPIC 0.7.8 SPEC)** |
| **7. Evidence export (`runtime-evidence.v1`)** | `CHECKPOINT-0.7.4b-GOVERNANCE-EVIDENCE-SCHEMA-FREEZE.md`; `TASK-0.7.3f` (`GovernanceDecisionEnvelope`) | `RuntimeEvidenceRecord`, `RuntimeEvidenceContractValidator`, `RuntimeEvidenceBundleWriter` (`tramai-security/src/main/kotlin/dev/tramai/security/evidence/`). Frozen at `0.7.4b` (`1837a6b7`). | `runtime-evidence.v1` supports 5 closed families (`policy.decision`, `approval.decision`, `provider.route`, `tool.permission`, `governance.decision`). `CandidateAuthorizationDecision.NotAuthorized` (with `AuthorizationRefusal.INPUT_NOT_RELEASED`) exports via `GovernanceDecisionEnvelope` into `governance-decisions.jsonl`, while `ProviderInputReleaseEvidence` is not a `runtime-evidence.v1` family. | `CHECKPOINT-0.7.4b` froze `runtime-evidence.v1` with owner approval (`Disposition D1 ACCEPTED`). Adding a 6th JSONL family or mutating `ALLOWED_DECISION_KINDS` would break the frozen `runtime-evidence.v1` contract. | **NON-BLOCKING (SCHEMA FROZEN AT 0.7.4b)** |

### 6.4 Detailed Normative Compliance Assessment: P0.6 and P0.11

1. **Compliance with P0.6 (`ROADMAP-0.7.0-RELEASE-CUT.md` lines 136–152):**
   - **Normative Wording:** *"The runtime emits typed evidence sufficient to explain supported decisions, including where applicable: ... provider-input data-release/minimization outcome and safe rule/reason metadata ... Raw sensitive payloads and raw DLP/minimization matches remain excluded by default."*
   - **Assessment:** **SATISFIED.**
   - **Evidence:**
     - At the candidate-authorization stage (`0.7.3f`), `CandidateAuthorizationDecision.NotAuthorized(AuthorizationRefusal.INPUT_NOT_RELEASED)` binds to `GovernedRunIdentity` via `GovernanceDecisionEnvelope` and exports to `RuntimeEvidenceRecord` (`eventType = "governance.decision"`, `kind = "governance.authorization"`, `reasonCode = "INPUT_NOT_RELEASED"`).
     - At the pre-transport stage (`P0-A4`, PR #602), `ProviderInputTransportGate` emits typed `ProviderInputReleaseEvidence` carrying `workloadId`, `runId`, `selectedDeploymentId`, `outcome` (`RAW_PERMITTED`, `MINIMIZED`, `DENIED`), `reasonCode` (`ReleaseRefusal` or `ProjectionRefusal` enum name), `redactionCount`, `attempt`, and `provenance` (`TRAMAI_ENFORCED`), with zero raw sensitive payloads or raw DLP matches.
     - Note that P0.6 is distinct from P0.7 (*Control-plane projection and query API*). In TramAI 0.7.0, P0.6 is satisfied by the typed evidence models emitted by the runtime (`GovernanceDecisionEnvelope` in 0.7.3f and `ProviderInputReleaseEvidence` in P0-A4), neither of which is folded into the `AuditStore`-backed `JdbcGovernanceProjectionStore` (which 0.7.4c2/d/e scoped strictly to `AuditStore` events for `POLICY_DECISION` and `TOOL_PERMISSION`, while marking `PROVIDER_ROUTE` as `NOT_PRODUCED`).

2. **Compliance with P0.11 (`ROADMAP-0.7.0-RELEASE-CUT.md` lines 211–227) & Epic 0.7.8 (`EPIC-0.7.8-DASHBOARD-INTEGRATION.md`):**
   - **Normative Wording (P0.11):**
     ```text
     Minimum supported surface:
     - workload inventory/detail;
     - effective governance posture;
     - provider/model authorization and selection reasons where supported;
     - provider-input data-release/minimization outcome where supported, using safe metadata only;
     - semantic timeline;
     - approval/runtime state where applicable;
     - authorized lifecycle/control actions;
     - reconstruction/evidence availability.
     ```
   - **Normative Wording (`EPIC-0.7.8-DASHBOARD-INTEGRATION.md`):**
     - Scope (lines 12–23), Tasks `0.7.8a–h` (lines 37–46), and Acceptance Criteria (lines 58–69) specify that Dashboard 2.0 is a thin client over the headless contracts delivered in Epics `0.7.1`, `0.7.3`, `0.7.4`, `0.7.5`, `0.7.6`, and `0.7.7`.
     - `EPIC-0.7.5` §"Scope boundary and dashboard handoff" (line 90) explicitly states: *"0.7.5 owns durable/observed-source inventory, typed semantics, safe projection, historical query and reconstruction. 0.7.8 owns trace-tree/waterfall presentation, per-attempt details and optional model/usage summaries **only from those headless contracts**."*
   - **Assessment:** **SATISFIED.**
   - **Why the `"where supported"` qualifier in P0.11 is decisive:**
     - Notice that P0.11 uses the exact qualifier **"where supported"** on two bullets:
       1. *"provider/model authorization and selection reasons **where supported**"*
       2. *"provider-input data-release/minimization outcome **where supported**, using safe metadata only"*
     - In Epic 0.7.4 (`0.7.4b6-G4-PROVIDER-ROUTING-EVIDENCE.md`, `CHECKPOINT-0.7.4b`, `TASK-0.7.4h3`) and Epic 0.7.5 (`0.7.5h` acceptance matrix, Criterion 1 `PARTIAL`), the repository owner formally ratified that the durable `AuditStore` -> `JdbcGovernanceProjectionStore` -> `GovernanceQueryService` -> `SemanticTimelineQuery` pipeline projects `POLICY_DECISION` and `TOOL_PERMISSION` from `AuditStore` and observed `ModelAttemptObservation` rows from `AttemptObservationStore`, while `PROVIDER_ROUTE` has no live production producer in `AuditStore` (`FactAuthority.NOT_PRODUCED`).
     - Because `ProviderInputReleaseEvidence` is an engine-level per-attempt transport-gate record (analogous to `GovernanceDecisionEnvelope` in 0.7.3f and `provider.route` in 0.7.4b6), the headless `GovernanceQueryService` and `SemanticTimelineQuery` do not project it from `AuditStore`. Under P0.11's `"where supported"` clause and Epic 0.7.8's specification (*"UI displays structured reasons/evidence from control-plane contracts rather than recreating decisions"*), Dashboard 2.0 is required to render only what the shipped headless contracts support and report unsupported/unproduced families truthfully (e.g., `NOT_PRODUCED` / not instrumented), without reopening Epics 0.7.4 or 0.7.5.

### 6.5 Formal P0-A5 Disposition

**Disposition:** **`NOT_REQUIRED`**

**Rationale & Concrete Repository Evidence:**
1. **No Unmet 0.7.0 Release Requirement:**
   - `P0.2`, `P0.4`, `P0.5`, `P0.6`, and `P0.12` (provider-input release decision, deterministic fail-closed projection, canonical-input immutability, per-deployment retry/fallback recomputation, sync + streaming pre-transport enforcement, and safe content-free evidence emission) are fully implemented and verified by **PRs #599, #600, #601, and #602**.
   - `P0.11` explicitly qualifies *"provider-input data-release/minimization outcome where supported, using safe metadata only"*, and `EPIC-0.7.8-DASHBOARD-INTEGRATION.md` defines Dashboard 2.0 strictly over the existing 0.7.1, 0.7.4, 0.7.5, 0.7.6, and 0.7.7 headless APIs.
2. **Consistency with Ratified Epic 0.7.4 and Epic 0.7.5 Closure Boundaries:**
   - Epic 0.7.4 (`TASK-0.7.4h3`) and Epic 0.7.5 (`0.7.5h` / PR #552) are formally closed on `release/0.7.0`.
   - `CHECKPOINT-0.7.4b` froze `runtime-evidence.v1`, `TASK-0.7.4c3` froze `governance-classification.v1` over `AuditStore`, `TASK-0.7.4d` froze `V1__governance_projection_read_model.sql`, and `0.7.4b6-G4` ratified that engine-internal routing decisions are not live-wired into `AuditStore` (`TASK-0.7.4b7` remains an unscheduled follow-up).
   - Introducing a P0-A5 task to persist `ProviderInputReleaseEvidence` into `AuditStore` or `AttemptObservationStore` and project it through `GovernanceQueryService` and `SemanticTimelineQuery` would require reopening the frozen 0.7.4 projection schema (`V1__governance_projection_read_model.sql`), mutating `DecisionKind` and `governance-classification.v1`, and altering the closed 0.7.5 timeline contract—which Section 2 & Section 6 of this task's charter explicitly forbid when not required by an existing contractual gap (*"Do not introduce additional implementation tasks without evidence of an existing contractual gap. Do not reopen entire epics when a narrowly scoped supplementary qualification would suffice."*).
3. **Conditional Specification Rule (Phase 9 / AC-13):**
   - Per Phase 9: *"Only if P0-A5 is classified as required, produce a bounded implementation specification: `TASK-0.7.0-P0A5-PROVIDER-INPUT-EVIDENCE-PROJECTION.md` ... Do not create a new implementation specification if the evidence establishes that P0-A5 is unnecessary."*
   - Accordingly, `TASK-0.7.0-P0A5-PROVIDER-INPUT-EVIDENCE-PROJECTION.md` is **not** created.

---

## 7. Security and Authority Assessment (Phase D)

Reconciliation of the seven assessment invariants against the shipped implementation at `a71f237c33a011ff71f7bb53bb2b8a157aa5d080`:

| # | Architectural Invariant | Status on `release/0.7.0` | Concrete Mechanism & Verification Evidence |
|---|---|---|---|
| **SA-1** | **Governance projection does not become an execution authority.** | **PRESERVED (VERIFIED)** | `GovernanceProjectionReader`, `GovernanceProjectionMaterializer`, and `StoreBackedGovernanceQueryService` (`tramai-security/src/main/kotlin/dev/tramai/security/governance/`) are strictly read-only over `WorkloadControlPlaneQueries` and `AuditStore`. Pre-transport provider-input release authority resides exclusively in `ProviderInputTransportGate` (`tramai-engine`) using `ProviderInputRelease` and `ProviderInputProjector`. |
| **SA-2** | **Dashboard clients cannot grant or reinterpret provider-input release decisions.** | **PRESERVED (VERIFIED)** | `ProviderMinimizationPolicy` and `ObligationMinimizer`s are configured in `ProviderRoutingConfiguration.withMinimization(...)` on the server/engine side (`ProviderGovernanceConfiguration`). No HTTP/REST or query endpoint accepts caller-supplied release decisions or minimization overrides. |
| **SA-3** | **No original or projected provider-input content is exposed through evidence.** | **PRESERVED (VERIFIED)** | `ProviderInputReleaseEvidence` contains only `workloadId`, `runId`, `selectedDeploymentId`, `outcome`, `reasonCode`, `redactionCount`, `attempt`, and `provenance`. Verified by canary tests in `ProviderInputReleaseEvidenceTest` (`assertFalse(ev.toString().contains("sk-secret-12345"))` and `assertFalse(ev.toString().contains("[REDACTED]"))`). |
| **SA-4** | **Existing workload isolation and authorization remain intact.** | **PRESERVED (VERIFIED)** | `ProviderInputRelease.decide` binds `expectedDeploymentId` to `selectedDeployment.deploymentId` and requires `workloadZone` and `classification` resolved for `GovernedRunIdentity.deployment`. Cross-deployment decision or projection reuse is rejected (`ReleaseRefusal.INCONSISTENT_DEPLOYMENT_IDENTITY`, `ProjectionRefusal.DEPLOYMENT_MISMATCH`). |
| **SA-5** | **Historical records without evidence cannot be interpreted as successful raw release.** | **PRESERVED (VERIFIED)** | In 0.7.4 (`GovernanceProjection.kt`), absence of a record reports `FactAuthority.NOT_OBSERVED` or `NOT_PRODUCED` with `FactFreshness.ABSENT` and explicit `mustNotInfer` limits. In 0.7.5 (`ReconstructionContract.kt`), absence of observed attempts yields `ReconstructionLimitation.EXECUTION_NOT_ESTABLISHED`. |
| **SA-6** | **Missing, delayed or unavailable evidence is not represented as a successful enforcement outcome.** | **PRESERVED (VERIFIED)** | At the transport boundary, if `ProviderInputReleaseEvidenceRecorder.record(...)` throws or fails, `ProviderInputTransportGate.authorizeAndProject` aborts before `provider.complete` / `streamCapable.stream` is called (`ProviderInputReleaseEvidenceTest`: `evidence recorder failure propagates and blocks transport`). In 0.7.4/0.7.5 read models, missing or uninstrumented sources yield `NotMaterialized`, `UNINSTRUMENTED`, or `PARTIAL`/`UNSUPPORTED`. |
| **SA-7** | **Duplicate or replayed evidence cannot produce misleading governance history.** | **PRESERVED (VERIFIED)** | Each retry or fallback attempt increments the engine's `AttemptCounter` (`attempt = 0, 1, ...`) and records a distinct `ProviderInputReleaseEvidence` correlated to `(runId, selectedDeploymentId, attempt)`. In 0.7.4 (`GovernanceDecisionFold`) and 0.7.5 (`StoreBackedSemanticTimelineQuery`), duplicate sequence/attempt records are deduplicated with `duplicatesIgnored` counters. |

### Impact on Previously Accepted Security & Integration Claims

- **Epic 0.7.3 (`EPIC-0.7.3-AUTHORIZED-SELECTION.md`):** Unchanged and strengthened. Candidate authorization remains the outer envelope; `ProviderInputTransportGate` adds the inner pre-transport data-release/projection gate per selected deployment.
- **Epic 0.7.4 (`TASK-0.7.4h3-GOVERNANCE-EVIDENCE-INTEGRATION-CLOSURE.md`):** Unchanged. No change to `runtime-evidence.v1`, `AuditBackedGovernanceDecisionFactSource`, or `JdbcGovernanceProjectionStore`.
- **Epic 0.7.5 (`docs/roadmap/0.7.5/evidence/0.7.5h-integration-examples/qualification.md`):** Unchanged. Furthermore, because `ProviderAttemptExecutor.execute` runs `enforceRelease` (line 97) *before* `recordingObservation` (line 99), a provider call refused by `ProviderInputTransportGate` never records a false `ModelAttemptObservation` in `AttemptObservationStore`.
- **Epic 0.7.6 (`ACCEPTANCE-0.7.6-SECURITY-RISKS.md`) & Epic 0.7.7 (`AUDIT-0.7.7-ACCEPTANCE.md`):** Unchanged. No impact on OIDC/JWT operator control boundaries, approval decisions, or workflow cancellation fences.

---

## 8. Residual Risks and Limitations

1. **In-Process Callback Recorder Default (`ProviderInputReleaseEvidenceRecorder`):**
   - By default, `ProviderGovernanceConfiguration.releaseEvidenceRecorder` is a no-op consumer unless the application supplies a `ProviderInputReleaseEvidenceRecorder` via `TramaiEngine(providerRegistry, policyEngine, releaseEvidenceRecorder)`.
   - Applications requiring durable persistence of `ProviderInputReleaseEvidence` must supply a recorder implementation that writes to their durable store.
2. **Full `TramaiEngine` Constructor Overload:**
   - To preserve JVM binary compatibility with existing compiled callers, P0-A4 added a 3-parameter public constructor `TramaiEngine(providerRegistry, policyEngine, releaseEvidenceRecorder)` alongside the existing 31-parameter constructor (`TramaiEngine.kt#L286-L390`). Callers needing both custom approval/memory collaborators *and* a custom `releaseEvidenceRecorder` currently cannot pass `releaseEvidenceRecorder` to the 31-parameter constructor without an additional public constructor overload (non-blocking API ergonomic improvement).
3. **Multimodal / Binary Content Parts Under Minimization:**
   - `ProviderInputProjector` supports text minimization across message content, `ContentPart.TextPart`, tool call JSON arguments, and tool definition descriptions/schemas. Requests containing `ContentPart.ImagePart` or `ContentPart.ImageUrlContent` under `AllowWithMinimization` fail closed with `ProjectionRefusal.UNSUPPORTED_CONTENT_PART` (permitted only under `AllowRaw`).
4. **Pre-existing Release-Level Blockers (Tracked Outside P0-A):**
   - **Issue #551:** `OpenTelemetryWorkflowObserver` and `OpenTelemetryTramaiWorkerObserver` raw exception export (tracked in `0.7.5h` qualification §8.1).
   - **TASK-0.7.1i / `PROMOTION-BLOCKERS.md` (B1, B2, B3):** Master-promotion gates (`release/0.7.0 -> master`) including API migration hash consolidation against `master`, `release-sovereign` build-logic test pin (`179 -> 181`) + `TramaiDocsGuardsPluginTest` isolated fixture, and `analyzer-runtime-separation` transition sequencing.

---

## 9. PR #598 Disposition Recommendation (Phase E)

- **Current State of PR #598:**
  - **PR:** `#598` (`docs(audit): TASK-0.7.0-P0A provider-input release enforcement audit`)
  - **Branch:** `task/0.7.0-p0-provider-input-release-audit` (head `be98c1d5e799bccb28b3b831a6e2873e64895396`, targeting `release/0.7.0`)
  - **State:** `OPEN`, unmerged, contains 1 file (`docs/roadmap/0.7.0/TASK-0.7.0-P0A-PROVIDER-INPUT-RELEASE-AUDIT.md`, 113 lines) written *before* PRs #599–#602 were implemented.
- **Recommended Disposition:** **Close PR #598 as superseded by this canonical closure record (`docs/roadmap/0.7.0/AUDIT-0.7.0-P0A-CLOSURE.md`).**
- **Rationale:**
  1. Merging PR #598 as-is into `release/0.7.0` now would introduce a document at the release tip asserting in present tense that *"provider-specific data-release/minimization (`ALLOW_RAW` vs `ALLOW_WITH_MINIMIZATION` vs `DENY`), canonical-input projection, and fail-closed minimization enforcement before provider transport do not exist"*, which is now false on `release/0.7.0` after PRs #599–#602.
  2. Every historical finding, execution-boundary map entry, 10-invariant baseline status, and 4-slice remediation plan from `be98c1d5e799bccb28b3b831a6e2873e64895396` is preserved in **Section 3** and traced to its exact implementation and test proof in **Section 4** of this document (`AUDIT-0.7.0-P0A-CLOSURE.md`).
  3. Superseding PR #598 with `AUDIT-0.7.0-P0A-CLOSURE.md` avoids competing documentation sources while preserving the complete historical audit trail. (Per mandatory operating rules, PR #598 has **not** been closed or modified by this agent; closing it is a maintainer action.)

---

## 10. Qualification Evidence (Phase F)

All qualification commands below were executed against exact baseline tree `a71f237c33a011ff71f7bb53bb2b8a157aa5d080` (and re-verified with the documentation updates on `task/0.7.0-p0a-audit-closure`):

| Verification Area | Command | Result | Test Counts (Passed / Failed / Skipped) | Evidence Label |
|---|---|---|---|---|
| **P0-A1 Release Decision & P0-A2 Projector & Candidate Auth (`:tramai-security`)** | `./gradlew :tramai-security:test --tests "dev.tramai.security.governance.ProviderInputReleaseTest" --tests "dev.tramai.security.governance.ProviderInputProjectorTest" --tests "dev.tramai.security.governance.CandidateAuthorizationTest" --rerun-tasks` | **PASSED** (`BUILD SUCCESSFUL`) | `ProviderInputReleaseTest`: 12/0/0<br>`ProviderInputProjectorTest`: 13/0/0<br>`CandidateAuthorizationTest`: 29/0/0<br>**Total:** 54 passed, 0 failed, 0 skipped | **VERIFIED** |
| **P0-A3 Sync/Streaming Transport Gate & P0-A4 Release Evidence (`:tramai-engine`)** | `./gradlew :tramai-engine:test --tests "dev.tramai.engine.provider.ProviderInputTransportGateTest" --tests "dev.tramai.engine.provider.ProviderInputReleaseEvidenceTest" --tests "dev.tramai.engine.streaming.StreamingExecutionCoordinatorTest" --rerun-tasks` | **PASSED** (`BUILD SUCCESSFUL`) | `ProviderInputTransportGateTest`: 9/0/0<br>`ProviderInputReleaseEvidenceTest`: 6/0/0<br>`StreamingExecutionCoordinatorTest` (+ `$StreamingInputReleaseTransportTest`): 66/0/0<br>**Total:** 81 passed, 0 failed, 0 skipped | **VERIFIED** |
| **0.7.4 Governance Read Model & Query API & 0.7.5 Timeline/Reconstruction (`:tramai-security`)** | `./gradlew :tramai-security:test --tests "dev.tramai.security.governance.*" --tests "dev.tramai.security.timeline.*" --tests "dev.tramai.security.reconstruction.*"` | **PASSED** (`BUILD SUCCESSFUL`) | 405 total: 402 passed, 0 failed, 3 skipped (opt-in external restart harness tests) | **VERIFIED** |
| **Documentation & Governance Guards** | `./gradlew spotlessCheck verifyModuleMatrixDrift verifyModuleDocContract verifyNoPublishedTestFixtures verifyCiGateEnrollment verifyChangePolicy -PchangePolicyBase=a71f237c33a011ff71f7bb53bb2b8a157aa5d080` | **PASSED** (`BUILD SUCCESSFUL`) | All 6 gates green (`change class: documentation, no policy violations`) | **VERIFIED** |
| **Git Whitespace & Diff Hygiene** | `git diff --check` | **PASSED** (exit 0, no output) | N/A | **VERIFIED** |

---

## 11. Dashboard Readiness & Release Readiness Verdicts

| Milestone / Surface | Verdict | Justification |
|---|---|---|
| **Epic 0.7.8a — Dashboard baseline / API inventory** | **`GO`** | All headless backend contracts (`0.7.1` workload control plane, `0.7.2` + `P0-A1..A4` release/minimization, `0.7.3` authorized selection, `0.7.4` governance projection & query API, `0.7.5` semantic timeline & reconstructor, `0.7.6` OIDC operator auth & approval control plane, `0.7.7` persisted workflow cancellation control plane) are merged and stable on `release/0.7.0`. |
| **Epic 0.7.8b–f — Dashboard client & UI surfaces** | **`GO`** | P0-A5 is `NOT_REQUIRED`. Dashboard 2.0 consumes the shipped headless query, timeline, reconstruction, and control contracts as specified in `EPIC-0.7.8-DASHBOARD-INTEGRATION.md`, honoring the `"where supported"` boundaries of P0.11. |
| **TramAI 0.7.0 Overall Release Readiness (`release/0.7.0 -> master`)** | **`NO_GO`** | Blocking items remaining before `release/0.7.0 -> master` promotion: (1) Epic `0.7.8` (Dashboard 2.0 & end-to-end release proof `0.7.8a–h`), (2) Issue `#551` (workflow/worker OTel exception sanitization, tracked in `0.7.5h`), and (3) `TASK-0.7.1i` / `PROMOTION-BLOCKERS.md` (`master`-relative API migration consolidation, `release-sovereign` pin & fixture isolation, and `analyzer-runtime-separation` promotion sequencing). |

---

## 12. Maintainer Decisions Required

1. **PR #598 Closure:** Confirm closure of open PR #598 (`task/0.7.0-p0-provider-input-release-audit`) as superseded by this closure record (`docs/roadmap/0.7.0/AUDIT-0.7.0-P0A-CLOSURE.md`).
2. **Proceed to Epic 0.7.8 (`0.7.8a`):** Authorize starting `TASK-0.7.8a` (Dashboard 2.0 baseline and headless API inventory) on `release/0.7.0`.
