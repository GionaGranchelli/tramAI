# ADR-022: Keep Policy-as-Code Declarative and Constraint-Producing

- **Status:** accepted
- **Date:** 2026-12-11
- **Task:** PAC-0
- **Target:** TramAI 0.8 candidate track; not a 0.7 release change
- **Acceptance:** Accepted by the repository owner on 2026-12-11 with authorization for PAC-1 within the bounded module/model scope below. Acceptance does not approve PAC-2/PAC-3 evaluation or codec work, PAC-4 runtime integration, or deferred qualification claims.
- **Related:** [ADR-019](./adr-019.md), [ADR-020](./adr-020.md), [TramAI 0.8 roadmap](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [Governance Vocabulary and Facts](../design/GOVERNANCE-VOCABULARY-AND-FACTS.md), [Policy-as-Code design](../design/POLICY-AS-CODE.md)

## Context

TramAI already owns governance facts, typed decisions, restrictive composition, enforcement boundaries, approval lifecycle and execution evidence. The 0.8 roadmap requires one canonical governance meaning across runtime, authoring, simulation and tests. A policy authoring library can improve reuse and portability, but a second decision engine or a policy-controlled permission would split that authority.

The requested Policy-as-Code capability also needs a representation independent of Kotlin closures so policies can be validated, serialized, evaluated against supplied facts and eventually edited through a schema-driven UI. Provider-input release is a useful first integration boundary because TramAI already has typed release outcomes, minimization obligations, a deterministic projector and an engine-owned pre-transport gate.

## Decision

Introduce one standalone `tramai-policy` Gradle module in the existing monorepo. Its accepted PAC-1 scope is the independent module and immutable canonical model only. The module is designed to support later validation, evaluation, composition, serialization and testing of declarative policy without accessing runtime infrastructure during evaluation.

The module uses one immutable canonical policy representation. A Kotlin DSL constructs structural expression nodes; it retains no executable policy lambdas. Serialization and future visual authoring encode or edit the same representation and do not define new semantics. PAC-1 is limited to module bootstrap and canonical model. DSL, evaluation, validation and codec work are later milestones; provider-input integration is separately authorized in PAC-4. The [PAC-1 implementation boundary proposal](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md) fixes these boundaries without authorizing them.

Policy evaluation produces typed constraints, an explicit indeterminate result or an explicit failure. It does not produce a universal runtime `ALLOW`, invoke a provider or tool, collect trusted facts, enforce obligations, own approval state or write evidence. Existing TramAI governance remains authoritative for facts, decision composition, approval, enforcement, execution and evidence. This preserves ADR-019's typed-decision rule and ADR-020's staged vocabulary rule.

The first runtime proof may add constraints at provider-input release through existing TramAI authorities. Existing classification and trust-zone restrictions remain in force. A policy result cannot turn an empty constraint set into raw release, remove a required minimization obligation or bypass `ProviderInputTransportGate`. Runtime integration is additive and is specified in [the PAC-0 integration contract](../design/POLICY-AS-CODE-INTEGRATION.md).

PAC-0 defined contracts and qualification scenarios only. PAC-1 is now authorized as a 0.8-targeted development module. While the repository version remains 0.7.0-SNAPSHOT, the module stays internal-only and is excluded from public artifacts and the BOM; the 0.7 release scope is unchanged. The authoritative 0.8 roadmap records the target. PAC-2/PAC-3 implementation and PAC-4 runtime integration remain separately gated.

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
- The accepted catalogue classification is governance-security, security owner, preview maturity/API. The module remains internal-only and outside publication/BOM for the current 0.7.0-SNAPSHOT line; 0.8 publication inclusion will be decided in the 0.8 release catalogue. Codec choice and runtime evidence extension remain open.

## PAC-0 acceptance record

1. [x] Accept the canonical model and expression semantics in [POLICY-AS-CODE-SEMANTICS.md](../design/POLICY-AS-CODE-SEMANTICS.md), with implementation signatures remaining preview and unfrozen.
2. [x] Accept the bounded PAC-1 implementation subset and explicit deferrals in [POLICY-AS-CODE-PAC-1-BOUNDARY.md](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md).
3. [x] Accept the scenario definitions and classifications in [POLICY-AS-CODE-SCENARIOS.md](../design/POLICY-AS-CODE-SCENARIOS.md) as the future qualification corpus, not as evidence that executable qualifications passed.
4. [x] Keep provider-input integration as the separately authorized PAC-4 milestone; this acceptance does not authorize it.
5. [x] Reconcile PAC-1 placement with the authoritative module catalogue and 0.8 roadmap before Gradle or production changes. The current 0.7.0-SNAPSHOT line keeps the module internal-only and out of published artifacts/BOM; the accepted release target is 0.8.

These checkboxes record architecture and scope acceptance only. PAC-1 contract tests, PAC-2/PAC-3 evaluator and codec qualifications, and PAC-4 runtime enforcement proofs remain future implementation evidence and are not represented as passed.
