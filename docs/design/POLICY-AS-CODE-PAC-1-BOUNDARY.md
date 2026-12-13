# TramAI Policy-as-Code — PAC-1 Implementation Boundary

> **Status:** Accepted PAC-1 boundary; owner authorization recorded in [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md) on 2026-12-11.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
> **Semantics:** [Canonical model and expression semantics](POLICY-AS-CODE-SEMANTICS.md)
> **Integration:** [Runtime integration contract](POLICY-AS-CODE-INTEGRATION.md)
> **Milestones:** [POLICY-AS-CODE.md §23](POLICY-AS-CODE.md#23-parallel-development-plan)

This document makes the implementation handoff precise. PAC-1 is authorized only for module bootstrap and canonical model. DSL, evaluation, validation, serialization and standalone qualification belong to separately reviewed PAC-2/PAC-3 work. Runtime integration belongs to separately authorized PAC-4. A later milestone cannot be pulled into PAC-1 without another reviewed authorization.

## 1. PAC-1 deliverable

PAC-1 adds one standalone `tramai-policy` JVM module and establishes its canonical structural model. It includes immutable policy/schema identities, policy and rule definitions, boundary/scope references, scalar fact descriptors and provenance/freshness declarations, structural expression nodes, constraint descriptors, declarative obligation specifications and typed parameter-value shapes.

PAC-1 does **not** implement or expose policy evaluation, a Kotlin authoring DSL, structural/type/semantic validation, JSON/other codecs, policy-set composition, runtime adapters, activation, evidence writes or enforcement. The module model contains data only; no policy closures, provider calls or side effects.

PAC-1 is complete when module metadata and the enforced dependency graph prove production dependency isolation; model values are deeply immutable; stable identifiers and schema binding are represented; expression/constraint/obligation shapes have exact types; and focused model contract tests prove constructor invariants and defensive copying. No decision outcome or enforcement claim is produced by PAC-1.

## 2. Module and dependency contract

- Gradle project and Kotlin package: `:tramai-policy` and `dev.tramai.policy`.
- Accepted catalogue classification: layer `governance-security`, owner `security`, maturity `preview`, API stability `preview`.
- The module has no production dependency on any TramAI module. Other modules may consume it only in a later separately authorized integration phase.
- PAC-1 must register the module and a dependency policy that rejects every TramAI project dependency. It must not include another module's API dump or types on its production compile classpath.
- Since the current root version is `0.7.0-SNAPSHOT`, catalogue visibility/publishability are `internal` and release inclusion is `internal_only`; this keeps the module out of public artifacts and the BOM. Its accepted target is 0.8. The 0.8 release catalogue must explicitly promote it before publication.
- Use existing Gradle conventions, publication mechanisms and gates. No new release pipeline, policy service or dashboard feature is introduced.
- Public JVM model contracts remain preview. PAC-1 does not freeze public constructor signatures or a wire format.

The PAC-1 implementation PR must update the authoritative `module-catalog.yml` and demonstrate the resolved dependency graph using the classification and current-line release placement above.

## 3. Canonical model contract

### 3.1 Schema identity and authority

The model binds each policy to a `PolicySchemaIdentity` containing a stable schema ID, immutable revision and canonical content digest. The trusted host owns schema fact types, accepted provenance, freshness, known boundaries, allowed operators, registered obligation/capability descriptors and parameter types. A policy artifact may reference those identifiers and provide allowed values, but cannot redefine or weaken their descriptors.

Schema definitions are supplied by the trusted host and resolved by exact identity/revision/digest. A missing, changed or incompatible schema identity is a validation error before evaluation. The model does not attest who produced a fact or capability descriptor. Trusted runtime adapters remain responsible for establishing provenance.

### 3.2 Applicability target and scope

`PolicyDefinition` carries an opaque host-defined `PolicyScopeRef`; each rule carries a schema-known `BoundaryId`. The evaluation target (introduced with the PAC-2 evaluator) carries an exact scope reference and one boundary.

PAC-1 defines these structural values but no evaluator. The PAC-2 contract shall apply the following semantics:

- The target scope must exactly match the policy scope; mismatch is an explicit failure.
- A rule for another known boundary is inapplicable and is not evaluated. Its facts cannot affect the target evaluation.
- An unknown policy/rule/target boundary is an explicit validation/evaluation failure, never an ignored rule.
- A known target with no matching rules produces a neutral empty constraint result, never permission.
- The host/PDP authoritatively assigns policy revisions, selects the applicable policy set and proves all mandatory scopes are present. PAC does not infer a hierarchy or treat one policy as complete authority.

PAC-1/PAC-2 do not define organization/environment/workload inheritance or cross-policy composition.

### 3.3 Structural types and closed node catalog

PAC-1 model shapes are restricted to:

- scalar values: Boolean, exact integer/decimal, string, schema-defined enum, instant and duration;
- schema-declared optional scalar facts;
- expressions: typed literals/references, equality/inequality, ordered comparisons, finite typed-literal membership, Boolean `AND`/`OR`/`NOT`, and optional-value presence;
- constraints: `Deny` and `RequireMinimization` with one or more schema-registered obligation IDs;
- obligation values: a declarative capability reference plus a parameter map whose keys and value types are declared by the trusted schema.

Collection expressions, currency-qualified money arithmetic, quantifiers, filtering, counting, arbitrary arithmetic, custom function references, approval requirements, reservations and generic runtime capabilities are not PAC-1 nodes. Advanced structural forms needed to assess codec feasibility are documented separately in the semantic contract; they do not become PAC-1 evaluable policy constructs.

These are preview model shapes only. The PAC-1 model does not decide which conditions match, apply constraints, resolve expressions to runtime values or claim the host supports a named obligation.

## 4. Distinct policy, resolved-obligation and enforcement values

The model must distinguish:

1. **`ObligationSpec`** — declarative policy content naming a trusted capability and typed parameter expressions. It does not contain executable code.
2. **Resolved obligation requirement** — a later evaluator/host result containing the capability identity and concrete typed parameter values. Any unresolved required parameter prevents a resolved constraint result; it is indeterminate when required input is missing/stale/untrusted and a validation/evaluation failure when the expression or schema is invalid/unsupported.
3. **Enforcement outcome** — the existing runtime boundary's verified result (`SATISFIED`, pending, refused, failed or outcome unknown, as supported there). This is not a value the policy module can produce. Only the authoritative enforcement boundary can discharge an obligation.

PAC-1 defines the declarative and typed value shapes only. It adds no generic obligation handler, resolver, dispatcher, orchestration, approval state machine or enforcement evidence.

## 5. PAC-2/PAC-3 conformance obligations

These are semantics for the later evaluator/codec milestones, not PAC-1 behavior:

- Structural and type validation traverse the entire policy before target filtering or Boolean short-circuiting. Invalid structure is never hidden by a false/true branch.
- Fact outcomes remain distinct: absent optional fact returns `FALSE` only for an explicit presence check; reading it as a value is `INDETERMINATE(OPTIONAL_VALUE_ABSENT)`. Missing required facts, invalid supplied fact types, stale facts and unauthorized provenance have distinct indeterminate diagnostics. Unknown fact IDs or ill-typed expressions fail validation before evaluation.
- `AND` is decided by a `FALSE` operand and `OR` by a `TRUE` operand under strong Kleene dominance; every operand is evaluated, so this is semantic dominance, not execution short-circuiting. An indeterminate operand does not decide because a later operand can determine the truth value. An evaluation failure is absorbing whenever encountered and never becomes a truth value.
- All applicable rules are considered in stable `RuleId` order. Rule declaration order does not change semantics. Any failure yields a failed result with no partial constraints; otherwise any indeterminate condition yields an indeterminate result with no partial constraints; only fully determinate rules yield a resolved result. Failure precedence is `Failed` > `Indeterminate` > `Resolved`.
- Structural limits are checked across the complete policy before evaluation. Applicable-rule step cost is checked before rule evaluation, so short-circuiting cannot bypass a resource limit. Exceeding any bound produces explicit failure, never partial constraints.
- PAC-local rule applicability and constraint accumulation are distinct from PDP policy assignment, mandatory-source completeness, cross-authority restrictive composition and final authorization.

The PAC-2 implementation plan must select and document concrete hard maxima before release. PAC-1 does not freeze those values.

## 6. Serialization qualification (PAC-2/PAC-3)

Keep two qualifications separate:

| Qualification | Required proof | Evaluation requirement |
|---|---|---|
| Foundation codec round trip | Every foundation model/expression/constraint node survives encode/decode without semantic loss; canonical bytes are deterministic for the same codec version; unknown/malformed nodes and oversized artifacts are rejected | Production evaluator supports the foundation catalog |
| Advanced structural encoding feasibility | Representative quantifiers, scoped/bound variables, temporal expressions and obligations with typed argument expressions are losslessly representable | No production evaluator for those advanced nodes is required for this structural proof |

The structural model/codec may recognize a documented preview advanced node while validation reports it unsupported for evaluation/activation. Unknown discriminators remain rejected. Bound variables carry explicit IDs and lexical scope; unbound/duplicate references are structurally invalid. Temporal nodes carry typed instants/durations and no implicit clock. Obligation argument expressions reference schema-declared parameter IDs/types and trusted capability IDs, never handler class names.

JSON remains the provisional codec and the initial artifact format remains experimental. Do not promise cross-release compatibility or freeze the format until both qualifications pass and an owner approves that commitment. Artifact digests identify canonical content; they do not prove signer identity or policy activation authority.

## 7. Milestone separation

- **PAC-1:** module bootstrap and canonical model only, as specified here.
- **PAC-2:** after PAC-1 review, DSL, bounded evaluator, schema/structural/type validation, preview codec and their conformance/adversarial tests.
- **PAC-3:** standalone qualification against the scenario corpus; author/validate/round-trip/evaluate without execution dependencies.
- **PAC-4:** separately authorized provider-input runtime integration. It requires the complete restrictive composition table and explicit decision on refusal/evidence attribution limitations in [the integration contract](POLICY-AS-CODE-INTEGRATION.md).
- **PAC-5:** scenario-driven advanced expressions/planning and any additional enforcement boundaries.

No milestone adds policy activation, a second PDP, generic obligation orchestration or dashboard authoring without a separately approved contract.

## 8. PAC-1 acceptance and scope record

- [x] Architecture owner accepts the exact model and dependency boundary in this proposal.
- [x] The repository/release owner places PAC-1 in the TramAI 0.8 target scope; the authoritative 0.8 roadmap is updated accordingly.
- [x] Catalogue classification and current-branch release inclusion are reviewed: governance-security, security owner, preview maturity/API, internal-only on the 0.7.0-SNAPSHOT line, with 0.8 as the release target.
- [x] PAC-1 is limited to module bootstrap and canonical model; PAC-2/PAC-3/PAC-4 work stays out.
- [x] Deep immutability, constructor invariants, consumer compatibility and dependency-isolation tests are included in the PAC-1 implementation plan.
- [x] ADR-022 is accepted by the owner on 2026-12-11.

This is the acceptance record, not a test report. PAC-1 implementation tests must pass before PAC-1 is complete. PAC-2/PAC-3 codec/evaluator qualifications and PAC-4 runtime enforcement remain deferred and unproven.
