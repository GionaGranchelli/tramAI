# TramAI Policy-as-Code — Canonical Model and Expression Semantics

> **Status:** PAC-0 proposed contract; not a frozen public API or implementation approval.
> **Decision record:** [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)
> **Parent design:** [POLICY-AS-CODE.md](POLICY-AS-CODE.md)

This document defines the proposed meaning that the Kotlin DSL, artifact codec, evaluator, tests, simulation and future editor must share. Names and Kotlin signatures are illustrative. Changes to semantics require an explicit contract revision; an encoding or user interface cannot change them.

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
    val revision: PolicyRevision,
    val schemaVersion: SchemaVersion,
    val rules: List<PolicyRule>,
)

data class PolicyRule(
    val id: RuleId,
    val boundary: BoundaryId,
    val condition: PolicyExpression<Boolean>,
    val constraints: List<PolicyConstraint>,
)
```

These are shapes, not approved signatures. Production implementations must deeply protect collections and nested values from mutation. Rule IDs are unique within a policy. Validation yields a `ValidatedPolicy` tied to the schema version used to validate it. A validated policy cannot be mutated. Descriptions and author metadata are non-executable.

Stable IDs are opaque, validated identifiers. A policy revision identifies immutable content; changing content creates a new revision. A schema version identifies the descriptor and expression contract needed to interpret that revision. Artifact digests identify canonical content but do not prove authorization or signer identity.

### 2.1 Policy constraints

Rules contribute typed restrictions or requirements. The initial semantic catalog may include:

- deny a governed operation;
- restrict an already-authorized candidate set;
- require one or more registered minimization transformations;
- require a supported approval capability;
- require a supported enforcement capability;
- constrain a supported approval lifetime.

The catalog is closed by the schema and host capability descriptors. Unknown constraint kinds and unsupported required capabilities fail validation or activation. A policy obligation is not permission. There is no universal `ALLOW` constraint, and an empty constraint result means only “this policy added no restriction.”

Constraint composition is type-specific and preserves each mandatory restriction. Provider-set restrictions intersect; prohibition dominates; compatible maximum lifetimes choose the shortest; minimization requirements accumulate; heterogeneous approval predicates must all remain enforceable. A policy cannot widen an authority owned by a different mandatory policy source.

### 2.2 Values, fact descriptors and snapshots

A fact descriptor declares a stable fact ID, policy type, permitted provenance, optionality and freshness rule where applicable. A fact snapshot is supplied explicitly to evaluation and carries the value with its authoritative source and observation/version metadata. The descriptor maps to existing TramAI fact semantics; it does not mint authority.

Candidate policy types include Boolean, exact integer/decimal, currency-qualified money, string, enum, instant, duration, optional values and bounded typed collections. Equality and operators require compatible declared types. No implicit coercion, floating-point money, reflection-derived types or executable class names are permitted.

The adapter, not the policy artifact or model output, establishes fact authority. Model-reported facts cannot satisfy a descriptor that accepts only runtime, trusted application or verified operator provenance. Freshness comparisons use supplied trusted timestamps; evaluation never calls a system clock.

## 3. Expression algebra

The expression tree is a closed, typed algebra. The first foundation covers literals, fact references, equality/inequality, ordered numeric and temporal comparisons, enum/collection membership, Boolean `and`/`or`/`not`, and explicit presence checks for schema-declared optional facts. The schema controls which operators are legal for each type.

The DSL may use lambdas as a construction syntax for quantifiers. Such a lambda receives a symbolic bound variable and runs only while building the tree. The artifact contains a structural collection reference, bound-variable ID and predicate. It never retains executable Kotlin.

Advanced nodes may add `all`/`any`, filtering, bounded count/distinct count, aggregation, exact arithmetic, identifier relationships and controlled function references after scenarios justify their semantics. Custom function execution is deferred; a serialized function reference alone cannot install code.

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

For `ALL`, any false item makes the result false, all true items make it true, and otherwise it is indeterminate. For `ANY`, any true item makes it true, all false items make it false, and otherwise it is indeterminate. Empty `ALL` is true and empty `ANY` is false; a domain requiring a nonempty collection must state that requirement separately. Collection cardinality is bounded.

### 3.2 Rule evaluation

- A `TRUE` rule condition contributes all of that rule’s constraints.
- A `FALSE` condition is neutral and contributes no constraints; it does not grant permission.
- An `INDETERMINATE` condition that could activate a mandatory restriction makes the policy evaluation indeterminate. The host cannot use that result to authorize the operation.
- All applicable constraints are retained. Rule order cannot change their semantic composition.

The result is a policy evaluation, not a final runtime decision:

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

No `Resolved` value, including one with no constraints, is an authorization. The existing TramAI PDP must still establish positive authority and compose all mandatory sources.

## 4. Determinism and limits

Evaluation is a pure operation over the validated policy, compatible schema/evaluator semantics, explicit fact snapshot and declared limits. It performs no network, filesystem, database, clock or process access. Runtime, tests, simulation and replay use the same evaluator.

Validation/evaluation enforce explicit maxima for expression depth, node count, rule count, collection cardinality, evaluation steps and serialized artifact size. Exceeding any maximum returns an explicit failure, never a partial or permissive result. Recursion, unbounded iteration, reflection, arbitrary scripts and unrestricted function calls are excluded.

Canonical digest encoding must have stable node discriminators and field ordering, exact numeric and temporal forms, explicit schema version, strict unknown-node rejection and post-decode type validation. JSON is provisional; freeze it only after representative advanced trees round-trip without semantic loss. The first codec must not load serialized JVM class names.

## 5. Diagnostics and capability validation

Validation diagnostics are structured and safe. Candidate fields are diagnostic code, policy ID, rule ID, expression path, severity and safe message. They must not include raw policy facts, customer values, secrets, prompts or other sensitive content.

Capability validation checks the target environment’s declared enforcement descriptors. If offline validation has no target capability manifest, compatibility is `UNKNOWN`; the validator cannot claim deployability. Unknown required nodes, schema versions, fact types, obligations and capability versions reject activation.

## 6. PAC-0 exit checks for this contract

- [ ] ADR-022 and runtime ownership boundaries are reviewed.
- [ ] Truth tables, missing/stale/untrusted fact semantics and empty-collection behavior are accepted.
- [ ] Foundation versus advanced expression catalog is explicitly approved before public API signatures are chosen.
- [ ] Canonical codec is selected only after the round-trip qualification requirement is retained.
- [ ] The evaluator result is kept distinct from PDP decisions, enforcement outcomes and evidence.
