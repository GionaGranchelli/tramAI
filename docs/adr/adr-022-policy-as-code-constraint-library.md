# ADR-022: Keep Policy-as-Code Declarative and Constraint-Producing

- **Status:** accepted; PAC-0 through PAC-4 closure records are complete
- **Date:** 2026-12-11
- **Task:** PAC-0
- **Target:** TramAI 0.8 candidate track; not a 0.7 release change
- **Acceptance:** Accepted by the repository owner on 2026-12-11 with authorization for PAC-1 within the bounded module/model scope below. Acceptance does not approve PAC-2/PAC-3 evaluation or codec work, PAC-4 runtime integration, or deferred qualification claims.
- **Related:** [ADR-019](./adr-019.md), [ADR-020](./adr-020.md), [TramAI 0.8 roadmap](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [Governance Vocabulary and Facts](../design/GOVERNANCE-VOCABULARY-AND-FACTS.md), [Policy-as-Code design](../design/POLICY-AS-CODE.md)

## Current campaign disposition

The milestone acceptance sections below are historical records and retain the authorization state
and repository-version context at the time each decision was made. References below to the
`0.7.0-SNAPSHOT` repository version describe the original PAC decisions, not the current release
state. Later closure records supersede their statements that
subsequent milestones remain unauthorized: PAC-2 and PAC-3 are closed as experimental standalone
development baselines, and PAC-4 is closed as an experimental provider-input integration. The
resulting baselines are not production-ready or API-stable; both policy modules remain internal-only
and excluded from publication and the BOM. Dynamic activation, multi-tenant selection,
policy-specific audit attribution, additional integrations and PAC-5 remain deferred or
unauthorized. See the [PAC-4 qualification report](../design/POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md)
for the complete evidence and limitations.

## Context

TramAI already owns governance facts, typed decisions, restrictive composition, enforcement boundaries, approval lifecycle and execution evidence. The 0.8 roadmap requires one canonical governance meaning across runtime, authoring, simulation and tests. A policy authoring library can improve reuse and portability, but a second decision engine or a policy-controlled permission would split that authority.

The requested Policy-as-Code capability also needs a representation independent of Kotlin closures so policies can be validated, serialized, evaluated against supplied facts and eventually edited through a schema-driven UI. Provider-input release is a useful first integration boundary because TramAI already has typed release outcomes, minimization obligations, a deterministic projector and an engine-owned pre-transport gate.

## Decision

Introduce one standalone `tramai-policy` Gradle module in the existing monorepo. Its accepted PAC-1 scope is the independent module and immutable canonical model only. The module is designed to support later validation, evaluation, composition, serialization and testing of declarative policy without accessing runtime infrastructure during evaluation.

The module uses one immutable canonical policy representation. A Kotlin DSL constructs structural expression nodes; it retains no executable policy lambdas. Serialization and future visual authoring encode or edit the same representation and do not define new semantics. PAC-1 is limited to module bootstrap and canonical model. DSL, evaluation, validation and codec work are later milestones; provider-input integration is separately authorized in PAC-4. The [PAC-1 implementation boundary proposal](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md) fixes these boundaries without authorizing them.

Policy evaluation produces typed constraints, an explicit indeterminate result or an explicit failure. It does not produce a universal runtime `ALLOW`, invoke a provider or tool, collect trusted facts, enforce obligations, own approval state or write evidence. Existing TramAI governance remains authoritative for facts, decision composition, approval, enforcement, execution and evidence. This preserves ADR-019's typed-decision rule and ADR-020's staged vocabulary rule.

The first runtime proof may add constraints at provider-input release through existing TramAI authorities. Existing classification and trust-zone restrictions remain in force. A policy result cannot turn an empty constraint set into raw release, remove a required minimization obligation or bypass `ProviderInputTransportGate`. Runtime integration is additive and is specified in [the PAC-0 integration contract](../design/POLICY-AS-CODE-INTEGRATION.md).

PAC-0 defined contracts and qualification scenarios only. PAC-1 is authorized as a 0.8-targeted development module. At the time of this decision, the repository version was 0.7.0-SNAPSHOT; the module stayed internal-only and was excluded from public artifacts and the BOM, while the 0.7 release scope remained unchanged. The authoritative 0.8 roadmap records the target. PAC-2/PAC-3 implementation and PAC-4 runtime integration remained separately gated.

## Consequences

### Positive

- Runtime, tests, simulation and future authoring share one policy meaning.
- Serialized policies contain declarative nodes and stable references, never executable code or class-loading instructions.
- Policy constraints remain subordinate to TramAI's authoritative decision and enforcement boundaries.
- A no-code editor can represent every supported native node without becoming another policy engine.
- PAC-0 can proceed independently while preserving the 0.7 release cut.

### Trade-offs

- Evaluation can report constraints but cannot claim that a runtime action was permitted or successfully enforced.
- A policy that names an unsupported enforcement capability cannot be activated for that environment.
- Advanced expressions and domain obligations may remain expressible in the semantic design while deferred from the first implementation.
- The accepted catalogue classification is governance-security, security owner, preview maturity/API. The module remained internal-only and outside publication/BOM for the 0.7.0-SNAPSHOT line at that time; 0.8 publication inclusion will be decided in the 0.8 release catalogue. Codec choice and runtime evidence extension remain open.

## PAC-0 acceptance record

1. [x] Accept the canonical model and expression semantics in [POLICY-AS-CODE-SEMANTICS.md](../design/POLICY-AS-CODE-SEMANTICS.md), with implementation signatures remaining preview and unfrozen.
2. [x] Accept the bounded PAC-1 implementation subset and explicit deferrals in [POLICY-AS-CODE-PAC-1-BOUNDARY.md](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md).
3. [x] Accept the scenario definitions and classifications in [POLICY-AS-CODE-SCENARIOS.md](../design/POLICY-AS-CODE-SCENARIOS.md) as the future qualification corpus, not as evidence that executable qualifications passed.
4. [x] Keep provider-input integration as the separately authorized PAC-4 milestone; this acceptance does not authorize it.
5. [x] Reconcile PAC-1 placement with the authoritative module catalogue and 0.8 roadmap before Gradle or production changes. The 0.7.0-SNAPSHOT repository version at that time kept the module internal-only and out of published artifacts/BOM; the accepted release target was 0.8.

These checkboxes record PAC-0 acceptance and the original PAC-1 authorization only. The later PAC-2, PAC-3 and PAC-4 sections below record their subsequent authorization, closure and evidence; the historical statements above do not describe the current campaign status.

## PAC-2 acceptance record (experimental development baseline)

PAC-2 was squash-merged at `d84d36b6` (reviewed head `6da28dfe8e3423712386a974adf88b9a01732b74`)
on 2026-12-13 with all 28 mandatory checks green. The owner accepted PAC-2 as an **experimental
development baseline**, not as a fully qualified policy library.

1. [x] Accept the PAC-2 DSL, validator, evaluator, codec and conformance suite as an experimental
   development baseline. This acceptance does not certify full policy-library qualification.
2. [x] Record the short-circuit diagnostic semantics finding and the nested canonical ordering
   finding as **mandatory PAC-3 qualification blockers** in
   [PAC-3 Qualification Blockers](../design/POLICY-AS-CODE-PAC-3-QUALIFICATION-BLOCKERS.md).
3. [x] Authorize PAC-3 standalone qualification using executable independent acceptance tests and
   real end-to-end workloads, subject to closing the two blockers above and the remaining
   standalone qualification requirements.
4. [x] Keep PAC-4 runtime integration, production readiness, stable artifact compatibility and
   policy-module publication **unauthorized** until the two blockers and the remaining standalone
   qualification requirements are closed.
5. [x] Preserve all existing quality gates and owner-controlled merge authorization.

These checkboxes record the PAC-2 acceptance and initial PAC-3/PAC-4 gate at that point in time.
Subsequent PAC-3 and PAC-4 closure records below supersede the then-future status of those
qualifications.

## PAC-3 standalone qualification record

PAC-3 corrective qualification closed both mandatory blockers and established independently
reproducible correctness of the standalone policy library. The evidence is recorded in
[PAC-3 Qualification Report](../design/POLICY-AS-CODE-PAC-3-QUALIFICATION-REPORT.md).

1. [x] Close mandatory blocker 1 (short-circuit / nested diagnostic semantics) with diagnostic
   qualification tests proving the three-valued truth tables, dominance at depth, diagnostic
   completeness, paths, attribution, deterministic ordering, and non-visit via the internal
   `PolicyConditionEvaluator` seam.
2. [x] Close mandatory blocker 2 (nested canonical ordering) by resolving obligations, parameters
   and constraints in canonical order via the single `ResolvedConstraintOrdering` authority
   (typed canonicalization + `CanonicalOrderKey`); UTF-8 identifier with typed canonical order key
   tie-breaker for equal identifiers.
3. [x] Establish canonical artifact and evaluation equivalence with 5 independent verifications.
4. [x] Document the evaluator's deterministic left-to-right short-circuiting under strong Kleene
   semantics consistently with the accepted shared contracts.
5. [x] Pass the standalone end-to-end provider-input governance workload (216 policy tests,
   0 failures) with no baseline relaxation or weakened assertions.
6. [x] Obtain independent review and explicit owner acceptance on the exact reviewed head
   `da4a36110b6a08d573ee36933977487b4143dda3`; squash-merged at master `28b95774` on 2026-12-13.

PAC-3 is **CLOSED**. The resulting master commit `28b95774` is recorded as the **qualified
standalone Policy-as-Code development baseline**. The acceptance evidence and disclosed
limitations are preserved in the
[PAC-3 Qualification Report](../design/POLICY-AS-CODE-PAC-3-QUALIFICATION-REPORT.md) and the
[PAC-3 Qualification Blockers](../design/POLICY-AS-CODE-PAC-3-QUALIFICATION-BLOCKERS.md).

At the time of this PAC-3 closure, PAC-4 runtime enforcement proof and implementation were future
work requiring explicit authorization. The subsequent PAC-4 authorization and closure are recorded
below; those records do not authorize production readiness, stable artifact compatibility or
publication.

## PAC-4 provider-input runtime integration record (experimental)

The owner authorized the PAC-4 provider-input runtime integration as an **experimental**
development milestone. The implementation adds one thin adapter module and preserves every existing
authority. The authoritative decision record for the integration is
[PAC-4 Integration Plan §10](../design/POLICY-AS-CODE-PAC-4-INTEGRATION-PLAN.md); the decisions it
records are summarized here.

1. [x] **Adapter placement (D01):** one new thin module `tramai-policy-runtime`
   (`dev.tramai.policy.runtime`), explicitly authorized as an exception to the earlier
   single-module standalone architecture. `tramai-policy` remains the single owner of policy
   expressions, schema, validation, evaluation and canonicalization.
2. [x] **Dependency direction (D02):** the adapter depends only on `tramai-policy` and
   `tramai-security`; no production dependency is added from `tramai-engine`, `tramai-security` or
   `tramai-core` to `tramai-policy` or `tramai-policy-runtime`. The engine's use of the adapter is
   test-scoped only and never enters production classpaths or published metadata. The standalone
   policy module retains zero production dependencies on other TramAI modules.
3. [x] **Existing governance authoritative (D03):** the adapter is an additive
   `ProviderMinimizationPolicy` wrapper. It contributes restrictions only and never replaces or
   weakens `ProviderInputRelease`, `ProviderInputProjector` or `ProviderInputTransportGate`.
4. [x] **Experimental refusal attribution (D04):** the existing coarse
   `ReleaseRefusal.MISSING_RELEASE_POLICY` reason is accepted. PAC denial, indeterminate evaluation
   and evaluation failure are indistinguishable from missing/incomplete minimization policy in the
   existing evidence. No new refusal enums, evidence fields, telemetry channels or audit stores are
   added, and no rule-level or policy-digest attribution is claimed.
5. [x] **Explicit opt-in and binding (D05):** one immutable validated policy per adapter instance,
   bound to one exact scope, boundary, schema identity and revision/digest. No dynamic selection,
   auto-activation, registry, discovery, watcher, remote retrieval or hot-reload.
6. [x] **Supported obligation mapping (D06):** only the parameterless minimization vocabulary
   (`redact-pii`, `redact-secrets`, `minimize-to-policy`) maps to the existing runtime obligations.
   Unsupported or parameterized obligations are rejected before binding.

The module remains **internal-only**, excluded from publication and the BOM, and the 0.7 release
scope is unchanged. Production readiness, stable artifact compatibility, policy-module publication
and complete PAC-specific audit attribution remain **unauthorized**. Owner-controlled merge
authorization is preserved; no autonomous merge.

## PAC-4 closure (CLOSED)

**PAC-4 and PAC-4-R1 are CLOSED.** The owner independently reviewed head `bc5988a7`, accepted the
integration as an experimental provider-input runtime integration, closed all five independent
review findings (R01–R05), and granted explicit merge authorization on 2026-12-14. PR #641 was
squash-merged to master as commit `6c1c6842` on integration base `b59a33b8` (the implementation
branch was rebased onto that baseline first; the PAC-4 content is byte-identical to the reviewed
head). Exact-head CI: 30/30 pass.

The resulting master commit `6c1c6842` is the **qualified experimental provider-input Policy-as-Code
integration baseline**. All acceptance evidence and disclosed limitations are preserved in the
[PAC-4 qualification report](../design/POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md) (§1–§10).

Authorization boundaries unchanged and still unauthorized: production readiness, stable artifact
compatibility, publication of `tramai-policy` or `tramai-policy-runtime`, BOM inclusion, dynamic
policy activation, multi-tenant policy selection, additional governance integrations, and any change
to the `release/0.7.0` scope. No PAC-5 or other implementation milestone is authorized by this
closure.
