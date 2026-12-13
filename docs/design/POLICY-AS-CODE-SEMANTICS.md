# TramAI Policy-as-Code — Canonical Model and Expression Semantics

> **Status:** Accepted PAC-1 model contract; names remain illustrative and public signatures are not frozen.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
> **Parent design:** [POLICY-AS-CODE.md](POLICY-AS-CODE.md)

This document defines the accepted PAC-1 foundation meaning and the future shared semantics for the Kotlin DSL, artifact codec, evaluator, tests, simulation and editor. Names and Kotlin signatures are illustrative. Changes to semantics require an explicit contract revision; an encoding or user interface cannot change them.

## 1. Ownership and alignment

`tramai-policy` owns the declarative policy model, schema descriptors, authoring-time structure, validation diagnostics, deterministic expression evaluation and policy constraints. It does not own the meaning or authority of TramAI facts. It references the existing Governance Vocabulary and Governance Facts design rather than defining competing `DataClassification`, provider identity, trust-zone, actor, workload or approval types.

| Concern | Semantic owner |
|---|---|
| Trusted fact production, provenance and freshness | TramAI runtime and trusted application integrations |
| Policy schema descriptors and structural expressions | `tramai-policy` |
| Constraint evaluation from supplied snapshots | `tramai-policy` |
| Final decision and cross-authority composition | Existing TramAI governance authority |
| Approval lifecycle and mandatory obligation enforcement | Existing TramAI runtime boundaries |
| Execution and enforcement evidence | Existing TramAI execution/evidence authorities |

The policy module must not depend on these runtime modules to use their vocabulary. Integration adapters map authoritative runtime values into schema-declared policy values.

## 2. Canonical model

The canonical representation is an immutable, versioned data model. It is independent of Kotlin DSL syntax, JSON encoding and dashboard forms.

```kotlin
data class PolicyDefinition(
    val id: PolicyId,
    val scope: PolicyScopeRef,
    val revision: PolicyRevision,
    val schemaIdentity: PolicySchemaIdentity,
    val rules: List<PolicyRule>,
)

data class PolicySchemaIdentity(
    val id: SchemaId,
    val revision: SchemaRevision,
    val contentDigest: ArtifactDigest,
)

data class PolicyScopeRef(
    val namespace: ScopeNamespace,
    val id: ScopeId,
)

data class PolicyEvaluationTarget(
    val scope: PolicyScopeRef,
    val boundary: BoundaryId,
)

data class PolicyRule(
    val id: RuleId,
    val boundary: BoundaryId,
    val condition: PolicyExpression<Boolean>,
    val constraints: List<PolicyConstraint>,
)
```

These are shapes, not approved signatures. Production implementations must deeply protect collections and nested values from mutation. Rule IDs are unique within a policy. Later validation yields a `ValidatedPolicy` tied to the exact schema identity used to validate it. A validated policy cannot be mutated. Descriptions and author metadata are non-executable.

Stable IDs are opaque, validated identifiers. A policy revision identifies immutable content; changing content creates a new revision. A policy binds to the exact trusted schema identity: schema ID, schema revision and canonical schema content digest. An evaluator resolves that identity from a trusted host registry and rejects a missing or mismatched schema before evaluation; the policy artifact cannot carry replacement fact descriptors or capabilities. Artifact digests identify canonical content but do not prove authorization or signer identity.

Each `PolicyRule` declares one schema-known `BoundaryId`. PAC-2 evaluates against an explicit `PolicyEvaluationTarget` containing the target boundary and host-defined exact policy-scope reference. The definition's policy scope must equal the target scope. A scope mismatch is a failed evaluation, not a silently skipped policy. Rules whose boundary differs from the target are inapplicable and are not evaluated; their facts cannot make this evaluation indeterminate. An unknown target or rule boundary is rejected before evaluation. If no rule matches a known target boundary, the result is resolved with no constraints; this is neutral and never permission. The host/PDP owns authoritative policy assignment, must prove mandatory policy-source completeness and decides which scope(s) apply. PAC-1 defines the scope and boundary model but does not implement evaluation or scope inheritance.

### 2.1 Policy constraints

Rules contribute typed restrictions or requirements. The initial semantic catalog may include:

- deny a governed operation;
- restrict an already-authorized candidate set;
- require one or more registered minimization transformations;
- require a supported approval capability;
- require a supported enforcement capability;
- constrain a supported approval lifetime.

The catalog is closed by the schema and host capability descriptors. Unknown constraint kinds and unsupported required capabilities fail validation or activation. A policy obligation is not permission. There is no universal `ALLOW` constraint, and an empty constraint result means only “this policy added no restriction.”

An obligation has three separate representations: a declarative `ObligationSpec` in policy content; a resolved obligation requirement with concrete typed parameter values after a later evaluator/host resolves expressions; and an enforcement outcome produced by the existing runtime boundary. Unresolved mandatory parameters prevent a resolved constraint result. The policy module does not produce enforcement outcomes or own generic handlers/orchestration.

Within one policy evaluation, constraints emitted by every true rule are retained; rule ordering and incidental set iteration cannot change their meaning. PAC-1 does not implement a policy-set composer or final decision composition. Provider-set intersection, prohibition precedence across authorities, approval-predicate composition and other cross-policy combination remain the existing TramAI PDP's responsibility. The rules below describe intended restrictive semantics for later contracts, not PAC-1 implementation scope. A policy cannot widen an authority owned by a different mandatory policy source.

### 2.2 Values, fact descriptors and snapshots

A trusted host schema owns the fact ID, policy type, accepted source identifiers, optionality, freshness rule and supported target boundaries. A fact snapshot is supplied explicitly to evaluation and carries the value with its source identifier and observation/version metadata. Those identifiers are schema references, not proof of trust. The trusted host adapter is responsible for authenticating/establishing the source and constructing the snapshot; the standalone policy module cannot authenticate an application or attest fact provenance. The descriptor maps to existing TramAI fact semantics; it does not mint authority. Policy artifacts may reference descriptors and enum values allowed by the schema, but cannot redefine types, add accepted sources, relax freshness, introduce operators or register enforcement capabilities.

Candidate policy types include Boolean, exact integer/decimal, currency-qualified money, string, enum, instant, duration, optional values and bounded typed collections. Equality and operators require compatible declared types. No implicit coercion, floating-point money, reflection-derived types or executable class names are permitted.

The adapter, not the policy artifact or model output, establishes fact authority. Model-reported facts cannot satisfy a descriptor that accepts only runtime, trusted application or verified operator provenance. Freshness comparisons use supplied trusted timestamps; evaluation never calls a system clock.

An absent optional fact is determinate only for its explicit presence expression, which returns `FALSE`; reading it as a value in any other expression is `INDETERMINATE(OPTIONAL_VALUE_ABSENT)`. An absent required fact is `INDETERMINATE(MISSING_REQUIRED_FACT)`. A supplied value with an incompatible runtime type is `INDETERMINATE(INVALID_FACT_TYPE)`. A disallowed source is `INDETERMINATE(UNAUTHORIZED_PROVENANCE)`. A value older than its schema freshness bound at the explicit evaluation time is `INDETERMINATE(STALE_FACT)`. These are distinct diagnostics and apply only when the fact is read by an applicable rule. By contrast, an expression that references an unknown fact ID or has an ill-typed operator fails structural/type validation; it cannot become a `ValidatedPolicy`.

## 3. Expression algebra

The expression tree is a closed, typed algebra. The PAC-1 foundation covers literals, scalar fact references, equality/inequality, ordered exact numeric and temporal comparisons, membership in a finite typed literal set, Boolean `and`/`or`/`not`, and explicit presence checks for schema-declared optional facts. The schema controls which operators are legal for each type. Collection membership and all collection operators are deferred.

The DSL may use lambdas as a construction syntax for quantifiers. Such a lambda receives a symbolic bound variable and runs only while building the tree. The artifact contains a structural collection reference, bound-variable ID and predicate. It never retains executable Kotlin.

Advanced nodes may add `all`/`any`, filtering, bounded count/distinct count, aggregation, exact arithmetic, identifier relationships and controlled function references after scenarios justify their semantics. PAC-1 does not implement these nodes. Custom function execution is deferred; a serialized function reference alone cannot install code.

### 3.1 Truth values

Expression evaluation returns `TRUE`, `FALSE` or `INDETERMINATE`. Missing required facts, invalid types, untrusted provenance and stale required facts are indeterminate; they are never silently converted to false, zero or empty collections.

| Operator | Result semantics |
|---|---|
| `NOT TRUE` / `NOT FALSE` | `FALSE` / `TRUE` |
| `NOT INDETERMINATE` | `INDETERMINATE` |
| `AND` | `FALSE` if any operand is false; `TRUE` if all are true; otherwise indeterminate |
| `OR` | `TRUE` if any operand is true; `FALSE` if all are false; otherwise indeterminate |
| Typed comparison or membership | Compare only compatible, present, valid values; otherwise indeterminate |
| Presence check | Defined only for a schema-declared optional fact; it distinguishes absence from invalid or untrusted input |

For future `ALL`, any false item makes the result false, all true items make it true, and otherwise it is indeterminate. For future `ANY`, any true item makes it true, all false items make it false, and otherwise it is indeterminate. Empty `ALL` is true and empty `ANY` is false; a domain requiring a nonempty collection must state that requirement separately. Collection cardinality is bounded.

### 3.2 Boolean evaluation, failures and order

The validator traverses the complete definition and every expression before producing `ValidatedPolicy`; structural/type errors cannot be hidden by Boolean dominance. Evaluation applies strong Kleene semantics in each expression's stored operand order: every operand is evaluated, and a `FALSE` operand decides an `AND` while a `TRUE` operand decides an `OR`. The deciding operand's truth value dominates; the other operands' unresolved dependencies do not make the decided compound indeterminate, and their diagnostics are discarded. An `INDETERMINATE` operand does not decide because a later `FALSE` in `AND` or `TRUE` in `OR` determines the truth value. An evaluation `Failed` result is absorbing whenever encountered; it is never converted to a truth value or hidden by another operand. This is semantic dominance, not execution short-circuiting: every operand is evaluated, so resource cost and fact reads are independent of the dominance outcome.

Before evaluating applicable rules, the evaluator counts the full validated policy's structural limits and computes the applicable rules' deterministic step budget. Static limit failure returns `Failed(EVALUATION_LIMIT)` before any rule evaluation, even if a Boolean branch would later dominate. Rule order is not semantic: applicable rules are evaluated in stable `RuleId` order, every applicable rule is considered, and constraints/diagnostics are returned in canonical order. If any applicable rule fails, the whole policy result is `Failed` with no partial constraints. Otherwise, if any applicable rule is indeterminate, the whole result is `Indeterminate` with no partial constraints. Only when all applicable rules are determinate is `Resolved` returned. This establishes failure precedence `Failed` > `Indeterminate` > `Resolved`.

Validation and evaluation failures are separate. Validation rejects malformed/ill-typed definitions and returns no `ValidatedPolicy`; evaluation accepts only a validated policy and returns `Resolved`, `Indeterminate` or `Failed` as defined below. A supplied fact with a wrong runtime type is an indeterminate fact only when a matching applicable expression reads it; it does not convert an invalid policy AST into an evaluation result.

### 3.3 Rule evaluation

- A `TRUE` rule condition contributes all of that rule’s constraints.
- A `FALSE` condition is neutral and contributes no constraints; it does not grant permission.
- An `INDETERMINATE` condition that could activate a mandatory restriction makes the policy evaluation indeterminate. The host cannot use that result to authorize the operation.
- All applicable constraints are retained. Rule order cannot change their semantic composition.

The result is a policy evaluation, not a final runtime decision. A validation failure occurs before evaluation and yields no `ValidatedPolicy`; evaluation failures and indeterminate facts have distinct result variants. No partial constraints are returned for either result, so a consumer cannot discard an unresolved restriction and use only the resolved subset:

```kotlin
sealed interface PolicyEvaluation {
    data class Resolved(
        val constraints: List<PolicyConstraint>,
        val matchedRules: Set<RuleId>,
    ) : PolicyEvaluation

    data class Indeterminate(val reasons: List<PolicyDiagnostic>) : PolicyEvaluation
    data class Failed(val reason: PolicyDiagnostic) : PolicyEvaluation
}
```

No `Resolved` value, including one with no constraints, is an authorization. Within the policy library, evaluation determines rule applicability at the explicit target and accumulates constraints only. The existing TramAI PDP owns authoritative policy assignment, mandatory-source completeness, cross-policy/cross-authority composition and final authorization. PAC-1's exact implementation subset and deferred features are listed in the [PAC-1 boundary proposal](POLICY-AS-CODE-PAC-1-BOUNDARY.md).

## 4. Determinism and limits

Evaluation is a pure operation over the validated policy, compatible schema/evaluator semantics, explicit fact snapshot and declared limits. It performs no network, filesystem, database, clock or process access. Runtime, tests, simulation and replay use the same evaluator.

Validation/evaluation enforce explicit maxima for expression depth, node count, rule count, collection cardinality, evaluation steps and serialized artifact size. Exceeding any maximum returns an explicit failure, never a partial or permissive result. Recursion, unbounded iteration, reflection, arbitrary scripts and unrestricted function calls are excluded.

Canonical digest encoding must have stable node discriminators and field ordering, exact numeric and temporal forms, explicit schema ID/revision/content digest, strict unknown-node rejection and post-decode type validation. JSON is provisional; freeze it only after representative advanced trees round-trip without semantic loss. The first codec must not load serialized JVM class names.

### 4.1 Separate codec qualifications

The foundation codec qualification proves lossless round-trip and deterministic canonical encoding for the PAC-2 foundation evaluator catalog. It does not prove that advanced nodes are semantically evaluable. A separate structural-encoding feasibility qualification must round-trip representative `ALL`/`ANY` quantifiers with scoped/bound variables, temporal comparison expressions, and obligations with typed argument expressions. The structural codec may decode these known preview nodes while the PAC-2 validator reports them as unsupported for evaluation/activation. Unknown discriminators remain rejected. JSON stays experimental until both qualifications and a future compatibility decision are reviewed.

For bound variables, the serialized form must carry an explicit variable identifier and lexical binding scope; an unbound or duplicate/conflicting reference is structurally invalid. Temporal nodes carry typed instants/durations and no implicit clock access. Obligation argument expressions carry a trusted capability reference and schema-declared parameter IDs/types; artifacts cannot include executable handlers.

Illustrative feasibility shapes (not PAC-1 evaluators or frozen JSON):

```json
{
  "node": "ALL",
  "collection": { "node": "FACT", "id": "payment.beneficiaries" },
  "variable": { "id": "beneficiary", "type": "Beneficiary" },
  "predicate": {
    "node": "EQ",
    "left": { "node": "BOUND_FACT", "variableId": "beneficiary", "path": "screeningStatus" },
    "right": { "node": "ENUM_LITERAL", "type": "ScreeningStatus", "value": "PASSED" }
  }
}
```

```json
{
  "node": "GTE",
  "left": { "node": "BOUND_FACT", "variableId": "beneficiary", "path": "screenedAt" },
  "right": {
    "node": "SUBTRACT_DURATION",
    "instant": { "node": "FACT", "id": "evaluationTime" },
    "duration": { "node": "DURATION_LITERAL", "seconds": 2592000, "nanos": 0 }
  }
}
```

```json
{
  "node": "REQUIRE_CAPABILITY",
  "capability": { "id": "bank.payment-budget-reservation", "version": "1" },
  "arguments": [
    { "parameterId": "account", "expression": { "node": "FACT", "id": "payment.accountId" } },
    { "parameterId": "amount", "expression": { "node": "FACT", "id": "payment.amount" } }
  ]
}
```

These examples demonstrate nested node, binder, temporal and typed-obligation argument structure only. PAC-2/PAC-3 may encode them for feasibility while refusing evaluator validation/activation until those semantics are implemented.

## 5. Diagnostics and capability validation

Validation diagnostics are structured and safe. Candidate fields are diagnostic code, policy ID, rule ID, expression path, severity and safe message. They must not include raw policy facts, customer values, secrets, prompts or other sensitive content. Schema validation checks the trusted schema identity/revision/content digest first. Policy structural/type validation then runs over every rule and AST node before target-specific evaluation filters rules by boundary. A validation result is either `ValidatedPolicy` bound to that exact schema identity or `Rejected(diagnostics)`; it is never an evaluator truth value.

Capability validation checks the target environment’s declared enforcement descriptors. If offline validation has no target capability manifest, compatibility is `UNKNOWN`; the validator cannot claim deployability. Unknown required nodes, schema identities/revisions, fact types, obligations and capability versions reject activation.

## 6. PAC-0 acceptance record and deferred qualification

- [x] ADR-022 and runtime ownership boundaries are reviewed and accepted.
- [x] Truth tables, missing/stale/untrusted fact semantics and empty-collection behavior are accepted as design semantics.
- [x] The foundation expression catalog is bounded; advanced nodes remain explicitly deferred before public API signatures are chosen.
- [x] Codec choice remains provisional; foundation round-trip and advanced structural feasibility are separate required future qualifications. No codec qualification is claimed passed.
- [x] The future evaluator result remains distinct from PDP decisions, enforcement outcomes and evidence.

This record accepts the contracts only. It does not claim that a validator, evaluator, codec or runtime enforcement path exists or has passed qualification.
