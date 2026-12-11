# TramAI Policy-as-Code — Runtime Integration Contract

> **Status:** PAC-0 proposed contract; provider-input integration is a target, not implemented behavior.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)

This contract maps the independent policy evaluator to TramAI’s existing authority. It is deliberately limited to what the current 0.7 code proves. It does not authorize a new runtime SPI or make a release-scope decision.

## 1. Current authoritative path

| Existing contract | Current responsibility |
|---|---|
| [`ProviderDeployment`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderDeployment.kt) and `ProviderTrustZone` | Deployment identity and its named zone/category |
| [`ClassificationRoutingRule`](../../tramai-security/src/main/kotlin/dev/tramai/security/ProviderRoutingConfiguration.kt) | Classification-specific allowed provider zones; fallback zones are separately constrained |
| [`ProviderInputRelease`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputRelease.kt) | Requires consistent selected-deployment identity, non-missing workload zone/classification, compatible workload/provider trust zones, allowed classification/provider zone, then resolves minimization |
| [`ProviderMinimizationPolicy`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputRelease.kt) | Receives `DataClassification` and `ProviderDeployment`; returns `MissingOrDenied`, `RawPermitted` or nonempty `Required` obligations |
| [`ProviderInputProjector`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputProjector.kt) | Derives a deployment-bound request, applies every required minimizer, refuses missing handlers or unsupported content |
| [`ProviderInputTransportGate`](../../tramai-engine/src/main/kotlin/dev/tramai/engine/provider/ProviderInputTransportGate.kt) | Engine-owned pre-transport enforcement for the exact selected deployment |
| [`ProviderInputReleaseEvidence`](../../tramai-engine/src/main/kotlin/dev/tramai/engine/provider/ProviderInputReleaseEvidence.kt) | Content-free per-attempt outcome, deployment, reason/redaction count and available run/workload correlation |

The release decision and projector must remain authoritative. The policy evaluator neither selects a provider nor projects request data. The gate must refuse transport if release or projection refuses. Retry/fallback must evaluate the actual selected deployment at its boundary.

Existing `PolicyDecision` (`Allow`, `Deny`, `RequireApproval`) is a TramAI decision type, not the policy expression truth value. `PolicyContext.attributes` is not a trusted fact schema and cannot be treated as an authority channel. Existing decision composition remains governed by ADR-019 and the established governance model.

## 1.1 Authority inventory for adapter design

| Concern | Existing owner and contract | PAC-0 implication |
|---|---|---|
| Governance vocabulary and fact provenance | [`DataClassification`](../../tramai-core/src/main/kotlin/dev/tramai/core/policy/SecurityEnums.kt), deployment and trust-zone types, plus the read-only governance projection vocabulary [`FactAuthority` / `FactFreshness`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/query/GovernanceQueryContract.kt) | Reuse existing domain terms. The query enums describe materialized projection facts; they are not a general policy-input schema or a source from which a policy evaluator may collect facts. |
| Existing policy decision SPI | [`PolicyEngine`, `PolicyContext`, and `PolicyDecision`](../../tramai-core/src/main/kotlin/dev/tramai/core/policy/PolicyEngine.kt) | This is an existing runtime decision API with `Allow`, `Deny`, and `RequireApproval`. It is not replaced by PAC and its `attributes` map does not establish trusted provenance. |
| Provider governance composition | [`CandidateAuthorization`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/CandidateAuthorization.kt), [`CandidateViability`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/CandidateViability.kt), and [`CandidateSelection`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/CandidateSelection.kt) | Authorization, runtime viability and selection are distinct stages. A PAC constraint may only narrow authority through an adapter reviewed at the appropriate boundary; it cannot select or add a candidate. |
| Approval lifecycle | [`ApprovalGateCoordinator`](../../tramai-core/src/main/kotlin/dev/tramai/core/approval/ApprovalGateCoordinator.kt) and [`ApprovalStore`](../../tramai-core/src/main/kotlin/dev/tramai/core/approval/ApprovalStore.kt) | Existing contracts bind resume to operation/tool, argument digest, policy/workflow versions and a one-time token lifecycle. This does not establish support for multi-reviewer predicates, arbitrary approval capabilities or every DSL obligation. |
| Provider obligations and enforcement | [`ProviderInputProjector`](../../tramai-security/src/main/kotlin/dev/tramai/security/governance/ProviderInputProjector.kt) and engine [`ProviderInputTransportGate`](../../tramai-engine/src/main/kotlin/dev/tramai/engine/provider/ProviderInputTransportGate.kt) | Only existing minimization handlers and boundary enforcement can establish that an obligation is enforceable. A policy artifact cannot activate an unsupported obligation by declaring it. |
| Decision evidence | [`GovernanceDecisionEnvelope`](../../tramai-security/src/main/kotlin/dev/tramai/security/evidence/GovernanceDecisionEvidence.kt) and [`ProviderInputReleaseEvidence`](../../tramai-engine/src/main/kotlin/dev/tramai/engine/provider/ProviderInputReleaseEvidence.kt) | Existing records describe decisions/outcomes under their own contracts. Evaluation output alone is not enforcement evidence; PAC-specific rule attribution is not currently promised by provider-release evidence. |

The public governance projection's authority/freshness labels and the internal `GovernanceFactClassification` classify evidence/query projections. They do not yet define accepted sources, freshness enforcement or typed fact values for a future PAC evaluator. PAC-0 therefore describes the fact schema as a design contract to derive from the existing vocabulary, not as an existing API.

## 2. Proposed adapter contract

The only initial runtime adapter candidate is an additive wrapper around the existing provider minimization source, called after `ProviderInputRelease` has passed its current workload-zone, classification-zone and deployment-identity checks.

1. Map only authoritative inputs available at this boundary into the policy schema: the effective `DataClassification` and selected `ProviderDeployment` (including its ID and named trust-zone fields where the schema declares them).
2. Evaluate a validated policy against that explicit fact snapshot. No caller-supplied request field or model assertion may supply authority.
3. Compose policy constraints restrictively with the existing minimization requirement:
   - Existing `MissingOrDenied` remains denial.
   - An indeterminate or failed required policy evaluation denies release for this boundary.
   - No additional policy constraint leaves the existing explicit requirement unchanged. It never synthesizes raw permission.
   - Additional minimization requirements accumulate with existing requirements; none may be removed.
   - `RawPermitted` is preserved only when the existing authoritative source explicitly returned it and no policy constraint adds a mandatory obligation.
4. Return only the existing minimization requirement type to `ProviderInputRelease`. Existing release decision, projection and transport enforcement then proceed unchanged.

This mapping contributes restrictions. It cannot return final provider authorization, change the selected deployment, bypass `ProviderInputRelease`, or call a provider. Unsupported obligation descriptors are rejected for the target environment before activation; a missing minimizer still fails closed at projection.

## 3. Known boundary limitations

- `ProviderMinimizationPolicy.resolve` receives classification and deployment only. It does not receive workload zone, arbitrary workload facts, approval state, actor relationships, operation arguments, full policy provenance or generic domain obligations.
- Workload zone and classification-zone policy are checked by `ProviderInputRelease` before the minimization hook. An integration may rely on those existing checks; it must not claim that its DSL rule evaluated facts that the hook did not receive.
- The current provider-release evidence record has no policy ID/revision, artifact digest, schema/evaluator version or matched rule IDs. PAC-0 does not promise those fields or rule-level attribution. Any evidence extension must be designed through the existing evidence contract and must continue to distinguish evaluation from actual enforcement.
- Existing approval contracts can bind a requirement to an exact tool/argument digest and have durable lifecycle support, but this inventory does not establish support for every proposed reviewer predicate, external reservation or generic obligation handler.
- A policy representation that can express a capability does not prove that the target runtime can enforce it. Missing or unsupported capabilities block activation.

Broader fact access or evidence attribution requires a reviewed evolution of the appropriate existing SPI. Do not smuggle authority through thread-local state, global mutable variables, arbitrary maps or untrusted request fields.

## 4. Ownership and verification contract

| Stage | Owner | Required proof |
|---|---|---|
| Fact collection and provenance | Runtime/trusted integration | Adapter uses only authoritative supplied values |
| Policy validation and evaluation | `tramai-policy` | Same validated policy/facts yield same structural evaluation; unknowns and limits fail explicitly |
| Constraint composition | Existing PDP/governance authority | Existing prohibitions dominate and all required constraints survive |
| Input projection | Existing security projector/minimizers | Exact deployment binding; every obligation handled or refusal |
| Transport prevention | Existing engine gate | Sync and streaming attempts cannot send before gate success; retry/fallback checks each selected deployment |
| Evidence | Existing evidence owners | Record claims actual outcomes only; no content leakage or unsupported policy attribution |

Standalone evaluator tests and runtime integration tests are separate. A standalone pass does not prove enforcement. The provider-input integration claim requires tests at the existing projection and pre-transport boundaries, including sync, streaming, retry and provider-changing fallback.

## 5. PAC-0 disposition

- No production source, Gradle module, module catalogue entry, dependency edge, approval subsystem or evidence store is added in PAC-0.
- Before PAC-1, choose and verify the new module’s catalogue layer/dependency policy. The policy module itself must have zero production dependencies on TramAI modules.
- Before PAC-4, recheck the 0.7 dependency baseline and current provider-input APIs; this document records the current checkout, not a permanent guarantee about future branches.
- The 0.8 roadmap remains authoritative. This proposed integration does not silently add an item to the committed release scope.
