# TramAI Policy-as-Code — PAC-1 Model Contract

> **Status:** Preview implementation contract for the PAC-1 work branch. Public JVM signatures remain subject to review and are not release-frozen.
> **Accepted architecture:** [PAC-1 boundary](POLICY-AS-CODE-PAC-1-BOUNDARY.md)
> **Semantics:** [Canonical model and expression semantics](POLICY-AS-CODE-SEMANTICS.md)

This document assigns package ownership and the initial public type skeleton so the PAC-1 implementation can proceed in parallel without redefining shared policy concepts. The canonical model is data only. It has no DSL, evaluation, validation pipeline, codec, runtime integration or policy-set composer.

## Package ownership

| Package | Owns |
|---|---|
| `dev.tramai.policy.model` | Stable identifiers, policy/schema identity, scope, rules, definitions, constraints, capability references and declarative obligations |
| `dev.tramai.policy.schema` | Closed scalar type descriptors, host-owned fact/enum/obligation descriptors and immutable policy schema |
| `dev.tramai.policy.expression` | Closed immutable foundation expression tree |

All public collections are defensively copied into Java-unmodifiable collections. Constructors also validate runtime element, key and value types so malformed Java raw-generic inputs, including nulls and unrelated mutable objects, cannot enter the model. Numeric literals accept only exact `BigInteger` and `BigDecimal` classes because those JVM classes are subclassable. Nested model objects are immutable scalar values or other immutable model objects. No public type stores a Kotlin function, lambda, provider/runtime object, filesystem handle or mutable caller collection.

## Identity and policy model

The model package contains distinct validated immutable string identifiers: `PolicyId`, `PolicyRevision`, `RuleId`, `SchemaId`, `SchemaRevision`, `ArtifactDigest`, `BoundaryId`, `ScopeNamespace`, `ScopeId`, `FactId`, `FactSourceId`, `EnumTypeId`, `EnumValueId`, `ObligationId`, `CapabilityId` and `ParameterId`. They are regular Kotlin data classes so Java consumers can construct them using ordinary constructors; identifiers reject blank values, surrounding whitespace and ISO control characters. `ArtifactDigest` requires the explicit `sha256:` prefix and 64 lowercase hexadecimal digits; it is only a content digest, not an authorization signature.

```kotlin
data class PolicySchemaIdentity(
    val id: SchemaId,
    val revision: SchemaRevision,
    val contentDigest: ArtifactDigest,
)

data class PolicyScopeRef(val namespace: ScopeNamespace, val id: ScopeId)
data class CapabilityRef(val id: CapabilityId)

class PolicyDefinition(
    val id: PolicyId,
    val scope: PolicyScopeRef,
    val revision: PolicyRevision,
    val schemaIdentity: PolicySchemaIdentity,
    rules: Collection<PolicyRule>,
)

class PolicyRule(
    val id: RuleId,
    val boundary: BoundaryId,
    val condition: PolicyExpression<Boolean>,
    constraints: Collection<PolicyConstraint>,
)
```

Definitions reject duplicate rule IDs. Rules preserve their boundary and typed condition. Constructors enforce only local shape/type invariants; schema compatibility is future PAC-2 validation. Metadata stays outside executable model nodes.

## Scalar schema and trusted descriptors

`PolicyType<T>` is a closed sealed type family for Boolean, `BigInteger`, `BigDecimal`, string, `Instant`, `Duration` and a schema-defined `PolicyEnumValue`. `EnumPolicyType` identifies an enum type; `PolicyEnumValue` carries that enum identity and one stable value ID. Enum members and all trust facts are defined by the host schema.

`PolicyFactDescriptor<T>` declares fact ID/type, accepted `FactSourceId`s, a `FactValueRequirements` value containing optionality and freshness, supported boundaries and legal operators. Optionality and accepted provenance are exclusively schema-owned; `FactRef<T>` does not carry an alternate descriptor. `PolicySchema` defensively owns descriptors for facts, known boundaries, enum values and obligations; each fact descriptor declares the operators legal for that fact. Obligation descriptors bind an obligation ID to a trusted `CapabilityRef`, supported boundaries and typed parameter descriptors. Schema and policy constructors reject duplicate identities. Policy nodes may reference identifiers and state their locally asserted types, but cannot alter the trusted schema held by the host.

## Closed expression nodes

`PolicyExpression<T>` is sealed and carries its `PolicyType<T>`. PAC-1 contains only:

- `Literal<T>` and `FactRef<T>`;
- `Equal<T>` and `NotEqual<T>`;
- `OrderedComparison<T>` for numeric and temporal types;
- `InSet<T>` over a defensively copied finite collection of typed literals;
- `And`, `Or` and `Not` over Boolean expressions;
- `IsPresent<T>` for a fact reference; validation later confirms that its optionality is declared in the host schema.

Constructors enforce locally checkable operand/result type compatibility and copy every collection. Whether a fact, operator, enum value, boundary or capability is legal for one trusted schema is a later validation concern. These nodes contain no evaluation behavior.

## Constraints and obligations

`PolicyConstraint` is sealed to `Deny` and `RequireMinimization`. `RequireMinimization` requires at least one `ObligationSpec`. An obligation spec names a schema-registered `ObligationId`, a stable `CapabilityRef` identifier, and a defensively copied map from `ParameterId` to typed expression. PAC-1 does not model independent capability versions. Capability compatibility is currently scoped to the host-owned schema identity and revision; the host descriptor remains authoritative. If runtime integration requires capability versioning independent of schema revision, that contract must be decided before PAC-4. Policies cannot select or redefine a capability version.

The PAC-1 model does not define a resolved obligation requirement or enforcement outcome API. Resolution belongs to a later evaluator/host contract; enforcement outcomes belong to existing runtime boundaries. There are no generic handlers, resolvers, dispatchers or enforcement components in this module.

## PAC-1 verification seams

| Seam | Required evidence |
|---|---|
| Identifier constructors | Invalid stable identifiers are rejected with constructor tests |
| Definition/schema construction | Duplicate identities and invalid local shape fail explicitly |
| Collection boundary | Mutating every source collection after construction does not change model state; Java mutation through exposed views is rejected |
| Nested model boundary | Mutation of source maps, sets, lists and nested parameter/constraint structures cannot alter values |
| Expression model | Each closed node retains only typed immutable data; no function/closure object is reachable |
| Module boundary | Resolved production classpaths and architecture verification contain zero TramAI project dependencies |
| JVM consumer surface | Kotlin and Java consumer sources compile against the preview model; API dump and publication metadata reflect the catalog classification |

These tests qualify the model and its module boundary. They do not prove expression evaluation or runtime enforcement.

## Java boundary and dependency isolation

Public collection constructors check each runtime element, key and value before copying it into an unmodifiable snapshot. This is a local structural guarantee for Java interoperability, not schema-level semantic validation. The catalogue's current parser rejects an empty `allowedLayers` set, so `policy-foundation` keeps the required nonempty declaration. It is not the authoritative zero-dependency guarantee: `verifyTramaiPolicyDependencyIsolation` checks both production classpaths and is wired to the module's `check` and `test` tasks. `verifyPr` and CI run the module test task, so this stricter guard runs in the mandatory paths.

## PAC-2 questions to resolve

- Define whether decimal equality and membership use numeric comparison (`compareTo`) or scale-sensitive object equality (`equals`), and make canonical encoding follow that choice.
- Bound scalar cost as well as expression structure: integer bit length, decimal precision/scale, string size, and finite membership cardinality need explicit limits in addition to depth, node and evaluation-step limits.

These are PAC-2 evaluator/codec requirements and do not expand PAC-1.
