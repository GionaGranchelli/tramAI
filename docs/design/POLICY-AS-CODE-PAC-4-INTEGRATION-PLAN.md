# PAC-4 — Provider-Input Runtime Integration Plan

> **Status:** PLAN ONLY — not authorized for implementation. Requires explicit owner approval
> before any runtime code is written.
> **Baseline:** qualified standalone Policy-as-Code development baseline, master `28b95774`
> (PR #640, reviewed head `da4a3611`).
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md); integration
> contract [POLICY-AS-CODE-INTEGRATION.md](./POLICY-AS-CODE-INTEGRATION.md).

This plan maps the qualified standalone policy evaluator into TramAI's existing provider-input
release path. It is grounded in the actual merged codebase (master `28b95774`), not a hypothetical
API. It preserves every existing authority and makes no release-scope decision.

## 1. Goal and non-goals

**Goal:** an additive runtime adapter that evaluates a validated policy against authoritative
provider-input facts and contributes *restrictions only* to the existing minimization requirement,
without weakening any existing authority.

**Non-goals (explicitly out of scope):**
- No new runtime SPI, no replacement of `PolicyEngine`/`PolicyDecision`/`PolicyContext`.
- No provider selection, no request projection, no provider invocation by the policy layer.
- No change to `ProviderInputRelease`, `ProviderInputProjector`, `ProviderInputTransportGate`
  semantics, or the evidence contracts.
- No production readiness, stable artifact compatibility, policy-module publication or BOM
  inclusion. These remain unauthorized.
- No generic obligation orchestration, dashboard, or release-scope change.

## 2. Actual integration surface (merged codebase)

| Concern | Existing owner (verified at `28b95774`) | Contract |
|---|---|---|
| Release decision | `tramai-security` `ProviderInputRelease.decide(workloadZone, classification, deployment, expectedDeploymentId)` | Returns `ProviderInputReleaseDecision` (`AllowRaw` / `AllowWithMinimization` / `Deny`); fails closed on missing/inconsistent facts |
| Minimization source | `tramai-security` `ProviderMinimizationPolicy.resolve(classification, deployment): MinimizationRequirement` | `fun interface`; `RawPermitted` / `Required(obligations)` / `MissingOrDenied` |
| Obligation vocabulary | `tramai-security` `MinimizationObligation` enum | `REDACT_PII`, `REDACT_SECRETS`, `MINIMIZE_TO_POLICY` |
| Projection | `tramai-security` `ProviderInputProjector.project(...)` | Derives deployment-bound request, applies every required minimizer, refuses missing handlers |
| Transport enforcement | `tramai-engine` `ProviderInputTransportGate.authorizeAndProject(...)` | Engine-owned pre-transport gate for the exact selected deployment |
| Evidence | `tramai-engine` `ProviderInputReleaseEvidence(workloadId, runId, selectedDeploymentId, outcome, reasonCode, redactionCount, attempt, provenance)` | Content-free per-attempt outcome; no policy ID/revision/digest/matched-rule fields |
| Policy evaluation | `tramai-policy` `TrustedPolicyEvaluator.evaluate(validatedPolicy, target, snapshot)` | Returns `Resolved` / `Indeterminate` / `Failed`; module is dependency-isolated |

**Dependency constraint (verified):** `tramai-policy` has zero production dependencies on TramAI
modules and no TramAI module currently depends on `tramai-policy`. `tramai-engine` depends on
`tramai-security` (which hosts the release/minimization contracts). Therefore the adapter cannot
live inside `tramai-policy` (it would need `tramai-security`) and cannot live in `tramai-security`
or `tramai-engine` without adding a new dependency edge on `tramai-policy`. **This is the central
architectural decision the plan must resolve, and it requires owner approval.**

## 3. Proposed adapter placement (requires owner decision)

Three candidate placements, in order of preference:

1. **New thin adapter module** (e.g. `tramai-policy-runtime`) that depends on `tramai-policy` and
   `tramai-security`, hosting only the mapping/composition logic. Cleanest boundary; adds one
   Gradle module and one catalogue entry. Requires a catalogue/dependency-policy review.
2. **`tramai-engine` adapter** — `tramai-engine` already depends on `tramai-security`; add a
   `tramai-policy` dependency. Fewer new modules, but couples the engine to the policy module and
   pressures the engine's dependency surface.
3. **`tramai-security` adapter** — add a `tramai-policy` dependency to `tramai-security`. Keeps the
   adapter at the release boundary, but `tramai-security` is a foundational module; adding a
   dependency there is the most invasive.

**Recommendation:** option 1 (new thin adapter module), subject to the module catalogue and
dependency-policy review required before any implementation. The plan does not pre-choose; the owner
must select.

## 4. Adapter contract (additive wrapper)

The adapter is an additive wrapper around the existing `ProviderMinimizationPolicy`, called **after**
`ProviderInputRelease.decide` has passed its deployment-identity, workload-zone, classification-zone
and base-refusal checks (i.e. it wraps the `minimizationPolicy.resolve` call, never `decide` itself):

1. **Fact mapping (authoritative inputs only).** Map only the authoritative inputs available at this
   boundary into the policy schema: the effective `DataClassification` and the selected
   `ProviderDeployment` (deployment ID and named trust-zone fields where the schema declares them).
   No caller-supplied request field or model assertion may supply authority.
2. **Build a trusted fact snapshot** bound to the exact target (scope + boundary) and the validated
   policy's schema identity, via the policy module's trusted construction path.
3. **Evaluate** the validated policy with `TrustedPolicyEvaluator.evaluate`.
4. **Compose** the result per the exhaustive table in
   [POLICY-AS-CODE-INTEGRATION.md §2](./POLICY-AS-CODE-INTEGRATION.md#2-proposed-adapter-contract):
   - Existing refusal before the hook → PAC not evaluated; preserve existing `Deny`.
   - `MissingOrDenied` → preserved; PAC cannot weaken it.
   - `RawPermitted` + empty PAC constraints → `RawPermitted` (empty result is neutral, never permission).
   - `RawPermitted`/`Required(E)` + PAC `Deny` → `MissingOrDenied` (denial dominates).
   - `RawPermitted` + PAC `RequireMinimization(P)` → `Required(P)`.
   - `Required(E)` + PAC `RequireMinimization(P)` → `Required(E ∪ P)` (union, never replace).
   - `Indeterminate`/`Failed` → `MissingOrDenied` (fail closed).
   - Unsupported constraint/capability → reject activation; at runtime `MissingOrDenied`.
5. **Return only** the existing `MinimizationRequirement` type. Existing release decision, projection
   and transport enforcement then proceed unchanged.

The adapter contributes restrictions only. It cannot return final provider authorization, change the
selected deployment, bypass `ProviderInputRelease`, or call a provider.

## 5. Authority preservation (mandatory invariants)

- **PDP** (existing governance composition, ADR-019) remains authoritative; the adapter only narrows.
- **PEP** / `ProviderInputTransportGate` remains the enforcement point; the gate still refuses
  transport if release or projection refuses. Sync, streaming, retry and provider-changing fallback
  must each evaluate the actual selected deployment at its boundary.
- **Provider-input release gate** (`ProviderInputRelease.decide`) remains authoritative and
  short-circuits the adapter on any pre-hook refusal.
- **Minimization projector** (`ProviderInputProjector`) remains authoritative; a missing or
  unsupported minimizer still fails closed at projection. A policy artifact cannot activate an
  unsupported obligation by declaring it.
- **Evidence contracts** (`ProviderInputReleaseEvidence`, `GovernanceDecisionEnvelope`) are unchanged.
  Evaluation output alone is not enforcement evidence.

## 6. Known limitations to accept or resolve before implementation

1. **Refusal attribution.** `ProviderMinimizationPolicy`/`ProviderInputRelease` map
   `MissingOrDenied` to `ReleaseRefusal.MISSING_RELEASE_POLICY`; an explicit PAC denial, an
   indeterminate evaluation and an evaluation failure are indistinguishable from missing/incomplete
   minimization policy at this boundary. `ProviderInputReleaseEvidence` has no policy ID/revision,
   artifact digest, schema/evaluator version or matched-rule fields. The runtime integration must
   **either** explicitly accept this coarse reason and make no PAC-specific refusal/evidence
   attribution claim, **or** obtain a reviewed evolution of the existing refusal/evidence contract
   before making detailed audit claims. This is a decision the owner must make.
2. **Fact access scope.** `ProviderMinimizationPolicy.resolve` receives classification and deployment
   only. The adapter may rely only on those authoritative inputs (plus deployment trust-zone fields);
   it must not claim its DSL rule evaluated facts the hook did not receive.
3. **Obligation vocabulary mapping.** PAC obligations resolve to typed parameters; the runtime
   vocabulary is the closed `MinimizationObligation` enum. Only obligations with a registered
   minimizer handler are enforceable; the adapter must reject unsupported capabilities before
   activation and fail closed at projection if a handler is missing.

## 7. Verification contract (required before any enforcement claim)

Standalone evaluator tests and runtime integration tests are separate. A standalone pass does not
prove enforcement. The provider-input integration claim requires tests at the existing projection and
pre-transport boundaries, including:
- Sync and streaming release paths.
- Retry and provider-changing fallback (each selected deployment evaluated at its boundary).
- The exhaustive composition table above, including PAC denial dominating an otherwise permitted
  release, obligation union, and fail-closed on `Indeterminate`/`Failed`.
- Evidence recorded as actual outcomes only; no content leakage or unsupported policy attribution.

## 8. Implementation sequencing (only after owner approval)

1. Owner selects adapter placement (§3) and resolves the refusal-attribution decision (§6.1).
2. Module catalogue and dependency-policy review for the chosen placement.
3. Implement the additive adapter and its composition logic; no change to existing authorities.
4. Implement runtime integration tests per §7.
5. Run the full quality gate suite and exact-head CI.
6. Owner review and explicit authorization before any merge.

## 9. Authorization boundaries (unchanged)

- PAC-4 runtime integration: **not authorized** until this plan receives explicit owner approval.
- Production readiness, stable artifact compatibility, policy-module publication, BOM inclusion:
  **unauthorized**.
- Owner-controlled merge authorization: **preserved**; no autonomous merge.
- No additional standalone qualification campaign unless a concrete regression is discovered.