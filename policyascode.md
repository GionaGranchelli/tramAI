## **1. Situation**

Giona, we have settled the fundamental architectural direction: **Policy-as-Code will become an independent capability inside the TramAI monorepo, implemented as a single Gradle module.**

It must be possible to develop it in parallel with TramAI 0.7 and 0.8, without introducing unnecessary dependencies or interrupting existing release commitments.

The long-term ambition is a Terraform-inspired AI governance platform where policies can be defined through code, tested, simulated, approved, activated and eventually managed entirely through a no-code dashboard.

## **2. Context & Complication**

I verified the existing `release/0.7.0` module configuration and the provider-input governance work delivered through P0-A.

There are already important building blocks we must preserve:

| Existing capability                    | Design implication                                                |
| -------------------------------------- | ----------------------------------------------------------------- |
| Typed provider-input release decisions | Reuse existing decision semantics                                 |
| Deterministic `ProviderInputProjector` | Reuse existing minimisation enforcement                           |
| `ObligationMinimizer`                  | Reuse rather than duplicate obligation handling                   |
| `ProviderInputTransportGate`           | Preserve the authoritative pre-transport enforcement boundary     |
| Durable human approval lifecycle       | Integrate rather than build another approval system               |
| Execution evidence                     | Extend policy provenance without creating another audit authority |
| Existing dashboard module              | Extend it when no-code authoring is introduced                    |

Relevant repository references: [Gradle module configuration](https://github.com/GionaGranchelli/tramAI/blob/release/0.7.0/settings.gradle.kts?utm_source=chatgpt.com), [P0-A2 minimisation enforcement](https://github.com/GionaGranchelli/tramAI/pull/600?utm_source=chatgpt.com), [P0-A3 transport enforcement](https://github.com/GionaGranchelli/tramAI/pull/601?utm_source=chatgpt.com), and [P0-A4 release evidence](https://github.com/GionaGranchelli/tramAI/pull/602?utm_source=chatgpt.com).

One particularly important existing architectural decision is documented in [PR #405](https://github.com/GionaGranchelli/tramAI/pull/405?utm_source=chatgpt.com): provider-input release must derive from the same effective policy authority used for classification, trust and routing.

**The new module must not become a competing governance authority.** It must provide a new way to express and evaluate policies that ultimately feed TramAI's existing authoritative enforcement mechanisms.

## **3. Question / Goal**

The design must satisfy six architectural objectives:

1. **Independence:** The new module must not depend on other TramAI runtime modules.
2. **Expressiveness:** Policies must support more than simple Boolean conditions, including collections, relationships, temporal constraints and mandatory obligations.
3. **Portability:** Policy semantics must be representable independently of executable Kotlin code.
4. **Enforceability:** A policy decision must never be confused with proof of successful enforcement.
5. **Accessibility:** Every supported native policy must eventually be representable through a dashboard form.
6. **Parallel development:** Policy-as-Code development must not become a release blocker for 0.7.

I also checked the [0.8 governance roadmap](https://github.com/GionaGranchelli/tramAI/blob/release/0.7.0/docs/ROADMAP-0.8.0-GOVERNANCE-DX-AND-INTELLIGENCE.md?utm_source=chatgpt.com), the existing [Governance Vocabulary and Facts design](https://github.com/GionaGranchelli/tramAI/blob/release/0.7.0/docs/design/GOVERNANCE-VOCABULARY-AND-FACTS.md?utm_source=chatgpt.com), and [CFG-0001 Configuration Authority](https://github.com/GionaGranchelli/tramAI/blob/release/0.7.0/docs/strategy/governance-assurance/CONFIGURATION-AUTHORITY.md?utm_source=chatgpt.com).

The proposed functionality aligns particularly well with 0.8. We should develop it concurrently but formally integrate it through the 0.8 release track, without expanding the 0.7 release cut.

## **4. Answer / Technical Design**

The following is the proposed architecture and detailed technical design. I would eventually introduce it into the repository under:

`docs/design/POLICY-AS-CODE.md`

## **TramAI Policy-as-Code**

Target architectureThe policy library evaluates declarative requirements. TramAI remains authoritative for the final governance decision and its enforcement.

# TramAI Policy-as-Code — Technical Design Specification

| Property                    | Value                           |
| --------------------------- | ------------------------------- |
| Status                      | Proposed architecture           |
| Module                      | `tramai-policy`                 |
| Repository                  | Existing TramAI monorepo        |
| Implementation language     | Kotlin / JVM                    |
| Target integration          | TramAI 0.8                      |
| Development model           | Independent parallel track      |
| Initial authoring mechanism | Kotlin DSL                      |
| Future authoring mechanism  | Schema-driven no-code dashboard |
| External infrastructure     | None required                   |

## 1. Executive decision

Introduce a standalone, deterministic, declarative policy library within the TramAI monorepo.

The library shall provide the building blocks necessary to define, validate, evaluate, compose, serialize and test governance policies without performing the operations governed by those policies.

TramAI shall retain ownership of trusted runtime facts, authoritative governance decisions, policy enforcement, execution lifecycle and evidence.

The design shall support future independent policy deployment and visual policy authoring without requiring a redesign of the underlying semantic model.

The architectural objective is to provide a Terraform-inspired experience for AI governance:

**Define → Validate → Test → Plan → Approve → Activate → Enforce → Verify**

The initial implementation shall establish the foundation of this lifecycle rather than productize every stage.

## 2. Architectural principles

- One new Gradle module, not a collection of policy-related modules.
- One canonical policy representation.
- One authoritative governance meaning across runtime, testing and simulation.
- No dependency from `tramai-policy` to other TramAI production modules.
- No mandatory external policy service.
- No arbitrary executable policy closures at evaluation time.
- No implicit network, database, clock or filesystem access during evaluation.
- No policy-controlled loading of executable classes or untrusted plugins.
- No ability for a policy to bypass mandatory runtime restrictions.
- Explicit separation of policy evaluation, enforcement and enforcement evidence.
- Every supported native policy must be structurally representable by a future visual editor.

## 3. Module structure

Create one Gradle module:

```
tramai-policy/
├── build.gradle.kts
└── src/
    ├── main/kotlin/dev/tramai/policy/
    │   ├── model/
    │   ├── schema/
    │   ├── expression/
    │   ├── dsl/
    │   ├── validation/
    │   ├── evaluation/
    │   ├── composition/
    │   ├── serialization/
    │   └── testing/
    └── test/
        ├── contract/
        ├── conformance/
        ├── scenarios/
        └── adversarial/
```

These are logical packages. They do not imply that every package requires public APIs or numerous classes.

Keep most implementation details internal. Public contracts should initially be classified as experimental or preview according to TramAI's API stability rules.

### 3.1 Dependency direction

```
tramai-engine
      |
      v
tramai-security -------> tramai-core
      |
      v
tramai-policy
```

This is the proposed integration direction, subject to the existing module-layer rules.

The policy module shall not import runtime, security, provider, persistence, control-plane or Spring components.

Existing TramAI vocabulary shall remain authoritative. The security integration layer shall map existing classifications, provider identities, trust zones and other facts into policy schema descriptors. Do not invent competing definitions of these concepts.

The module shall use TramAI's existing Gradle conventions, quality gates and publication infrastructure. No separate release pipeline is required.

## 4. Conceptual architecture

The functionality consists of five distinct responsibilities.

| Responsibility                           | Owner                                               |
| ---------------------------------------- | --------------------------------------------------- |
| Policy authoring and validation          | `tramai-policy`                                     |
| Trusted fact collection (PIP)            | TramAI runtime and trusted application integrations |
| Declarative policy evaluation            | `tramai-policy`                                     |
| Authoritative decision composition (PDP) | Existing TramAI governance authority                |
| Enforcement (PEP) and evidence           | Existing TramAI execution boundaries                |

The policy library can operate standalone against supplied facts for testing and simulation.

When integrated into TramAI, it contributes policy constraints to the existing decision authority. It does not independently grant permission to invoke providers or execute tools.

### 4.1 Evaluation flow

```
Kotlin DSL
    |
    v
Canonical policy definition
    |
    v
Structural and semantic validation
    |
    v
Validated policy
    |
    + <--- Trusted governance facts
    |
    v
Deterministic policy evaluation
    |
    v
Policy constraints
    |
    v
Existing authoritative composition
    |
    v
Boundary-specific governance decision
    |
    v
Mandatory obligation enforcement
    |
    v
Execution or refusal
    |
    v
Evidence
```

## 5. Canonical policy model

The canonical model is the central architectural asset.

It shall describe the semantics of policies independently of the Kotlin DSL, serialization format or future dashboard.

The DSL constructs the model. The evaluator consumes the model. The dashboard will eventually render and construct the model.

### 5.1 Core building blocks

The proposed model consists of:

| Type               | Responsibility                                      |
| ------------------ | --------------------------------------------------- |
| `PolicyDefinition` | Immutable policy definition                         |
| `PolicyId`         | Stable policy identity                              |
| `PolicyRevision`   | Immutable revision identity                         |
| `PolicyRule`       | Identifiable conditional governance rule            |
| `BoundaryId`       | Governed execution boundary                         |
| `PolicyExpression` | Typed expression tree                               |
| `FactRef`          | Reference to a trusted governance fact              |
| `PolicyConstraint` | Restriction or requirement produced by a rule       |
| `ObligationSpec`   | Declarative mandatory requirement                   |
| `PolicySchema`     | Supported facts, operators, effects and obligations |
| `ValidatedPolicy`  | Definition validated against a particular schema    |
| `PolicyEvaluation` | Produced constraints or explicit evaluation failure |

Illustrative Kotlin contracts:

```
data class PolicyDefinition(
    val id: PolicyId,
    val schemaVersion: SchemaVersion,
    val revision: PolicyRevision,
    val rules: List<PolicyRule>
)

data class PolicyRule(
    val id: RuleId,
    val boundary: BoundaryId,
    val condition: PolicyExpression<Boolean>,
    val constraints: List<PolicyConstraint>
)
```

Production implementations must defensively copy collections or use genuinely immutable representations. A Kotlin read-only `List` alone does not establish immutability.

Rule identifiers must be unique within a policy. Policies shall be immutable after validation.

Metadata such as descriptions may assist authoring but must never become executable governance logic.

### 5.2 Policy constraints instead of unrestricted permission

A policy rule may produce constraints such as:

- Deny execution.
- Restrict eligible deployments.
- Require data minimisation.
- Require human approval.
- Require an identified enforcement capability.
- Restrict approval lifetime.

An explicit permission, where supported, must be scoped to its own policy authority. It must not override a prohibition imposed by another mandatory authority.

A policy obligation is not permission.

The policy module shall not introduce a universal `ALLOW` decision capable of authorizing arbitrary runtime operations.

Final runtime decisions remain boundary-specific.

For example, provider-input release continues to use the existing typed outcomes:

```
Deny
AllowRaw
AllowWithMinimization
```

## 6. Policy expression system

### 6.1 Design objective

Support complex enterprise policies without turning TramAI into a general-purpose programming language.

The Kotlin DSL must build a typed expression tree rather than retain executable lambdas.

Illustrative expression model:

```
sealed interface PolicyExpression<T>

data class Literal<T>(
    val value: T
) : PolicyExpression<T>

data class FactRef<T>(
    val descriptor: FactDescriptor<T>
) : PolicyExpression<T>

data class Equal<T>(
    val left: PolicyExpression<T>,
    val right: PolicyExpression<T>
) : PolicyExpression<Boolean>

data class And(
    val expressions: List<PolicyExpression<Boolean>>
) : PolicyExpression<Boolean>

data class Or(
    val expressions: List<PolicyExpression<Boolean>>
) : PolicyExpression<Boolean>

data class Not(
    val expression: PolicyExpression<Boolean>
) : PolicyExpression<Boolean>
```

Additional typed nodes implement the supported comparison, collection and temporal operations.

These are illustrative contracts, not frozen public signatures.

Kotlin generics provide authoring-time assistance. Deserialized expressions must also undergo runtime schema and type validation because JVM type erasure prevents generics alone from proving wire-format correctness.

### 6.2 Supported expression categories

**Foundation:**

- Boolean conjunction, disjunction and negation.
- Typed equality and inequality.
- Ordered numeric and temporal comparisons.
- Enum and collection membership.
- Nested expressions.
- Explicit presence checks for optional facts.

**Advanced expressions, introduced through demonstrated scenarios:**

- `all` and `any` over typed collections.
- Collection filtering.
- Counting and distinct counting.
- Bounded aggregation.
- Typed arithmetic.
- Explicit temporal comparisons.
- Relationships between identifiers.
- Controlled function references.

The first version need not implement the complete advanced expression catalog.

The expression architecture must support adding new node types without changing the meaning of existing operators.

### 6.3 Collection expressions

Quantification shall be expressed structurally:

```
all(beneficiaries) { beneficiary ->
    beneficiary.screeningStatus eq PASSED
}
```

The lambda above executes while constructing the expression tree. It receives a symbolic variable, not an actual beneficiary.

The resulting policy contains an `ALL` expression, collection reference, bound variable and predicate.

There is no retained executable Kotlin lambda in the policy artifact.

Collection evaluation shall be bounded. Empty-collection semantics must be documented. For example, an `all` expression may be mathematically true for an empty collection, but a payment policy requiring beneficiaries must separately require a nonempty collection.

### 6.4 Evaluation limits

Validated policies shall be subject to explicit limits on:

- Expression depth.
- Expression node count.
- Rule count.
- Collection cardinality.
- Evaluation steps.
- Serialized artifact size.

Exceeding a limit shall produce an explicit evaluation failure, not a permissive result.

Do not support recursion, unbounded iteration, reflection, arbitrary script execution or unrestricted function calls.

## 7. Trusted governance facts

Policies operate on facts, not raw application infrastructure.

A policy may need to know:

```
data.classification
execution.providerDeploymentId
execution.providerZone
action.category
payment.amount
approval.reviewers
```

Each fact descriptor shall declare its identifier, type, permitted provenance, optionality and freshness requirements where relevant.

Example:

```
data class FactDescriptor<T>(
    val id: FactId,
    val type: PolicyType<T>,
    val acceptedSources: Set<FactSource>
)
```

The exact representation must align with the existing Governance Vocabulary and Facts design.

### 7.1 Fact authority

The evaluator shall distinguish between:

- Authoritative runtime-derived facts.
- Trusted application facts.
- Classifier-derived facts.
- Verified operator facts.
- Untrusted model assertions.

A model cannot promote its own output into an authoritative governance fact.

For example, a model asserting that a transaction has been approved must not satisfy a human approval requirement.

The application adapter must obtain approval state from the authoritative approval subsystem.

### 7.2 Time and freshness

Time must be explicitly supplied as a trusted evaluation fact.

```
evaluationTime = trusted clock snapshot
approvalExpiry = authoritative approval fact
```

The evaluator shall not call `Instant.now()` internally.

This enables deterministic simulation and replay given the same policy, schema, function implementations and fact snapshot.

Stale facts shall be rejected where freshness is required.

### 7.3 Missing and invalid facts

Missing required information shall not be interpreted as false, zero or an empty collection.

The expression system shall distinguish:

```
TRUE
FALSE
INDETERMINATE
```

An unresolved applicable security restriction shall prevent authorization.

For example:

```
deny when classification = RESTRICTED
```

If classification is unknown, the evaluator must not interpret the condition as false and thereby silently permit execution.

An explicit optional-fact presence check may handle absence where the schema permits it.

## 8. Kotlin policy DSL

The initial authoring mechanism shall be a Kotlin DSL backed by the canonical model.

### 8.1 Provider-input release example

Illustrative policy using existing TramAI concepts:

```
val providerPolicy = policy("provider-protection") {

    revision("1")

    providerInputRelease {

        deny("restricted-global-release") {
            allOf(
                data.classification eq RESTRICTED,
                provider.zone eq GLOBAL_CLOUD
            )
        }

        requireMinimization(
            "confidential-global-release"
        ) {
            whenever(
                allOf(
                    data.classification eq CONFIDENTIAL,
                    provider.zone eq GLOBAL_CLOUD
                )
            )

            require(REDACT_PII)
            require(REDACT_SECRETS)
        }
    }
}
```

The DSL shall provide typed references, discoverable operators and structured diagnostics.

This example contributes restrictions and minimisation requirements. It does not grant provider authorization or permit a release forbidden by the existing classification and trust-zone policy.

### 8.2 Advanced financial policy example

This hypothetical banking policy exercises more complex governance requirements:

```
val paymentPolicy = policy("bank-payments") {

    revision("1")

    toolExecution("executePayment") {

        deny("prohibited-jurisdiction") {
            any(payment.beneficiaries) { beneficiary ->
                beneficiary.jurisdiction.inside(
                    bank.prohibitedJurisdictions
                )
            }
        }

        deny("invalid-screening") {
            not(
                all(payment.beneficiaries) { beneficiary ->
                    allOf(
                        beneficiary.screeningStatus eq PASSED,
                        beneficiary.screenedAt gte
                            evaluationTime.minus(days(30))
                    )
                }
            )
        }

        requireApproval("high-value-payment") {
            whenever(payment.amount gt eur(10_000))

            minimumDistinctReviewers(2)
            excludeInitiator()
            expiresAfter(minutes(15))
            bindToExactOperation()
        }

        requireCapability("rolling-budget") {
            capability(bank.paymentBudgetReservation)

            argument("account", payment.accountId)
            argument("amount", payment.amount)
            argument("limit", eur(50_000))
            argument("window", hours(24))
        }
    }
}
```

The syntax illustrates the intended expressiveness, not functionality committed to the first implementation.

The approval and reservation descriptors must correspond to capabilities actually supported by the relevant enforcement integration.

No policy may successfully activate an unsupported obligation merely because it can be expressed in the DSL.

The payment example is a future conformance scenario. It does not authorize implementation of a full banking transaction engine inside TramAI.

## 9. Complex business logic and extension functions

The policy expression language should support common governance calculations without requiring customers to implement arbitrary algorithms inside policy definitions.

Three levels of expressiveness are proposed.

### Level 1 — Native expressions

Use typed comparisons, Boolean logic, membership and explicit facts.

### Level 2 — Advanced native expressions

Use bounded quantification, aggregation, arithmetic and temporal relationships.

### Level 3 — Registered policy functions

Where native expressions are genuinely insufficient, allow policies to reference trusted functions by stable identifier, semantic version and typed arguments.

For example:

```
bank.risk-model:2
```

The function implementation must be installed and trusted by the host. The serialized policy contains only its reference and arguments.

A missing function, incompatible version, invalid result or exceeded evaluation budget shall prevent authorization where the function is required.

Custom functions must not become an escape hatch for arbitrary I/O, nondeterminism or side effects.

Prefer externally calculated trusted facts whenever possible.

Custom function support is deferred until a concrete scenario establishes that facts and native expressions are insufficient. No plugin-loading infrastructure is required for V1.

## 10. Serialization and policy artifacts

### 10.1 Separation of semantics and encoding

JSON is not the policy language.

The canonical expression tree is the semantic model. JSON is a candidate encoding of that model.

Consider this expression:

```
allOf(
    payment.amount gt eur(10_000),
    action.category eq FINANCIAL_TRANSACTION
)
```

A possible serialized representation is:

```
{
  "node": "AND",
  "operands": [
    {
      "node": "GT",
      "left": {
        "node": "FACT",
        "id": "payment.amount"
      },
      "right": {
        "node": "LITERAL",
        "type": "MONEY",
        "currency": "EUR",
        "minorUnits": 1000000
      }
    },
    {
      "node": "EQ",
      "left": {
        "node": "FACT",
        "id": "action.category"
      },
      "right": {
        "node": "LITERAL",
        "type": "ACTION_CATEGORY",
        "value": "FINANCIAL_TRANSACTION"
      }
    }
  ]
}
```

This represents a structured expression tree, not a flat key-value configuration.

More complex nodes can represent quantifiers, bound variables, collection operations and function references.

JSON can represent those structures as long as their semantics and types are defined by the canonical model.

### 10.2 Serialization requirements

The initial codec shall support:

- Lossless semantic round-trip.
- Stable type discriminators.
- Explicit schema versions.
- Strict parsing and unknown-node rejection.
- Type validation after decoding.
- Defined representation of monetary amounts and temporal values.
- Deterministic canonical encoding for artifact digests.
- Safe handling of malformed or oversized input.

Financial values shall use exact numeric representations, not floating-point arithmetic.

Do not use executable class names or automatic polymorphic class loading as serialized type identifiers.

An artifact digest shall identify canonical content. It must not be confused with a signature proving who authorized that content.

### 10.3 Format selection

JSON is the provisional first choice because it is inspectable, portable and suitable for future web interfaces.

Before freezing the format, prove that representative advanced expression trees can round-trip without semantic loss.

CBOR, Protocol Buffers or other codecs may be introduced later if justified. Do not implement multiple codecs in V1.

## 11. Validation

Policy validation has four distinct responsibilities.

**Structural validation:** Required fields, unique identifiers, supported schema version and valid expression-tree shape.

**Type validation:** Fact types, literal types, operator operands, function arguments and result types.

**Semantic validation:** Boundary compatibility, supported constraints, scope restrictions and nonempty mandatory obligation parameters.

**Capability validation:** Whether the target execution environment supports the enforcement requirements declared by the policy.

Validation shall produce structured diagnostics:

```
code
policyId
ruleId
expressionPath
severity
safeMessage
```

Unknown required capabilities or unsupported obligations must prevent activation for the target environment.

An offline validator may report capability compatibility as unknown when it has no deployment manifest. It must not claim the policy is deployable in that case.

## 12. Deterministic evaluation

Illustrative contract:

```
interface PolicyEvaluator {

    fun evaluate(
        policy: ValidatedPolicy,
        facts: PolicyFacts
    ): PolicyEvaluation
}
```

The evaluator returns applicable constraints or an explicit failure.

```
sealed interface PolicyEvaluation {

    data class Resolved(
        val constraints: List<PolicyConstraint>,
        val matchedRules: Set<RuleId>
    ) : PolicyEvaluation

    data class Indeterminate(
        val reasons: List<PolicyReason>
    ) : PolicyEvaluation
}
```

A resolved empty constraint set means that no additional restriction was produced. It does not grant permission to execute.

Evaluation shall remain side-effect-free.

The same validated policy, compatible evaluator version and authoritative facts shall produce the same semantic result.

Do not implement separate evaluation logic for runtime, simulation or tests.

## 13. Restrictive policy composition

Enterprise policies may operate at organization, environment and workload scopes.

```
Organization policy
        ∩
Environment policy
        ∩
Workload policy
        =
Effective policy
```

The following semantics are mandatory:

- A prohibition overrides permission.
- Lower-level policies cannot widen higher-level authority.
- All applicable mandatory obligations must remain effective.
- Missing mandatory policy authority cannot be interpreted as permission.
- Conflicting or unsupported requirements prevent authorization.

A nonmatching restrictive rule is neutral. It does not automatically deny or authorize.

The host must separately establish that all mandatory policy scopes are present and that the operation has sufficient existing positive authority.

Composition must be specific to the constraint type.

| Constraint                | Restrictive composition                                       |
| ------------------------- | ------------------------------------------------------------- |
| Allowed provider set      | Intersection                                                  |
| Prohibited action         | Denial overrides                                              |
| Minimum reviewer count    | Highest required count, when reviewer criteria are compatible |
| Maximum approval lifetime | Shortest compatible lifetime                                  |
| Minimisation requirements | All required transformations                                  |
| Domain obligations        | Explicit registered composition or refusal                    |

For heterogeneous reviewer requirements, taking the highest reviewer count alone may be insufficient. Preserve each independent reviewer predicate and verify all requirements.

There shall be one composition authority for integrated runtime decisions. Reuse existing TramAI composition rules rather than reimplementing them as a competing policy engine.

## 14. Enforceable policy obligations

Complex policies often describe conditions that cannot be guaranteed by evaluating a static fact snapshot.

An obligation describes a mandatory action or guarantee that must be established before the governed operation can proceed.

Examples include:

```
REDACT_PII
REDACT_SECRETS
REQUIRE_HUMAN_APPROVAL
RESERVE_TRANSACTION_BUDGET
```

The policy module owns declarative obligation descriptions and parameter validation.

The existing TramAI enforcement integration owns their execution and verification.

### 14.1 Obligation specification

Illustrative generic contract:

```
data class ObligationSpec(
    val capability: CapabilityRef,
    val parameters: Map<ParameterId, PolicyValue>
)
```

`CapabilityRef` identifies a supported, versioned enforcement contract.

A capability descriptor declares:

- Supported enforcement boundary.
- Parameter schema.
- Enforcement phase.
- Required authority.
- Compatibility version.
- Supported composition semantics.

Policies cannot supply arbitrary executable implementation names, URLs or class paths.

Capability implementations are registered by trusted host application code.

### 14.2 Runtime handling

A possible future runtime-side handler contract:

```
interface ObligationHandler<P : ObligationParameters> {

    suspend fun enforce(
        requirement: P,
        context: EnforcementContext
    ): ObligationResult
}
```

Illustrative result categories:

```
SATISFIED
PENDING
REFUSED
FAILED
OUTCOME_UNKNOWN
```

Only a verified satisfied result can discharge a mandatory obligation.

`PENDING` may suspend execution through an existing durable continuation mechanism where supported.

`OUTCOME_UNKNOWN` must not authorize execution or trigger unsafe automatic retries.

The policy module shall not own this handler interface if doing so would introduce runtime dependencies. It belongs in the appropriate existing enforcement component.

Do not introduce a universal obligation orchestration engine in V1. Reuse `ObligationMinimizer` and the existing approval lifecycle, and introduce generic runtime handling only when concrete boundaries justify it.

## 15. Concurrency reference scenario

Consider the banking requirement that an account may transfer no more than €50,000 during any rolling 24-hour window.

A static evaluation is not enough because multiple operations may be evaluated concurrently.

The policy shall require an authoritative budget-reservation capability for each transaction.

Example application-side contract:

```
interface PaymentBudgetAuthority {

    suspend fun reserve(
        command: ReserveBudgetCommand
    ): ReservationResult
}
```

The reservation command contains:

```
accountId
currency
amountMinorUnits
limitMinorUnits
rollingWindow
operationId
idempotencyKey
```

The bank's implementation shall atomically evaluate committed expenditure plus active reservations and reserve the amount only when the total remains within the permitted limit.

Example:

```
Existing expenditure: EUR 36,000

Transaction A: EUR 12,000
Transaction B: EUR 12,000

A reservation:
36,000 + 12,000 = 48,000 → ACCEPTED

B reservation:
48,000 + 12,000 = 60,000 → REFUSED
```

Only the transaction with the valid reservation may execute.

The reservation must be bound to the exact operation, account, currency and amount.

A retry of the same operation must not create another reservation or execute another payment.

The authority must support safe consumption, release and recovery of reservations. An uncertain payment outcome must retain or otherwise safely account for its reservation until reconciliation.

A reservation expiry must not permit execution after authority has expired.

Where reservation and payment execution occur in different systems, the external transaction system must atomically validate or consume the reservation when committing the payment, or provide an equivalent guarantee.

TramAI cannot manufacture distributed transactional guarantees.

The guarantee depends on every relevant payment path participating in the same authoritative budget-control mechanism.

The banking reservation implementation belongs outside the policy library. A deterministic test double and a concurrency qualification scenario can demonstrate the integration contract.

## 16. Approval, suspension and re-evaluation

A policy decision is not permanently valid.

For a governed operation:

```
Evaluate policy
    ↓
Resolve mandatory approval
    ↓
Suspend if required
    ↓
Receive authoritative approval
    ↓
Revalidate current authority and facts
    ↓
Enforce remaining obligations
    ↓
Execute
```

Approval must be bound to the exact operation.

Where required, verify distinct reviewer identities, separation of duties and expiry.

Do not treat a historical approval as sufficient authority after relevant policy, operation, target or mandatory fact changes.

Reuse existing durable approval and continuation contracts.

The first implementation shall not introduce a second suspension state machine.

## 17. Integration with TramAI

### 17.1 Initial boundary: provider-input release

Use the existing provider-input release capability as the first production integration proof.

The relevant existing SPI is:

```
fun interface ProviderMinimizationPolicy {

    fun resolve(
        classification: DataClassification,
        deployment: ProviderDeployment
    ): MinimizationRequirement
}
```

A thin adapter can translate these authoritative facts into the policy evaluator's input and map supported constraints back into existing `MinimizationRequirement` outcomes.

Existing outcomes are:

```
MissingOrDenied
RawPermitted
Required(Set<MinimizationObligation>)
```

The adapter must not turn an empty constraint set into `RawPermitted` without existing explicit raw-release authority.

For the initial additive integration:

```
Existing release authority
        +
Additional DSL-authored constraints
        ↓
Restrictive effective requirement
```

An existing denial remains a denial. Required minimisation cannot be removed. New valid minimisation requirements may strengthen an existing permission.

The existing `ProviderInputRelease` and `ProviderInputProjector` shall continue to perform authoritative release and projection.

The existing `ProviderInputTransportGate` shall remain responsible for preventing transport when release or projection is refused.

### 17.2 Integration limitations

The current `ProviderMinimizationPolicy` exposes classification and deployment. It does not expose arbitrary workload facts, full policy provenance or arbitrary domain obligations.

Therefore the first adapter shall support only policies expressible using available authoritative facts and supported minimisation obligations.

Do not pass extra authority through thread-local state, global mutable variables or untrusted request fields.

Broader governance-fact integration requires an explicit reviewed evolution of the appropriate SPI.

### 17.3 Future integration boundaries

Expand based on concrete demonstrated value:

1. Provider-input release.
2. Provider eligibility and routing.
3. Tool execution.
4. Human approval requirements.
5. Network egress.
6. Persistence and learning capture where enforceable.

Do not expose a DSL action for a boundary without a defined enforcement contract.

## 18. Policy identity and evidence

Every integrated decision must be attributable to the applicable immutable policy revision.

Policy provenance should include:

```
policyId
policyRevision
artifactDigest
schemaVersion
evaluatorSemanticsVersion
matchedRuleIds
boundary
decisionCorrelationId
safeReasonCodes
```

Runtime evidence additionally records:

```
workloadId
runId
operation identity
enforcement outcome
obligation outcomes
attempt correlation
```

Do not include raw policy facts, customer values, secrets, prompts or raw sensitive content in ordinary evidence.

Use the existing evidence infrastructure rather than creating a second audit store.

Distinguish:

- A policy was evaluated.
- A constraint was produced.
- An obligation was satisfied.
- An operation actually executed.

The first does not prove the last.

Historical evidence reconstruction shall not silently evaluate the latest policy instead of the recorded revision.

The existing provider-release evidence contract must be reviewed before introducing new provenance fields. Do not claim that rule-level attribution is implemented until an authoritative evidence path proves it.

## 19. Policy testing

Policy tests shall exercise the production evaluator using explicit fixtures.

Illustrative testing DSL:

```
policyTests(providerPolicy) {

    scenario("restricted data cannot leave") {

        facts {
            classification(RESTRICTED)
            providerZone(GLOBAL_CLOUD)
        }

        expect {
            denies()
            matchedRule("restricted-global-release")
        }
    }

    scenario("confidential data requires minimization") {

        facts {
            classification(CONFIDENTIAL)
            providerZone(GLOBAL_CLOUD)
        }

        expect {
            requires(REDACT_PII)
            requires(REDACT_SECRETS)
        }
    }
}
```

Policy evaluation tests and runtime enforcement tests are separate.

A successful evaluation test proves the policy produces the intended constraint. An enforcement integration test proves that TramAI actually respects it.

Both are required for an end-to-end governance claim.

### 19.1 Expressiveness qualification corpus

Before freezing the DSL, define at least twenty representative policy scenarios:

| ID  | Scenario                                    | Capability exercised       |
| --- | ------------------------------------------- | -------------------------- |
| S01 | Block restricted data in a global cloud     | Typed conditions           |
| S02 | Allow only approved provider deployments    | Membership                 |
| S03 | Require PII minimisation                    | Obligations                |
| S04 | Require secret minimisation                 | Multiple obligations       |
| S05 | Deny unregistered workloads                 | Trusted identity           |
| S06 | Restrict production tool availability       | Scope                      |
| S07 | Require approval for irreversible actions   | Effect semantics           |
| S08 | Require approval above a monetary threshold | Exact arithmetic           |
| S09 | Require two distinct reviewers              | Distinct aggregation       |
| S10 | Exclude the initiating actor from review    | Identity relationships     |
| S11 | Reject expired approvals                    | Temporal comparison        |
| S12 | Reject approvals for modified operations    | Operation binding          |
| S13 | Require screening of every beneficiary      | Universal quantification   |
| S14 | Block prohibited jurisdictions              | Existential quantification |
| S15 | Reject stale screening results              | Freshness                  |
| S16 | Enforce rolling transaction budget          | Atomic obligation          |
| S17 | Reject concurrent budget overspend          | Runtime concurrency        |
| S18 | Reject lower-scope permission widening      | Composition                |
| S19 | Reject missing or untrusted required facts  | Fact authority             |
| S20 | Re-evaluate changed provider deployment     | Retry/fallback authority   |

These are language and architecture qualification scenarios, not a requirement to implement every runtime capability in the initial release.

For each scenario, record whether it is supported natively, expressible using trusted facts, dependent on a registered obligation or intentionally deferred.

## 20. Future no-code authoring

The canonical model must be accompanied by machine-readable policy descriptors.

A descriptor may expose:

```
fact identifier
display label
type
permitted operators
allowed values
supported boundaries
required parameters
validation constraints
sensitivity
```

The existing TramAI dashboard can eventually use these descriptors to render policy forms and expression builders.

The dashboard shall create the canonical policy representation directly. It does not need to generate or execute Kotlin.

The backend shall perform the same validation used for DSL-authored policies.

Every supported native expression must have a lossless structural representation suitable for visual editing. This does not require simple form controls to make every advanced policy equally easy to understand.

Registered functions may appear as named, parameterized capabilities. Their executable implementations remain developer-managed.

The first implementation shall not introduce new dashboard functionality.

## 21. Terraform-inspired policy lifecycle

### 21.1 Initial library capabilities

```
DEFINE
VALIDATE
TEST
EVALUATE
SERIALIZE
```

These are library-level operations, not mandatory CLI commands.

### 21.2 Future policy planning

A plan compares the current and proposed policy against a controlled corpus of trusted facts.

Possible findings:

```
Previously permitted → now denied
Previously denied → potentially permitted
Additional approval required
Additional minimisation required
Unsupported capability introduced
```

The simulator must reuse the production evaluator and authoritative composition semantics for its declared profile.

Planning is not enforcement. It must not execute providers, invoke tools, consume approvals or reserve financial resources.

Report scenario coverage and unresolved facts. Do not claim that a finite simulation predicts all future runtime outcomes.

### 21.3 Future activation

Align policy activation with CFG-0001:

```
DRAFT
  → VALIDATE
  → ASSESS
  → AUTHORIZE
  → STAGE
  → ACTIVATE
  → OBSERVE
  → SUPERSEDE / REVOKE
```

The active revision shall be immutable.

Activation shall require appropriate authority and conflict checking. Rollback shall establish a new authorized activation transition rather than modifying historical records.

Hot activation, signatures, distributed rollout and managed policy storage are later capabilities.

The first version may load explicitly validated policy artifacts through existing application configuration.

## 22. Security and quality requirements

Critical invariants:

1. Unknown or invalid policy nodes cannot authorize execution.
2. Missing required facts cannot authorize execution.
3. Untrusted model assertions cannot satisfy authoritative requirements.
4. Lower policy scopes cannot widen higher-level restrictions.
5. Required obligations cannot silently disappear.
6. Serialization cannot alter policy meaning.
7. Policy evaluation cannot perform external side effects.
8. Existing runtime enforcement cannot be bypassed.
9. A decision cannot be reused for a different operation or provider deployment.
10. Pending, failed or uncertain enforcement cannot become successful authorization.

Qualification shall include:

- Unit and contract tests.
- Serialization round-trip tests.
- Property-based tests for composition and determinism.
- Malformed-input and resource-bound tests.
- Existing runtime regression tests.
- Adversarial enforcement tests.
- Mutation testing for critical security discriminators.
- Dependency-boundary verification.
- Zero-egress qualification.

The key acceptance evidence must be behavioral. Test counts and coverage percentages alone are insufficient.

## 23. Parallel development plan

### PAC-0 — Baseline and contract definition

Inventory existing governance vocabulary, facts, policy SPIs, composition rules, approval contracts and enforcement capabilities.

Establish the twenty-scenario expressiveness corpus.

Define module boundaries, public preview API scope and authoritative ownership.

Deliverables:

- Architecture decision record.
- Canonical model specification.
- Expression semantics specification.
- Integration contract.
- Scenario corpus.

This milestone establishes the contract required for safe parallel implementation.

### PAC-1 — Module bootstrap and canonical model

Introduce the single Gradle module and existing build conventions.

Implement immutable policy definitions, rule identities, expression nodes, constraint descriptors and schema types.

Enforce the absence of production dependencies on other TramAI modules.

### PAC-2 — Independent implementation tracks

Following agreement on the PAC-1 contracts, development can proceed concurrently.

| Track                     | Ownership                                                             |
| ------------------------- | --------------------------------------------------------------------- |
| A — DSL                   | Kotlin builders and typed authoring                                   |
| B — Evaluation            | Deterministic expression evaluation and resource limits               |
| C — Validation and schema | Type checks, boundary compatibility and diagnostics                   |
| D — Serialization         | Strict decoding, canonical encoding and round-trip proof              |
| E — Verification          | Scenario fixtures, independent expected results and adversarial tests |

Shared contracts must not be independently redesigned by each track.

Changes to the shared model require coordinated review before dependent tracks adopt them.

### PAC-3 — Standalone qualification

Demonstrate the complete library lifecycle without any dependency on TramAI execution modules.

```
Author policy
    ↓
Validate
    ↓
Serialize
    ↓
Deserialize
    ↓
Evaluate against trusted fixture facts
    ↓
Compare against expected constraints
```

Prove semantic equivalence between the in-memory and decoded definitions.

### PAC-4 — Native provider-input integration

After the 0.7 dependency baseline is established, introduce the thin integration into the existing governance authority.

Prove that a DSL-authored policy can deny or strengthen provider-input release requirements.

Qualify both synchronous and streaming execution paths, retries and provider-changing fallback.

Preserve all existing P0-A invariants.

### PAC-5 — Governance planning and advanced expressions

Expand expression capabilities according to the scenario corpus.

Introduce policy impact comparison and additional boundaries when their enforcement contracts are available.

Do not create speculative generalized runtime infrastructure.

## 24. Minimum viable implementation

The first production-oriented slice shall contain:

- One Gradle module.
- Immutable canonical policy definitions.
- Typed fact references.
- Boolean, comparison and membership expressions.
- Kotlin DSL.
- Policy schema and validation.
- Deterministic evaluator.
- Constraint output and safe diagnostics.
- One portable serialization codec.
- Policy conformance tests.
- One existing provider-input release integration.

Advanced aggregation, custom functions, generic external obligation orchestration and managed policy activation are not prerequisites for this slice.

They are architectural extension directions qualified through future concrete use cases.

## 25. Explicit non-goals

The initial implementation shall not introduce:

- A separate Git repository.
- Additional policy-related Gradle modules.
- A new policy microservice.
- A second runtime governance engine.
- A custom external programming language.
- YAML authoring.
- Arbitrary executable Kotlin policies.
- A generic enterprise business-rules engine.
- A general ontology or knowledge-graph platform.
- A generic distributed transaction manager.
- A new approval or audit subsystem.
- A policy-management dashboard.
- A managed distributed activation platform.

## 26. Definition of done

The initial implementation is complete when:

- A policy can be authored through the Kotlin DSL.
- The policy can be validated without executing governed operations.
- Its canonical representation can be serialized and reconstructed without changing its semantics.
- Identical trusted facts produce identical constraints.
- Invalid, unknown or incomplete mandatory policy input fails closed.
- The module can be tested independently of the TramAI runtime.
- TramAI can consume its constraints through an existing governance integration.
- The integrated policy cannot weaken existing provider-input release restrictions.
- Existing synchronous and streaming enforcement prevents unauthorized provider transport.
- Policy provenance and enforcement claims are accurately represented in the supported evidence profile.
- Existing release and maintainability gates remain intact.
- No unsupported runtime capability is advertised as enforced.

Standalone qualification and native integration are separate milestones. Passing the former must not be presented as proof of the latter.

## 27. Architectural outcome

TramAI Policy-as-Code provides a reusable foundation for expressing AI governance requirements without embedding arbitrary application logic into the governance runtime.

Its fundamental separation is:

**Policy model:** What must be true.

**Policy evaluator:** Which constraints apply.

**Runtime PDP:** What is authoritatively permitted.

**Runtime PEP:** Whether the requirements have actually been enforced.

**Evidence:** What can be demonstrated about that execution.

This separation preserves TramAI's existing sovereignty guarantees while establishing the foundation for future Governance-as-Code and no-code policy administration.

### **The critical implementation scenario: concurrent financial transactions**

I want to highlight this separately because it demonstrates exactly why we need more than a sophisticated DSL.

## **Policy enforcement concurrency simulator**

Two transactions evaluated against a shared €50,000 rolling budget. All other policy requirements are assumed satisfied.

Previously spent

**€36,000**

Transaction A

**€12,000**

Transaction B

**€12,000**

Atomic enforcementSnapshot evaluation only

Transaction A

# **€12,000**

Accepted

Transaction B

# **€12,000**

Blocked

Resulting expenditure against policy limit

# **€48,000**

/ €50,000

Existing

Transaction A

Transaction B

**Budget respected in this simulation**

The reservation authority includes existing reservations when evaluating the next request.

Simplified simulation assuming A reaches the reservation authority first and accepted transactions complete successfully.

Switch between atomic enforcement and snapshot evaluation. With the original values, you can see that the same policy can produce a safe or unsafe outcome depending on the enforcement mechanism.

This is why TramAI's policy language needs to express **obligations**, not just decisions.

### **Parallel development strategy**

Independent development until the contracts and runtime baseline are ready for integration.

The advantage of this approach is that you can allocate multiple agents to the policy functionality without allowing them to interfere with the existing runtime development.

The agents working on the DSL, evaluator, validation, serialization and verification can operate concurrently once the shared semantic contracts are agreed.

## **5. Socratic Clause**

There are five architectural traps I would actively guard against.

| Trap                                                        | Prevention                                        |
| ----------------------------------------------------------- | ------------------------------------------------- |
| Building another programming language                       | Constrained expression algebra                    |
| Building another policy engine inside TramAI                | Existing authoritative decision composition       |
| Overengineering module boundaries                           | One Gradle module                                 |
| Designing policies that cannot be enforced                  | Capability validation                             |
| Building a dashboard that cannot represent complex policies | Canonical typed model and machine-readable schema |

I would also challenge our temptation to design for every possible enterprise use case immediately.

We should distinguish between **architectural readiness for complexity** and **implementation of complexity**.

For example, the banking scenario should influence our architecture today, but we do not need to implement banking reservations, advanced temporal aggregation and multi-reviewer orchestration before delivering the first provider-input policy.

### **Architectural decisions and verification limitations**

The main design decisions I have made without your explicit approval are:

- Targeting native integration through 0.8 rather than expanding 0.7.
- Using JSON as the provisional serialization format, subject to expressiveness qualification.
- Using provider-input release as the initial enforcement integration.
- Having the independent module contribute constraints rather than create a competing final decision authority.
- Deferring generic obligation orchestration and custom policy functions until justified.

I verified the relevant roadmap, module configuration, governance design documents and provider-input enforcement implementation. I have not completed a repository-wide SPI inventory, compiled the illustrative Kotlin contracts or implemented any changes.

## **6. Summary / Key Takeaways**

## **TramAI Policy-as-Code — Product direction**

**One independent module**

tramai-policy, inside the existing monorepo.

**Kotlin DSL**

Type-safe, declarative policy authoring.

**Canonical expression tree**

Complex policies without serializing executable Kotlin.

**Enforceable obligations**

Connect policy requirements to actual runtime guarantees.

**Deterministic evaluation**

Shared semantics across execution, testing and simulation.

**Terraform-inspired lifecycle**

Define, validate, test, plan and activate.

**Future no-code governance**

Schema-driven authoring through the existing dashboard.

My recommendation is to begin with **PAC-0 — Policy-as-Code Architecture and Expressiveness Qualification**, before assigning implementation agents.

We should establish the policy semantics first, build the DSL second, and select the serialization representation third.

The strategic vision remains:

> Terraform defines and provisions infrastructure. TramAI defines, enforces and verifies AI governance.

The objective is not simply to make policies easier to write. It is to make enterprise AI governance programmable, testable, independently manageable and demonstrably enforceable.
