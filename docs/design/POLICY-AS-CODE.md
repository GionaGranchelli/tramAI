# TramAI Policy-as-Code — Technical Design Specification

| Property | Value |
|---|---|
| Status | PAC-0 accepted, PAC-1 delivered, PAC-2 experimental, PAC-3 qualified standalone, PAC-4 qualified experimental integration; all five stages closed |
| Module | `tramai-policy` |
| Repository | Existing TramAI monorepo |
| Implementation language | Kotlin / JVM |
| Target integration | TramAI 0.8 |
| Development model | Independent parallel track |
| Initial authoring mechanism | Kotlin DSL |
| Future authoring mechanism | Schema-driven no-code dashboard |
| External infrastructure | None required |

## PAC-0 contract documents

These accepted contracts define the architecture and PAC-1 boundary. They do not claim deferred implementation qualifications passed:

- [Canonical model and expression semantics](POLICY-AS-CODE-SEMANTICS.md)
- [Runtime integration contract](POLICY-AS-CODE-INTEGRATION.md)
- [PAC-0 qualification corpus](POLICY-AS-CODE-SCENARIOS.md)
- [PAC-1 implementation boundary proposal](POLICY-AS-CODE-PAC-1-BOUNDARY.md)
- [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md)

The 0.8 target is a candidate integration track. The authoritative 0.8 roadmap remains the release-scope authority.

The campaign stages PAC-0 through PAC-4 are closed with distinct dispositions: PAC-0 contract acceptance, PAC-1 canonical model/module delivery, PAC-2 experimental library baseline, PAC-3 qualified standalone library and PAC-4 qualified experimental provider-input integration. These records do not authorize production readiness, stable artifact compatibility, publication, dynamic policy activation, multi-tenant policy selection or PAC-5. See the [PAC-4 qualification report](POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md) and [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md) for evidence and limits. The [PAC-1 boundary](POLICY-AS-CODE-PAC-1-BOUNDARY.md) remains the historical scope record for the initial implementation.

## 1. Executive decision

Introduce a standalone, deterministic, declarative policy library within the TramAI monorepo. The library provides building blocks to define, validate, evaluate, compose, serialize and test governance policies without performing the operations governed by those policies.

TramAI retains ownership of trusted runtime facts, authoritative governance decisions, policy enforcement, execution lifecycle and evidence. The semantic model should support future independent policy deployment and visual policy authoring without redesign.

The long-term lifecycle is:

```text
Define → Validate → Test → Plan → Approve → Activate → Enforce → Verify
```

The initial implementation establishes the foundation and does not productize every lifecycle stage.

## 2. Architectural principles

- One new Gradle module and one canonical policy representation.
- One authoritative governance meaning across runtime, testing and simulation.
- No dependency from `tramai-policy` to other TramAI production modules.
- No mandatory external policy service.
- No retained arbitrary executable closures in a policy or at evaluation time.
- No implicit network, database, clock or filesystem access during evaluation.
- No policy-controlled loading of executable classes or untrusted plugins.
- Policies cannot bypass mandatory runtime restrictions.
- Policy evaluation, enforcement and enforcement evidence remain distinct.
- Every supported native policy construct must have a structural representation that a future visual editor can construct and explain.

## 3. Module structure

Create one Gradle module. The following are logical packages, not a requirement for a class in each package.

```text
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

Keep implementation details internal where possible. Classify initial public contracts as preview or experimental according to TramAI API stability rules. Use existing Gradle conventions, quality gates and publication infrastructure. Do not create a separate release pipeline.

The `composition/` package, if needed, is for local constraint normalization only; PAC-1 does not implement policy-set composition. The existing TramAI PDP owns cross-policy and cross-authority composition and final authorization.

### 3.1 Dependency direction

The policy module must not import runtime, security, provider, persistence, control-plane or Spring components. The intended integration direction is that runtime/security code may depend on the independent policy module, subject to the repository's enforced layer rules. In particular, do not introduce a dependency cycle by interpreting a conceptual layer diagram as a concrete Gradle edge.

The existing Governance Vocabulary and Governance Facts remain authoritative. Integration code maps existing classifications, provider identities, trust zones and other facts into policy schema descriptors. It does not redefine those concepts.

## 4. Conceptual architecture

| Responsibility | Owner |
|---|---|
| Policy authoring and validation | `tramai-policy` |
| Trusted fact collection (PIP) | TramAI runtime and trusted application integrations |
| Declarative policy evaluation | `tramai-policy` |
| Authoritative decision composition (PDP) | Existing TramAI governance authority |
| Enforcement (PEP) and evidence | Existing TramAI execution boundaries |

The library can evaluate supplied facts standalone for testing and simulation. In runtime integration, it contributes policy constraints to the existing authority. It does not grant permission to invoke providers or execute tools.

### 4.1 Evaluation flow

```text
Kotlin DSL
  ↓
Canonical policy definition
  ↓
Structural and semantic validation
  ↓
Validated policy + supplied trusted fact snapshot
  ↓
Deterministic policy evaluation
  ↓
Policy constraints
  ↓
Existing authoritative composition
  ↓
Boundary-specific governance decision
  ↓
Mandatory obligation enforcement
  ↓
Execution or refusal
  ↓
Evidence
```

A policy result is not proof that enforcement succeeded. Evidence records what the enforcement boundary actually did.

## 5. Canonical policy model

The model describes policy semantics independently of Kotlin DSL syntax, serialization encoding or dashboard. The DSL constructs this model, and evaluators and future editors consume it.

### 5.1 Core building blocks

| Type | Responsibility |
|---|---|
| `PolicyDefinition` | Immutable policy definition |
| `PolicyId` | Stable policy identity |
| `PolicyRevision` | Immutable revision identity |
| `PolicyRule` | Identifiable conditional governance rule |
| `BoundaryId` | Governed execution boundary |
| `PolicyExpression` | Typed expression tree |
| `FactRef` | Reference to a trusted governance fact |
| `PolicyConstraint` | Restriction or requirement produced by a rule |
| `ObligationSpec` | Declarative mandatory requirement |
| `PolicySchema` | Supported facts, operators, effects and obligations |
| `ValidatedPolicy` | Definition validated against a particular schema |
| `PolicyEvaluation` | Produced constraints or explicit evaluation failure |

Illustrative contracts:

```kotlin
data class PolicyDefinition(
    val id: PolicyId,
    val scope: PolicyScopeRef,
    val schemaIdentity: PolicySchemaIdentity,
    val revision: PolicyRevision,
    val rules: List<PolicyRule>,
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

These signatures are illustrative, not frozen. `PolicyScopeRef` is an opaque exact scope supplied/defined by the trusted host schema; the policy module does not infer a scope hierarchy. `PolicySchemaIdentity` binds to schema ID, immutable revision and canonical content digest. Implementations must defensively copy collections or use genuinely immutable representations. A read-only Kotlin `List` alone does not provide immutability. Rule identifiers are unique within a policy. Validated policies cannot be mutated. Descriptive metadata never becomes executable logic.

### 5.2 Policy constraints instead of unrestricted permission

A rule may contribute constraints such as deny execution, restrict eligible deployments, require data minimisation, require human approval, require an identified enforcement capability, or restrict approval lifetime.

A policy obligation is not permission. If a policy-scoped permission is ever supported, it cannot override a prohibition imposed by another mandatory authority. Do not introduce a universal `ALLOW` that authorizes arbitrary runtime operations. Final decisions remain boundary-specific.

Provider-input release retains the existing typed outcomes `Deny`, `AllowRaw` and `AllowWithMinimization`. The policy module does not replace or reinterpret `ProviderInputRelease`, `ProviderInputProjector`, minimizers, or the pre-transport `ProviderInputTransportGate`. The existing effective authority for classification, trust and routing remains authoritative.

## 6. Policy expression system

### 6.1 Design objective

The expression system supports enterprise governance calculations without becoming a general-purpose programming language. The Kotlin DSL builds a typed expression tree. It does not retain executable lambdas.

```kotlin
sealed interface PolicyExpression<T>

data class Literal<T>(val value: T) : PolicyExpression<T>

data class FactRef<T>(val descriptor: FactDescriptor<T>) : PolicyExpression<T>

data class Equal<T>(
    val left: PolicyExpression<T>,
    val right: PolicyExpression<T>,
) : PolicyExpression<Boolean>

data class And(val expressions: List<PolicyExpression<Boolean>>) : PolicyExpression<Boolean>
data class Or(val expressions: List<PolicyExpression<Boolean>>) : PolicyExpression<Boolean>
data class Not(val expression: PolicyExpression<Boolean>) : PolicyExpression<Boolean>
```

Additional typed nodes implement the supported comparison, collection and temporal operations. Generics help Kotlin authors, but decoded expressions still require runtime schema and type validation because JVM type erasure cannot prove wire-format correctness.

### 6.2 Supported expression categories

The foundation includes Boolean conjunction, disjunction and negation; typed equality and inequality; ordered numeric and temporal comparisons; enum and collection membership; nested expressions; and explicit presence checks for optional facts.

Advanced nodes are introduced through demonstrated scenarios and may include `all`/`any` over typed collections, collection filtering, counting and distinct counting, bounded aggregation, typed arithmetic, explicit temporal comparisons, relationships between identifiers, and controlled function references. The first version need not implement all advanced nodes. Adding nodes must not change existing operator meanings.

### 6.3 Collection expressions

Quantification is structural:

```kotlin
all(beneficiaries) { beneficiary ->
    beneficiary.screeningStatus eq PASSED
}
```

The block runs only while constructing the tree and receives a symbolic variable, not an actual beneficiary. The artifact contains an `ALL` node, collection reference, bound variable and predicate, with no executable lambda. Evaluation is bounded. Document empty-collection behavior. For example, `all` can be mathematically true for an empty collection, so a separate nonempty requirement is needed when the domain requires beneficiaries.

### 6.4 Evaluation limits

Validated policies have explicit limits for expression depth, expression node count, rule count, collection cardinality, evaluation steps and serialized artifact size. Exceeding any limit produces an explicit failure, never a permissive result. Do not support recursion, unbounded iteration, reflection, arbitrary scripts or unrestricted function calls.

## 7. Trusted governance facts

Policies evaluate facts rather than accessing application infrastructure. Example fact identifiers include `data.classification`, `execution.providerDeploymentId`, `execution.providerZone`, `action.category`, `payment.amount` and `approval.reviewers`.

A descriptor declares identifier, type, permitted provenance, optionality and freshness requirements as relevant:

```kotlin
data class FactDescriptor<T>(
    val id: FactId,
    val type: PolicyType<T>,
    val acceptedSources: Set<FactSource>,
)
```

The exact representation aligns with the Governance Vocabulary and Facts design.

### 7.1 Fact authority

The evaluator preserves distinctions among authoritative runtime-derived, trusted application, classifier-derived, verified operator and untrusted model-asserted facts. A model cannot promote its own output into an authoritative fact. A model assertion that a transaction is approved cannot satisfy a human approval requirement. Integrations obtain approval state from the authoritative approval subsystem.

### 7.2 Time and freshness

Time is supplied explicitly as a trusted fact, such as a trusted evaluation-time snapshot and authoritative approval expiry. The evaluator never calls `Instant.now()`. With the same policy, schema, installed function implementations and fact snapshot, evaluation is deterministic and replayable. Reject stale facts when the schema requires freshness.

### 7.3 Missing and invalid facts

Missing required facts are not false, zero or empty collections. Expressions distinguish `TRUE`, `FALSE` and `INDETERMINATE`. An unresolved applicable security restriction must not silently permit execution. For example, if classification is unknown, `deny when classification = RESTRICTED` cannot be treated as false to permit release. An explicit presence check may handle absence only where the schema allows it.

## 8. Kotlin policy DSL

The initial authoring mechanism is a Kotlin DSL backed by the canonical model, with typed references, discoverable operators and structured diagnostics.

### 8.1 Provider-input release example

```kotlin
val providerPolicy = policy("provider-protection") {
    revision("1")
    providerInputRelease {
        deny("restricted-global-release") {
            allOf(
                data.classification eq RESTRICTED,
                provider.zone eq GLOBAL_CLOUD,
            )
        }
        requireMinimization("confidential-global-release") {
            whenever(
                allOf(
                    data.classification eq CONFIDENTIAL,
                    provider.zone eq GLOBAL_CLOUD,
                ),
            )
            require(REDACT_PII)
            require(REDACT_SECRETS)
        }
    }
}
```

This contributes restrictions and minimization requirements. It does not grant provider authorization or permit a release forbidden by existing classification and trust-zone policy.

### 8.2 Advanced financial policy example

This hypothetical example demonstrates collection, temporal, approval and capability expressions. It does not commit the first implementation to every shown node.

```kotlin
val paymentPolicy = policy("bank-payments") {
    revision("1")
    toolExecution("executePayment") {
        deny("empty-beneficiaries") {
            payment.beneficiaries.isEmpty()
        }
        deny("prohibited-jurisdiction") {
            any(payment.beneficiaries) { beneficiary ->
                beneficiary.jurisdiction.inside(bank.prohibitedJurisdictions)
            }
        }
        deny("future-screening-timestamp") {
            any(payment.beneficiaries) { beneficiary ->
                beneficiary.screenedAt gt evaluationTime
            }
        }
        deny("invalid-screening") {
            not(
                all(payment.beneficiaries) { beneficiary ->
                    allOf(
                        beneficiary.screeningStatus eq PASSED,
                        beneficiary.screenedAt gte evaluationTime.minus(days(30)),
                    )
                },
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

The explicit empty-beneficiary and future-timestamp prohibitions close two edge cases: universal quantification over an empty set is otherwise true, and a future screening instant would satisfy a lower-bound-only recency comparison. A missing, invalid or untrusted screening instant remains indeterminate and cannot satisfy the screening requirement. Approval and reservation descriptors must correspond to capabilities supported by the enforcement integration. A policy cannot activate an unsupported obligation merely because it is expressible. This is a future conformance scenario, not a banking transaction engine requirement.

## 9. Complex business logic and extension functions

Three levels organize expressiveness:

1. Native expressions use typed comparisons, Boolean logic, membership and explicit facts.
2. Advanced native expressions add bounded quantification, aggregation, arithmetic and temporal relationships.
3. Registered policy functions may be referenced by stable identifier, semantic version and typed arguments, for example `bank.risk-model:2`.

Function implementations are installed and trusted by the host. A serialized policy contains only the reference and arguments. A missing function, incompatible version, invalid result or exceeded evaluation budget fails evaluation and cannot authorize where the function is required. Functions cannot become an escape hatch for arbitrary I/O, nondeterminism or side effects. Prefer externally calculated trusted facts when possible. Defer custom functions until a concrete scenario establishes that facts and native expressions are insufficient. V1 requires no plugin-loading infrastructure.

## 10. Serialization and policy artifacts

### 10.1 Separation of semantics and encoding

JSON is not the policy language. The canonical expression tree is the semantic model; JSON is a candidate encoding.

For example, `allOf(payment.amount gt eur(10_000), action.category eq FINANCIAL_TRANSACTION)` could be encoded as:

```json
{
  "node": "AND",
  "operands": [
    {
      "node": "GT",
      "left": {"node": "FACT", "id": "payment.amount"},
      "right": {
        "node": "LITERAL",
        "type": "MONEY",
        "currency": "EUR",
        "minorUnits": 1000000
      }
    },
    {
      "node": "EQ",
      "left": {"node": "FACT", "id": "action.category"},
      "right": {"node": "LITERAL", "type": "ACTION_CATEGORY", "value": "FINANCIAL_TRANSACTION"}
    }
  ]
}
```

This is a structured tree, not flat configuration. Quantifiers, bound variables, collection operations and function references require defined typed nodes. JSON can represent them if the canonical semantics define them.

### 10.2 Serialization requirements

The initial codec supports lossless semantic round-trip, stable type discriminators, explicit schema ID/revision/content digest, strict parsing and unknown-node rejection, post-decode type validation, defined monetary and temporal representations, deterministic canonical encoding for digests, and safe handling of malformed or oversized input. Financial values use exact numeric forms, never floating point. The codec is introduced in PAC-2/PAC-3; PAC-1 does not choose or freeze it.

Do not serialize executable class names or use automatic polymorphic class loading. An artifact digest identifies canonical content. It does not prove who authorized it.

### 10.3 Format selection

JSON is the provisional first choice because it is inspectable, portable and suitable for web interfaces. Before freezing it, demonstrate round-tripping representative advanced trees without semantic loss. Add another codec only if justified. Do not implement multiple codecs in V1.

## 11. Validation

Validation has four responsibilities:

- **Structural:** required fields, unique identifiers, exact trusted schema identity/revision/digest and valid expression-tree shape.
- **Type:** fact and literal types, operator operands, function arguments and result types.
- **Semantic:** boundary compatibility, supported constraints, scope restrictions and nonempty mandatory obligation parameters.
- **Capability:** whether the target environment supports each declared enforcement requirement.

Diagnostics are structured and safe, with fields such as code, policy ID, rule ID, expression path, severity and safe message. Unknown required capabilities and unsupported obligations prevent activation for the target environment. An offline validator without a deployment manifest may report capability compatibility as unknown, and must not claim deployability. Validation does not activate or enforce a policy.

## 12. Deterministic evaluation

Evaluation is a pure operation over a validated policy and an explicit, immutable fact snapshot, schema and bounded function registry where used. It returns typed constraints and per-rule outcomes, or explicit indeterminate/failure diagnostics. It has no side effects and performs no I/O.

An illustrative evaluator contract is `evaluate(policy: ValidatedPolicy, facts: PolicyFacts): PolicyEvaluation`. A resolved result contains constraints and matched rule IDs. An indeterminate result contains reasons. A resolved empty constraint set means no additional restriction was produced. It does not grant permission. The same validated policy, compatible evaluator version and authoritative facts produce the same semantic result. Runtime, simulation and tests use the same evaluator.

The evaluator does not select a provider, invoke a tool, transform governed data, collect facts, create approvals, reserve capabilities or write evidence. Existing TramAI authorities compose its constraints with mandatory controls. Missing facts, stale facts, unsupported semantics, evaluation-limit exhaustion and function errors must not be interpreted as permission.

Composition preserves provenance so the authority can explain which policy revisions and rules contributed constraints. Policy constraints cannot widen the authority of existing mandatory restrictions. Provider-input release remains derived from the same effective authority used for classification, trust and routing, with projection and transport enforcement at existing boundaries.

## 13. Restrictive policy composition

This section defines the intended integrated semantics, not PAC-1 scope. PAC-1 defines the scope and boundary model only. PAC-2 evaluates one policy against an exact host-supplied scope and boundary. It does not define organization/environment/workload inheritance, assign policies, prove mandatory-source completeness or compose policy sets. The host/PDP supplies the applicable policy set and remains responsible for complete authoritative composition. Local rule applicability and constraint accumulation are distinct from PDP policy assignment, cross-authority composition and final authorization.

For later integration, policies may be scoped at organization, environment and workload levels. Applicable restrictions compose under existing TramAI authority. A prohibition overrides permission. Lower scopes cannot widen higher-level authority. All mandatory obligations remain effective. Missing mandatory authority, conflicting requirements or unsupported composition fail closed. A nonmatching restrictive rule is neutral. It neither denies nor authorizes. An allow-only condition filters candidates that existing authorities already permit. It does not create positive authority. The host must establish that required scopes are present and that existing positive authority permits the operation.

Composition is constraint-specific. Allowed provider sets intersect, prohibitions override, compatible minimum reviewer counts use the strongest count while preserving every independent reviewer predicate, maximum approval lifetimes use the shortest compatible lifetime, minimization requirements accumulate, and domain obligations require registered composition or refusal. Runtime integration reuses TramAI's existing composition authority rather than adding a second one.

## 14. Enforceable policy obligations

### 14.1 Obligation specification

An obligation has three separate representations. `ObligationSpec` is declarative policy content: a trusted, schema-registered capability reference and typed parameter expressions. A resolved obligation requirement contains concrete typed parameter values after a later evaluator/host resolves those expressions. An enforcement outcome is produced only by the existing runtime boundary and records whether the requirement was satisfied, pending, refused, failed or unknown. The policy module must not conflate these values. An unresolved mandatory parameter cannot produce a resolved constraint result; missing/stale/untrusted input is indeterminate, while invalid/unsupported schema or expression data is rejected or fails explicitly.

Examples include `REDACT_PII`, `REDACT_SECRETS`, `REQUIRE_HUMAN_APPROVAL` and `RESERVE_TRANSACTION_BUDGET`. `tramai-policy` owns declarative descriptions and parameter validation. Existing enforcement components own execution and verification.

A trusted host schema owns versioned capability descriptors identifying supported boundary, parameter schema, enforcement phase, required authority, compatibility version and composition semantics. Policy artifacts can reference a registered descriptor and provide allowed typed parameter expressions; they cannot create or weaken descriptors, provide executable implementation names, URLs or class paths. Trusted host code registers capability implementations. PAC-1 defines structural obligation shapes only; generic obligation resolution, handlers and orchestration are deferred.

### 14.2 Runtime handling

Illustrative outcomes are `SATISFIED`, `PENDING`, `REFUSED`, `FAILED` and `OUTCOME_UNKNOWN`. Only a verified `SATISFIED` result discharges a mandatory obligation. `PENDING` may suspend through existing durable continuation where supported. `REFUSED`, `FAILED` and `OUTCOME_UNKNOWN` cannot authorize execution. Unknown outcomes must not trigger unsafe automatic retries. Do not introduce a universal obligation orchestration engine. Reuse `ObligationMinimizer` and the existing approval lifecycle.

## 15. Concurrency reference scenario

For a €50,000 rolling 24-hour transfer limit, compare atomic enforcement with evaluation against a stale snapshot. If both €12,000 transactions independently evaluate against a stale snapshot of €36,000 previously spent, each snapshot-only evaluation appears to fit. Both can then be accepted, resulting in €60,000 spent against a €50,000 limit. That mode can overspend. Under atomic enforcement, the policy requires a trusted budget-reservation capability. A reservation for transaction A brings the total to €48,000 and may be accepted. Transaction B must observe A’s active reservation and be refused because the total would reach €60,000. The simulation assumes A reaches the reservation authority first and accepted transactions complete successfully. The same policy therefore has a safe or unsafe result depending on its enforcement mechanism.

The application-owned reservation authority atomically evaluates committed expenditure plus active reservations. Its command binds the exact operation, account, currency and amount, along with exact minor units, limit, rolling window and idempotency key. Only an operation with a valid reservation may execute. Retries cannot create duplicate reservations or payments. The authority supports safe consumption, release and recovery. Uncertain payment outcomes retain or safely account for the reservation until reconciliation. Expired authority cannot permit execution. If reservation and payment commit occur in different systems, the transaction system must atomically validate or consume the reservation, or provide an equivalent guarantee. TramAI cannot manufacture distributed transaction guarantees. Every relevant payment path must participate in the same authority. The banking implementation remains outside `tramai-policy`; a deterministic test double can qualify the integration contract.

## 16. Approval, suspension and re-evaluation

A policy decision is not permanently valid. The runtime flow is evaluation, approval resolution, suspension when required, authoritative approval, revalidation of current authority and facts, enforcement of remaining obligations, and execution. Approval binds to the exact operation. Where required, verify distinct reviewers, separation of duties and expiry. A historical approval cannot authorize execution after a relevant policy, operation, target or mandatory fact changes. Reuse existing durable approval and continuation contracts without introducing a second suspension state machine.

## 17. Integration with TramAI

### 17.1 Initial boundary: provider-input release

The first production integration proof uses existing provider-input release. The current `ProviderMinimizationPolicy` receives `DataClassification` and `ProviderDeployment` and resolves `MinimizationRequirement`. A thin adapter may map those authoritative facts into the evaluator and map supported constraints back to the existing outcomes `MissingOrDenied`, `RawPermitted` and `Required(Set<MinimizationObligation>)`. An empty policy constraint set cannot become `RawPermitted` without existing explicit raw-release authority.

Compose existing release authority with additional DSL-authored constraints restrictively. Existing denial remains denial. Required minimization cannot be removed. New valid minimization requirements may strengthen existing permission. `ProviderInputRelease` and `ProviderInputProjector` remain authoritative for release and projection. `ProviderInputTransportGate` remains the pre-transport enforcement boundary. Preserve release evidence.

### 17.2 Integration limitations

The current SPI exposes classification and deployment. It does not expose arbitrary workload facts, full policy provenance or arbitrary domain obligations. The first adapter supports only policies expressible with available authoritative facts and supported minimization obligations. Do not smuggle authority through thread-local state, global mutable variables or untrusted request fields. Broader facts require explicit reviewed SPI evolution.

### 17.3 Future integration boundaries

Future integration boundaries may include provider eligibility/routing, tool execution, approval requirements, network egress, and persistence or learning capture where enforceable. Do not expose a DSL action for a boundary without a defined enforcement contract.

## 18. Policy identity and evidence

Integrated decisions are attributable to immutable policy revisions. Policy provenance should include policy ID and revision, artifact digest, schema ID/revision/content digest, evaluator semantics version, matched rule IDs, boundary, decision correlation ID and safe reason codes. Runtime evidence additionally records workload, run, operation identity, enforcement outcome, obligation outcomes and attempt correlation. Ordinary evidence excludes raw policy facts, customer values, secrets, prompts and sensitive content. Extend the existing evidence infrastructure rather than creating another audit store.

Distinguish policy evaluation, produced constraints, satisfied obligations and actual execution. Evaluation does not prove execution. Historical reconstruction uses the recorded revision, never the latest policy by default. Review the current provider-release evidence contract before adding provenance fields. Do not claim rule-level attribution until an authoritative evidence path proves it.

## 19. Policy testing

Policy tests exercise the production evaluator with explicit fixtures. A testing DSL may look like this:

```kotlin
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

Evaluation tests and runtime enforcement tests are separate. Both are required for an end-to-end governance claim.

Policy tests use the same canonical representation and evaluator as runtime evaluation. Scenario fixtures provide explicit fact snapshots and expected typed results, including true, false, indeterminate, evaluation failure and constraint combinations. Conformance tests cover supported nodes and schemas. Adversarial tests cover malformed artifacts, type confusion, unknown nodes, excessive depth/cardinality/cost, missing or stale facts, unsupported obligations and attempts to use untrusted provenance.

Simulation and plan output are previews over supplied snapshots. They report proposed constraints, affected rules and unsupported enforcement capabilities. A plan or simulation is not an authorization, activation, enforcement result or evidence that a runtime boundary complied. Deterministic replay requires the exact policy/schema revisions, fact snapshot, function versions and evaluation limits used.

### 19.1 Expressiveness qualification corpus

The canonical thirty-scenario corpus, classifications and expected semantic results are maintained in [POLICY-AS-CODE-SCENARIOS.md](POLICY-AS-CODE-SCENARIOS.md). Classify each scenario as native, fact-backed, capability-backed, composition or advanced/deferred before freezing the DSL. The corpus qualifies architecture and language coverage; it does not require every runtime capability in the initial release. Evaluator qualification and runtime enforcement proof are distinct: only boundary tests prove that TramAI actually enforces a produced constraint.

## 20. Future no-code authoring

The future dashboard consumes schema descriptors and the canonical policy representation. It must not define separate evaluation semantics or accept caller-supplied runtime decisions. Each supported native node exposes its type, operands, constraints, validation rules and safe display form structurally. Unsupported constructs are reported as unsupported and cannot be activated through the dashboard.

No-code authoring extends the existing dashboard when scheduled. It does not create a second governance authority, replace server-side validation, or allow UI clients to grant provider-input release. The dashboard is a client of validated policy/configuration APIs, not their source of truth.

### Machine-readable descriptors

Descriptors expose fact identifier, display label, type, permitted operators, allowed values, supported boundaries, required parameters, validation constraints and sensitivity. The existing dashboard can use them to render forms and expression builders. The dashboard constructs the canonical representation without generating Kotlin, and the backend runs the same validation used for DSL policies. Every native expression has a lossless structural representation suitable for visual editing. Function descriptors may identify named parameters while executable implementations remain developer-managed. The initial implementation adds no dashboard functionality.

## 21. Terraform-inspired policy lifecycle

The module defines and evaluates policy; it does not own durable approvals, activation authority, configuration storage, rollout coordination or runtime enforcement. Integrate with the existing approval lifecycle and governed configuration authority when those lifecycle stages are implemented.

Follow the established candidate lifecycle: draft, validate, assess, authorize, stage an immutable digest, activate at a declared boundary, observe acknowledgements and drift, then supersede or revoke. The active revision is immutable. Activation is an authorized transition and never edits a historical revision. Rollback creates a new authorized transition. Runtime evidence names the effective revision used. Historical reconstruction must not silently resolve to current defaults.

Embedded/local use requires no hosted service. Any future managed mode must use authoritative durable storage and coordinated activation. Stale projections are not authority. Outage behavior is declared for each control's criticality, with no blanket fail-open. GitOps and UI edits require explicit source-of-authority and conflict-reconciliation rules. Secret references may be managed, while raw secret values are excluded from ordinary diffs and evidence exports.

These lifecycle constraints align with CFG-0001. They are not a commitment to implement managed mutation APIs or a dashboard editor in 0.8.

### 21.1 Initial library capabilities

Initial library operations are `DEFINE`, `VALIDATE`, `TEST`, `EVALUATE` and `SERIALIZE`. These are operations, not required CLI commands.

### 21.2 Future policy planning

Future plans compare current and proposed policy against controlled trusted fact corpora. They report permission-to-denial changes, potential widening, additional approval or minimization, unsupported capabilities, scenario coverage and unresolved facts. Plans reuse the production evaluator and declared authoritative composition profile. They do not execute providers or tools, consume approvals or reserve resources, and finite simulation does not predict every future runtime outcome.

### 21.3 Future activation

Activation follows CFG-0001: draft, validate, assess, authorize, stage, activate, observe, supersede or revoke. Active revisions are immutable. Rollback creates a new authorized transition. Hot activation, signatures, distributed rollout and managed policy storage are later capabilities. Initial loading may use explicitly validated artifacts through existing application configuration.

## 22. Security and quality requirements

Critical invariants are that unknown or invalid nodes cannot authorize execution, missing facts cannot authorize execution, model assertions cannot satisfy authoritative requirements, lower scopes cannot widen higher restrictions, obligations cannot disappear, serialization preserves meaning, evaluation has no side effects, enforcement cannot be bypassed, decisions cannot be reused for a different operation or provider deployment, and pending/failed/uncertain enforcement cannot become successful authorization.

Qualification includes unit and contract tests, serialization round trips, property-based composition and determinism tests, malformed-input and resource-bound tests, existing runtime regressions, adversarial enforcement tests, mutation tests for critical security discriminators, dependency-boundary verification and zero-egress qualification. Behavioral evidence matters more than counts or coverage percentages.

## 23. Historical parallel development plan

This section records the development plan before implementation began. PAC-0 through PAC-4 have since been executed and closed with distinct dispositions; their current status and evidence are recorded in [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md) and the [PAC-3](POLICY-AS-CODE-PAC-3-QUALIFICATION-REPORT.md) and [PAC-4](POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md) qualification reports. The 0.7 release scope remains unchanged. PAC-5 is not authorized.

The original first implementation slice proposed the module boundary, canonical immutable model, schema/type validation, bounded evaluator, structured diagnostics, a portable codec after round-trip proof, and behavioral/adversarial tests. The plan's proposed follow-up work included advanced aggregation, custom functions, managed activation, broad approval policy productization and dashboard authoring; these remain deferred or unsupported where the closure records say so.

### Original PAC milestone plan

The following bullets preserve the planned sequence and authorization boundaries; they are not current status labels.

- **PAC-0 — Baseline and contract definition:** Inventory vocabulary, facts, policy SPIs, composition, approvals and enforcement capabilities. Define the scenario corpus, module boundary, preview API scope and ownership. Deliver an ADR, canonical model and expression semantics specifications, integration contract and scenario corpus.
- **PAC-1 — Module bootstrap and canonical model:** Add one Gradle module using existing conventions. Implement immutable definitions, rule identities, expression nodes, constraint descriptors and schema types. Verify no production dependencies on other TramAI modules.
- **PAC-2 — DSL, evaluator and codec:** After PAC-1 review, implement the closed foundation expression catalog, DSL construction, trusted-schema and structural/type validation, bounded deterministic evaluation, experimental codec and conformance/adversarial tests. Advanced structural codec feasibility is a separate qualification; advanced evaluator nodes remain deferred.
- **PAC-3 — Standalone qualification:** Demonstrate author, validate, serialize, deserialize and evaluate against trusted fixture facts without execution-module dependencies. Prove semantic equivalence between in-memory and decoded definitions.
- **PAC-4 — Native provider-input integration:** Separately authorize the adapter to the existing provider-input boundary. Prove policy denial and minimization accumulation, qualify synchronous and streaming paths, retries and provider-changing fallback, and preserve P0-A invariants. PAC-4 is not implied by PAC-1 through PAC-3 approval.
- **PAC-5 — Governance planning and advanced expressions:** Expand according to the scenario corpus and add boundaries only when enforcement contracts exist. Avoid speculative generalized runtime infrastructure.

## 24. Historical minimum viable scope

This was the proposed minimum implementation scope for the initial 0.8 track. PAC-1 through PAC-4 implementation, authorization and qualification are now recorded in the milestone sections of [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md). The exact supported subset, evidence and remaining limits are defined by the [PAC-3](POLICY-AS-CODE-PAC-3-QUALIFICATION-REPORT.md) and [PAC-4](POLICY-AS-CODE-PAC-4-QUALIFICATION-REPORT.md) reports. Advanced aggregation, custom functions, generic external obligation orchestration and managed activation remain deferred or unsupported; this historical scope does not authorize them.

## 25. Explicit non-goals

The initial implementation does not add a separate repository, more policy modules, a policy microservice, a second runtime governance engine, a custom external language, YAML authoring, arbitrary executable Kotlin policies, a generic enterprise rules engine, ontology or knowledge-graph platform, generic distributed transaction manager, new approval or audit subsystem, policy dashboard, or managed distributed activation platform.

## 26. Qualification criteria and status

The criteria below were established before implementation. PAC-3 and PAC-4 have separate closure records; those reports define which supported capabilities were qualified and where evidence stops. The list is not a blanket claim that every proposed capability or production-readiness criterion has passed.

Policy authoring, validation, serialization/reconstruction and deterministic evaluation are addressed by standalone qualification. Runtime constraint consumption through the existing governance boundary is addressed separately by PAC-4. Invalid, unknown or incomplete mandatory input must fail closed; existing provider-input restrictions must not be weakened; provenance and enforcement claims must match the supported evidence profile; and unsupported capabilities must not be advertised as enforced. PAC-3 closure does not stand in for PAC-4 closure, and neither closure authorizes production readiness or publication.

The policy model states what must be true. The evaluator identifies applicable constraints. The runtime PDP decides what is permitted. The runtime PEP enforces requirements. Evidence records what can be demonstrated.

## 27. Architectural outcome

Sections 23–26 preserve the preimplementation plan, proposed scope and qualification criteria. PAC-2/PAC-3 subsequently implemented and qualified the standalone DSL, validation, evaluation, codec and conformance behavior; PAC-4 implemented and qualified the experimental provider-input integration. Generic obligation orchestration, custom functions, dynamic activation, multi-tenant selection and policy-specific audit attribution remain unsupported or deferred as documented in the PAC-4 qualification report. Any future integration must verify current evidence contracts before making provenance claims.

### Architectural invariants for future changes

The following invariants remain normative. The PAC-3 and PAC-4 reports define the scope of existing qualification; this checklist by itself does not claim that every proposed capability has been implemented or qualified.

- `tramai-policy` has no production dependency on other TramAI runtime modules.
- Evaluation is deterministic for the same validated policy, schema, function set and fact snapshot.
- The Kotlin DSL produces structural nodes and retains no policy lambdas.
- Unknown schema versions, expression nodes, types and required enforcement capabilities fail explicitly.
- Missing, stale, invalid or untrusted facts cannot silently satisfy restrictions or obligations.
- Evaluation limits fail explicitly and cannot return permissive results.
- A policy evaluation is distinguishable from an authoritative decision, enforcement outcome and evidence record.
- Provider-input decisions continue through existing release, minimization, transport and evidence authorities.
- Policy artifacts round-trip semantically and canonical digests are stable, without implying authorization signatures.
- Every supported native expression and constraint has enough schema structure for future visual editing.
- No 0.7 release gate depends on this work, and integration placement is governed through 0.8.

This checklist preserves the original qualification criteria. PAC-3 and PAC-4 closure reports record which criteria were demonstrated for the implemented experimental scope; they do not establish production readiness or authorize publication.
