# ADR-022: Keep Policy-as-Code Declarative and Constraint-Producing

- **Status:** proposed
- **Date:** 2026-12-11
- **Task:** PAC-0
- **Target:** TramAI 0.8 candidate track; not a 0.7 release change
- **Related:** [ADR-019](./adr-019.md), [ADR-020](./adr-020.md), [TramAI 0.8 roadmap](../ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md), [Governance Vocabulary and Facts](../design/GOVERNANCE-VOCABULARY-AND-FACTS.md), [Policy-as-Code design](../design/POLICY-AS-CODE.md)

## Context

TramAI already owns governance facts, typed decisions, restrictive composition, enforcement boundaries, approval lifecycle and execution evidence. The 0.8 roadmap requires one canonical governance meaning across runtime, authoring, simulation and tests. A policy authoring library can improve reuse and portability, but a second decision engine or a policy-controlled permission would split that authority.

The requested Policy-as-Code capability also needs a representation independent of Kotlin closures so policies can be validated, serialized, evaluated against supplied facts and eventually edited through a schema-driven UI. Provider-input release is a useful first integration boundary because TramAI already has typed release outcomes, minimization obligations, a deterministic projector and an engine-owned pre-transport gate.

## Decision

Introduce one proposed, standalone `tramai-policy` Gradle module in the existing monorepo. The module defines, validates, evaluates, composes, serializes and tests declarative policy. It has no production dependency on another TramAI module and does not access runtime infrastructure during evaluation.

The module uses one immutable canonical policy representation. A Kotlin DSL constructs structural expression nodes; it retains no executable policy lambdas. Serialization and future visual authoring encode or edit the same representation and do not define new semantics. PAC-1 is limited to module bootstrap and canonical model. DSL, evaluation, validation and codec work are later milestones; provider-input integration is separately authorized in PAC-4. The [PAC-1 implementation boundary proposal](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md) fixes these boundaries without authorizing them.

Policy evaluation produces typed constraints, an explicit indeterminate result or an explicit failure. It does not produce a universal runtime `ALLOW`, invoke a provider or tool, collect trusted facts, enforce obligations, own approval state or write evidence. Existing TramAI governance remains authoritative for facts, decision composition, approval, enforcement, execution and evidence. This preserves ADR-019's typed-decision rule and ADR-020's staged vocabulary rule.

The first runtime proof may add constraints at provider-input release through existing TramAI authorities. Existing classification and trust-zone restrictions remain in force. A policy result cannot turn an empty constraint set into raw release, remove a required minimization obligation or bypass `ProviderInputTransportGate`. Runtime integration is additive and is specified in [the PAC-0 integration contract](../design/POLICY-AS-CODE-INTEGRATION.md).

PAC-0 defines contracts and qualification scenarios only. It does not add a Gradle module, implementation, dependency, runtime SPI, dashboard feature or 0.7 release blocker. Implementation is a 0.8 candidate and must be reconciled with the authoritative 0.8 roadmap before PAC-1 changes release scope.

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
- The exact module catalogue layer, public API maturity, codec dependency and runtime evidence extension remain open for the implementation proposal; no manifest or release-scope decision is made here.

## Acceptance conditions before PAC-1

1. Approve the canonical model and expression semantics in [POLICY-AS-CODE-SEMANTICS.md](../design/POLICY-AS-CODE-SEMANTICS.md).
2. Approve the bounded PAC-1 implementation subset and explicit deferrals in [POLICY-AS-CODE-PAC-1-BOUNDARY.md](../design/POLICY-AS-CODE-PAC-1-BOUNDARY.md).
3. Classify and accept the qualification corpus in [POLICY-AS-CODE-SCENARIOS.md](../design/POLICY-AS-CODE-SCENARIOS.md).
4. Decide whether and when provider-input integration is in 0.8 scope; if authorized, approve its boundary and evidence requirements in [POLICY-AS-CODE-INTEGRATION.md](../design/POLICY-AS-CODE-INTEGRATION.md).
5. Reconcile module placement, dependency policy, API maturity and release-inclusion metadata with the authoritative module catalogue and 0.8 release owner before changing Gradle or production files.
