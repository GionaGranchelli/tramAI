# TramAI Policy-as-Code — PAC-2A Shared Contracts

> **Status:** Proposed shared contract for PAC-2 implementation tracks. It does not authorize PAC-2B–PAC-2F implementation. Kotlin names below are contract vocabulary, not frozen public signatures.
> **Prerequisite:** PAC-1 remains on PR #637 and has not been merged. This document is being developed on that same branch at the owner's direction; PAC-2A work does not depend on merging first in this branch workflow.
> **Authority:** [PAC-1 boundary](POLICY-AS-CODE-PAC-1-BOUNDARY.md), [PAC-1 model contract](POLICY-AS-CODE-PAC-1-MODEL-CONTRACT.md), [PAC-1 semantics](POLICY-AS-CODE-SEMANTICS.md), and [ADR-022](../adr/adr-022-policy-as-code-constraint-library.md).
> **Expected results:** [PAC-2A conformance fixtures](POLICY-AS-CODE-PAC-2A-CONFORMANCE-FIXTURES.md).

## 1. Purpose and limits

PAC-2A fixes the shared semantics and ownership seams required before independent implementation. It adds no production behavior, public JVM types, dependency, module, runtime integration, activation flow, or release-scope change. The existing `tramai-policy` module remains independent of TramAI production modules. The existing PDP remains the only authority for policy assignment, cross-authority composition and final authorization.

PAC-2A defines contracts for scalar behavior, trusted fact inputs, validation, evaluation, resource bounds, codec behavior and parallel ownership. PAC-2B through PAC-2F remain separately gated implementation tracks; this plan is not authorization to start them.

## 2. Scalar semantics

All scalar operators require identical declared `PolicyType` identities. There is no implicit coercion, parsing, narrowing, widening or fallback conversion. In particular, integer `1` and decimal `1.0` have different types; enum values of different enum type IDs differ even if their value IDs match; an instant is never a duration.

| Type | Equality and membership | Ordering / canonical value |
|---|---|---|
| Boolean | Same truth value | Ordering unsupported |
| Integer (`BigInteger`) | Exact mathematical integer equality | Exact signed integer; no floating point |
| Decimal (`BigDecimal`) | Numeric equality using `compareTo`; `1.0` equals `1.00` | Exact decimal; no floating point |
| String | Exact Unicode scalar sequence; no locale or case folding | Ordering unsupported in the PAC-2 foundation catalog. No Unicode normalization |
| Enum | Pair `(enumTypeId, enumValueId)` equality | Ordering unsupported |
| Instant | Same timeline instant | Compare epoch-second then nanosecond; no implicit clock |
| Duration | Same exact duration | Compare exact seconds and nanoseconds; never coerce to integer or decimal |

Strings containing unpaired UTF-16 surrogates are invalid. Canonical encoding uses UTF-8. Decimal semantic comparison uses `BigDecimal.compareTo`; structural model equality remains the model's ordinary structural equality and may therefore distinguish `BigDecimal("1.0")` from `BigDecimal("1.00")`. Implementations must not use structural equality for policy decimal `EQ`, `NEQ` or `IN`.

For canonical bytes, normalize decimals by removing trailing coefficient zeros; encode every numeric zero as coefficient `0`, scale `0`. Check raw input precision `<=256` and absolute raw scale `<=1024`, then check the normalized coefficient precision `<=256` and absolute normalized scale `<=1024`. A raw value within the first pair of bounds is still rejected if normalization crosses the canonical scale bound; this guarantees every accepted definition can be encoded and decoded under the same canonical scalar limits. Scale-only differences within these bounds preserve policy meaning and produce the same canonical policy digest when all other content is identical. This canonical normalization does not mutate model values or redefine Kotlin/JVM structural equality. Artifact digests identify canonical content; they are not signatures or activation authorization.

## 3. Trusted fact snapshot

Evaluation receives an immutable snapshot containing:

- the exact trusted schema identity (ID, revision and content digest);
- the exact evaluation target (opaque scope and one boundary), so the snapshot cannot be reused for a different schema or target;
- exactly one trusted evaluation time supplied by the host;
- zero or more fact entries keyed by schema `FactId`;
- for a present observation: a typed scalar value, verified provenance source identity and observation timestamp;
- for an authoritative absence observation: verified provenance source identity and observation timestamp, with no scalar value.

The contract value is `TrustedFactSnapshot(schemaIdentity, target, evaluationTime, entries)`. The schema identity must exactly equal the identity bound to `ValidatedPolicy`; ID-only or revision-only matches fail with `SNAPSHOT_SCHEMA_MISMATCH`. The target includes exact policy scope and one boundary, and must equal the explicit evaluation target. The snapshot is a target-specific projection: the trusted host adapter supplies only facts relevant to that target. Evaluation ignores entries not referenced by applicable rules. Snapshot construction rejects unknown fact IDs and facts whose descriptors do not support the snapshot boundary. Its production construction path belongs to trusted host adapters; a public constructor accepting arbitrary caller-supplied source labels without separately established provenance would violate this contract. The exact Kotlin boundary and test-only construction mechanism remain for PAC-2D/PAC-2F.

Each fact entry is one of two closed observations:

```text
Present(value, verifiedSource, observedAt)
Absent(verifiedSource, observedAt) // contains no scalar value field
```

An omitted map entry means **no snapshot material was supplied**. It does not assert absence, including for an optional descriptor. `Absent` is an explicit observation for either optional or required facts and is permitted only when that fact's authoritative trusted source established absence. It cannot carry a scalar value, nullable placeholder value, or a second timestamp. Both observation forms carry verified source identity and `observedAt` and undergo the same authority, timestamp and freshness checks before the absence/presence state is used. Authority is checked first; an unauthenticated or unaccepted source yields `UNAUTHORIZED_PROVENANCE` without trusting its claimed timestamp. For an authorized source, `observedAt > evaluationTime` yields `INVALID_FACT_TIMESTAMP`; otherwise age beyond the schema freshness maximum yields `STALE_FACT`. The age boundary is inclusive (`age <= maximumAge`). Only after these checks is an optional `Absent` a determinate false for `IsPresent`; reading its value is `INDETERMINATE(OPTIONAL_VALUE_ABSENT)`. An `Absent` observation for a required fact is `INDETERMINATE(MISSING_REQUIRED_FACT)` for any attempted value read.

The host PIP/adapter creates the trusted snapshot after establishing the source and authenticating the fact through the source's trusted channel. A caller-provided `FactSourceId` string is only a claim and never proves trust. The policy evaluator may check a verified source identity against the host-owned descriptor's accepted sources; it cannot authenticate an application, a model assertion or a source label. Model output cannot be upgraded to authoritative provenance by copying an accepted ID.

This is a trust boundary with the host, not a claim that the JVM library can protect against malicious code in the same process. The host must keep snapshot construction and source authentication behind trusted application boundaries; it must not expose an adapter that treats user-supplied labels as verified evidence.

The snapshot and all nested values are immutable defensive copies. Evaluation does not read a clock, mutate facts or consult external systems. `evaluationTime` is the sole time reference. A fact is fresh at the exact freshness boundary (`age <= maximumAge`); an observation later than `evaluationTime` is an invalid fact timestamp. Freshness uses the descriptor's host-owned rule.

Fact resolution distinguishes these outcomes; they are never collapsed into `false`, zero or empty values. For a supplied observation, checks occur in this order: trusted adapter provenance and descriptor source acceptance; timestamp validity (not later than evaluation time); freshness; then exact runtime type and scalar bounds for a present value. An absent observation has no value type to validate. This makes source, freshness and timestamp treatment identical for presence and absence while keeping absence distinct from malformed supplied values.

| Input condition | Evaluation meaning |
|---|---|
| Fresh, authorized, non-future absence for an optional fact | Presence check is `FALSE`; value read is `INDETERMINATE(OPTIONAL_VALUE_ABSENT)` |
| Fresh, authorized, non-future absence for a required fact | `INDETERMINATE(MISSING_REQUIRED_FACT)` |
| No entry supplied for a required fact | `MISSING_REQUIRED_FACT` (`INDETERMINATE` when read) |
| No entry supplied for an optional fact | `MISSING_FACT` (`INDETERMINATE`); omission is not proof of absence |
| Supplied value does not exactly match schema type or scalar bounds | `INVALID_FACT_VALUE` (`INDETERMINATE` when read) |
| Present or absent observation source was not authenticated by trusted adapter or is not accepted by descriptor | `UNAUTHORIZED_PROVENANCE` (`INDETERMINATE` when read) |
| Present or absent observation exceeds freshness maximum | `STALE_FACT` (`INDETERMINATE` when read) |
| Present or absent observation is after explicit evaluation time | `INVALID_FACT_TIMESTAMP` (`INDETERMINATE` when read) |
| Unknown fact ID or invalid operator/type in policy | Validation diagnostic; no `ValidatedPolicy` is produced |

These fact-quality outcomes apply only to facts referenced by rules applicable to the explicit target. A rule for another boundary cannot make this evaluation indeterminate.

## 4. Validation contract

### Input and output

The validator receives an immutable `PolicyDefinition`, a trusted schema resolver, and a trusted capability-support view for the intended host profile. It resolves the policy's complete `PolicySchemaIdentity` (schema ID, revision and content digest) and verifies the digest against the resolved schema before using any descriptor. The resolver must return one exact identity; “latest”, matching ID only, compatible revision or caller-provided artifact descriptors are not substitutes. Capability support is checked for every declared mandatory obligation against its declared boundary; validation never silently skips an unsupported obligation because a later evaluation target might select another boundary.

The contract operation is `validate(definition, trustedSchemaResolution, trustedCapabilityView) -> ValidationResult`. `trustedSchemaResolution` represents the exact host-owned schema resolved by ID/revision/digest; it is not a map carried by the policy. `trustedCapabilityView` is likewise supplied by the host and cannot be extended by policy content. The exact Kotlin signature remains for PAC-2C after this semantic contract is accepted.

The result is a closed outcome:

```text
ValidationResult.Valid(ValidatedPolicy)
ValidationResult.Invalid(nonEmpty diagnostics)
```

`ValidatedPolicy` is immutable, bound to the exact schema identity and canonical policy digest, and can be created only by successful validation. It has no public constructor or consumer-callable factory that bypasses validation, including through Java-visible generated accessors. The validator owns its construction path. Decoding or DSL construction yields an unvalidated `PolicyDefinition`, never a `ValidatedPolicy`.

### Validation boundaries

Validation checks the full definition before any evaluation or Boolean short-circuit:

1. **Structural:** supported schema/model version; local shape; identity uniqueness; expression acyclicity; supported node catalog; scope/boundary references; all tree and artifact limits.
2. **Type:** exact fact/literal/operator/result types; enum membership; legal schema operators; optional-presence legality; typed obligation parameter names and expression types. No coercion.
3. **Semantic:** policy/rule boundary compatibility; expression references known in the trusted schema; constraints and obligations structurally complete; empty required parameter sets rejected where descriptor requires them.
4. **Capability:** each mandatory obligation/capability is registered by the trusted schema and supported by the target host profile with compatible parameter types. Unknown, unsupported or incompatible mandatory capabilities make validation invalid; they cannot be activated by declaration alone.

For `IN`, validation rejects duplicate members using policy-semantic equality (so decimal `1.0` and `1.00` are duplicates). Count members before duplicate detection for the cardinality limit.

Validation diagnostics contain stable code, severity, policy/rule IDs when known, expression path, and a content-safe message. They must not include literal values, fact values, secret-bearing strings, serialized policy fragments, stack traces or arbitrary parser exception text. Paths and IDs are subject to length limits. Diagnostic order is deterministic: policy/rule ID order, then expression path, then stable code.

## 5. Evaluation contract

### Target and applicability

The target contains the exact opaque policy scope and one boundary. The policy's scope and target-specific snapshot target must equal the evaluation target. A mismatch fails explicitly. The target boundary and every declared rule boundary must be known to the validated schema. Only rules whose boundary equals the target boundary are applicable; unrelated rules are not evaluated and their facts do not affect the result. A known target with no applicable rules yields `Resolved(empty constraints, empty matched rules)`: this is neutral and never permission. The host/PDP remains responsible for authoritative policy assignment and mandatory scope completeness.

### Truth, order and failure precedence

Boolean semantics are strong Kleene three-valued logic:

| Expression | Result |
|---|---|
| `NOT TRUE`, `NOT FALSE`, `NOT INDETERMINATE` | `FALSE`, `TRUE`, `INDETERMINATE` |
| `AND` | `FALSE` if any operand is false; `TRUE` if all true; otherwise `INDETERMINATE` |
| `OR` | `TRUE` if any operand is true; `FALSE` if all false; otherwise `INDETERMINATE` |

Validation traverses the complete policy, including all branches, before evaluation. Static limits and deterministic cost are checked before evaluation and cannot be bypassed by short-circuit. Evaluation may then short-circuit left-to-right in the stored operand order (`FALSE` ends `AND`, `TRUE` ends `OR`); indeterminate does not short-circuit. An encountered evaluation failure is absorbing and never becomes a truth value.

Applicable rules are evaluated in ascending `RuleId` order, independent of declaration order. Constraints, resolved obligation parameters, matched rule IDs and diagnostics use deterministic canonical order. Rules with true conditions are matched even if they contribute no constraints. A false condition contributes nothing. If any applicable rule fails, the whole result is `Failed`; otherwise any indeterminate condition makes the whole result `Indeterminate`; only fully determinate evaluation is `Resolved`. Precedence is `Failed > Indeterminate > Resolved`. `Failed` and `Indeterminate` contain no partial constraints, resolved obligations or matched-rule set.

All stable ID sorting uses unsigned lexicographic UTF-8 byte order (valid Unicode scalar values, no normalization). Within a rule, canonical constraint ordering uses the stable constraint discriminator followed by canonical constraint bytes; identical constraints remain duplicated when distinct declarations produce them. Expression operand order is preserved. Diagnostic expression paths use stable node/operand indexes.

### Results and obligations

```text
PolicyEvaluation =
  Resolved(constraints, matchedRuleIds)
  | Indeterminate(diagnostics)
  | Failed(diagnostic)
```

The evaluator contract operation is `evaluate(validatedPolicy, target, trustedFactSnapshot) -> PolicyEvaluation`. It accepts no raw definition, schema replacement, clock, service or callback. The exact Kotlin signature remains for PAC-2D after the shared result contract is accepted.

Resolved constraints contain only policy restrictions/requirements, such as `Deny` and `RequireMinimization`. A resolved obligation is separate from declarative `ObligationSpec`: it contains the registered obligation/capability identity plus concrete immutable parameter values of the schema-declared exact types. Every required parameter must resolve. Missing, stale, absent, invalid or unauthorized required inputs make the evaluation indeterminate; malformed or unsupported definitions fail validation; limit/runtime invariant violations fail evaluation. No unresolved placeholder is emitted as a resolved requirement.

An empty resolved constraint set is neutral. It is not `ALLOW`, permission, a completeness assertion or an authorization. The policy module accumulates constraints for one validated policy and one target only. The TramAI PDP owns cross-policy/cross-authority composition, mandatory-source completeness and final authorization. Runtime boundaries own enforcement outcomes and evidence.

## 6. Resource limits for PAC-2 foundation

The following numerical maxima are **provisional** until qualified against implementation behavior. They apply consistently to Kotlin DSL, programmatic and decoded authoring. An implementation may impose lower host-profile limits, never higher per-policy limits. Static validation/decoding bounds and evaluation cost are separate budgets.

**Owner decision:** retain 50,000 expanded occurrences and raise the policy/schema artifact cap from 1 MiB to 4 MiB. The bootstrap qualification example, an AND of 49,999 Boolean literals plus its root, encodes to 2,900,358 bytes with its policy wrapper. It exceeds 1 MiB, so the former cap could not accommodate that representative occurrence boundary. This measurement is for that particular shape, not a guarantee that every policy at the occurrence limit fits. Fact snapshots remain capped at 1 MiB. These limits are provisional and establish no production latency or memory guarantee.

| Resource | Hard maximum | Bound rationale / counting rule |
|---|---:|---|
| Canonical policy or schema artifact | 4,194,304 UTF-8 bytes each (4 MiB) | Bounds parser, memory and digest input; reject raw bytes before parsing and canonical output beyond cap |
| Fact snapshot | 4,096 entries and 1,048,576 canonical UTF-8 bytes total | Bounds snapshot copy/resolution work; count IDs, provenance, timestamps, state tags and encoded values |
| Rules per policy | 256 | Caps rule dispatch and diagnostics while allowing many independently scoped boundaries |
| Expression depth | 64 | Root is depth 1; caps recursive implementations and makes iterative implementations straightforward |
| Expanded expression occurrences | 50,000 | Count every incoming reference/path occurrence, including shared subtrees; canonicalization preflight additionally charges each constraint and each obligation as one structural occurrence against the same budget; abort counting once exceeded |
| Evaluator cost | 100,000 deterministic cost units | Charge all applicable expression occurrences and worst-case membership comparisons before evaluation; no short-circuit discount |
| Membership literals | 1,024 per `IN` node | Count exact typed literals before semantic duplicate validation; duplicates are validation errors |
| Identifier | 128 UTF-8 bytes | Applies to every stable ID, boundary, scope component, enum ID and parameter ID |
| String scalar | 4,096 UTF-8 bytes | Applies to policy literals and supplied fact values; validate before string equality/order |
| Integer magnitude | 4,096 bits | `abs(value).bitLength <= 4096`, with zero bit length 0 |
| Decimal raw input | Precision 256 digits; absolute `BigDecimal.scale` 1,024 | Check before normalization or numeric operations |
| Decimal canonical value | Precision 256 digits; absolute normalized scale 1,024 | Check after trailing-zero normalization; an input whose normalization exceeds this bound is invalid |

For every host schema and per-fact bound, the canonical absolute scale maximum must be no greater than the raw absolute scale maximum. This ensures an accepted normalized decimal remains valid as raw input when decoded. Both the raw input and normalized value must satisfy their respective bounds; trailing coefficient zeros may push the normalized scale beyond the canonical bound and cause rejection.

### Deterministic evaluator cost

Every expanded occurrence in an applicable rule condition or any obligation-parameter expression attached to an applicable rule costs 1 unit. This includes all descendants and every shared-subtree path occurrence. Obligation argument expressions are charged even when their rule condition later evaluates false; they are resolved only if that rule is true. Every mandatory argument is included. Rules for other boundaries contribute no evaluation cost.

Additionally charge each scalar operation using **schema-declared maxima**, never by reading fact values during preflight. A trusted schema declares per-type scalar bounds no larger than the global hard maxima above; a fact descriptor may tighten the bound for that fact. Literals use their validated schema type's declared bound. Define `workBound(T)` as: Boolean/enum/Instant/Duration `1`; String maximum UTF-8 bytes; Integer maximum magnitude bits; Decimal maximum precision plus the maximum allowed scale difference for two values of that type. For decimal bounds with absolute scale `S`, use `precision + 2*S` as a conservative scale-difference bound.

Let `base` be the total number of expanded expression occurrences across all applicable conditions and attached obligation-parameter expressions. Each scalar operator receives an additional charge:

```text
base = expandedOccurrences(applicable conditions and obligation arguments)
comparisonCost = ceil(max(workBound(left), workBound(right)) / 32)
operatorCharge(EQ, NEQ, ordered comparison) = comparisonCost
operatorCharge(IN subject, members) = sum(comparisonCost(subject, member) for every member)
totalCost = base + sum(operatorCharge(each scalar operator))
```

For `IN`, precharge every member comparison even if the first member would match. An expression occurrence is counted once in `base`; comparison charges are additional. Invalid or missing facts do not affect preflight cost because fact values are not consulted. If an invalid/missing fact is actually read during evaluation, it produces its specified indeterminate result; if short-circuited it is not read. Structural/type validation and static limits still inspect every branch before evaluation. The full applicable-rule cost is computed before Boolean evaluation, so short-circuit cannot reduce the budget.

Accumulate with checked nonnegative integer arithmetic. If any intermediate addition overflows, return `Failed(EVALUATION_LIMIT)` before evaluating a rule. Cost `<= 100,000` is within this provisional bound; `> 100,000` fails before fact resolution and produces no partial result. This bounds scalar work conservatively without requiring preflight fact reads; it is not a wall-clock guarantee.

### Other bounded work

- **Validation:** reject policies/schemas beyond artifact, rule, depth, expanded-occurrence, membership, identifier and raw/canonical scalar bounds. Validator algorithms must have bounded work under those limits; evaluation cost units are not a validation budget.
- **Decoding:** reject raw input over 4 MiB before parsing. Use bounded-depth/token parsing, reject unknown/duplicate fields, and apply the same expanded-occurrence and scalar limits before constructing an accepted definition. Decoding cost is not charged to the evaluator.
- **Canonicalization:** bound input scalars and expanded occurrences before building any intermediate representation; canonicalization preflight charges each constraint and each obligation as one structural occurrence against the expanded-occurrence budget and charges obligation identifier and literal scalar content (including integer/decimal coefficient digit bounds) against the aggregate artifact byte cap, rejecting malformed Unicode surrogate sequences consistently with the encoder. Encode with a 4 MiB output cap and incremental digest calculation. Decimal normalization must not expand beyond the canonical scalar bound. Canonicalization/digest work is not charged to the evaluator. Validator and codec acceptance semantics remain consistent: a definition accepted by validation must also pass canonicalization preflight, and over-limit input is rejected by both before evaluation or encoding.
- **Evaluation:** use only the deterministic cost formula above, plus the fact snapshot's entry/byte cap. Do not recalculate cost from runtime values.

The expanded-occurrence limit is the authoritative representation-independent AST size limit. Do not apply a smaller distinct-object/node-identity cap. An implementation may use identity tracking to detect cycles, but it must count each incoming path occurrence and cannot accept a shared in-memory graph that would be rejected after tree expansion. JSON/tree artifacts contain expanded nodes; no graph-reference format is introduced. Every accepted definition must also fit the same canonical artifact byte limit, regardless of authoring route.

The same parser-independent limits apply to Kotlin DSL-built, programmatically built and decoded definitions. Future advanced expression catalogs must define scalar work bounds and additional operation charges before their nodes are supported.

## 7. Codec boundary and digest rules

PAC-2E's codec boundary is `PolicyDefinition` encode/decode plus canonical-byte/digest operations. Decoding never validates or authorizes a policy; callers must pass the decoded definition through the same validator. Codec implementation and JSON compatibility are not part of PAC-2A.

The contract operations are `encode(definition) -> bytes`, `decode(bytes) -> PolicyDefinition`, and `canonicalBytes(valid definition or schema) -> bytes`. Invalid decoded structures are rejected; successful decode does not imply semantic validation. The exact Kotlin signature remains for PAC-2E.

One internal owner, `dev.tramai.policy.internal.canonical`, owns all canonical scalar normalization, scalar canonical bytes/comparison, stable identifier and set ordering, schema/policy content encoding and digests, and canonical constraint order keys/comparison. Validation calls it for schema and policy content identity; evaluation calls it for stable result ordering; serialization delegates to it for bytes and digests. These consumers must not carry duplicate normalization, ordering, encoding or hashing implementations. The canonical owner accepts canonical model primitives and generic internal order keys; it must not depend on validation, evaluation, DSL, facts or serialization packages.

Strict decode must reject malformed UTF-8, BOM, duplicate object keys, unknown fields, unknown node/type discriminators, executable JVM class names, trailing tokens, malformed exact numbers, invalid enum encodings and over-limit input. It must not coerce values or silently ignore fields. Decoded trees undergo the same structural/type/resource validation as DSL-built definitions.

Canonical representation has stable node discriminators and field ordering, deterministic UTF-8 escaping, exact integer encoding, normalized decimal coefficient/scale per §2, exact temporal seconds/nanoseconds, explicit schema ID/revision/digest and stable rule/constraint ordering. Set-like fields encode in canonical sorted order. Canonicalization preserves semantics; it may not reorder `AND`/`OR` operands because operand order controls deterministic short-circuit fact access and diagnostics.

Integers use canonical base-10 signed integer form (zero is `0`, no leading zeros). A decimal encodes normalized signed integer coefficient and signed scale as separate exact fields; zero is coefficient `0`, scale `0`. No JSON binary floating-point representation is permitted. Instants encode signed epoch seconds and nanoseconds `0..999,999,999`; durations encode the exact normalized seconds/nanoseconds pair. String values use valid UTF-8 with no Unicode normalization.

Schema content digest is:

```text
SHA-256(UTF8("tramai-policy-schema-v1\0") || canonicalSchemaBodyWithoutContentDigest)
```

The canonical body includes schema ID, schema revision, all trusted fact/type/provenance/freshness/operator/boundary descriptors, enum definitions and obligation/capability parameter descriptors. It omits only the `contentDigest` field itself, preventing self-referential hashing. The declared identity is accepted only when ID, revision and recomputed digest all match the resolved trusted schema.

Policy artifact content digest uses a separate domain prefix (`tramai-policy-artifact-v1\0`) and canonical policy body with the artifact digest field omitted; it is a content identifier. A digital signature, signer identity, authorization, activation state and trust decision are separate host-owned records and are never inferred from that digest.

Codec qualification has two separate claims:

1. **Foundation round-trip:** every PAC-2 foundation policy/schema/expression/constraint shape round-trips losslessly, yields deterministic canonical bytes and rejects malformed/unknown/oversized input. This requires production support for that foundation catalog.
2. **Advanced structural feasibility:** representative quantifiers with scoped variables, temporal expression trees and typed obligation arguments are structurally encodable/decodable without claiming validation/evaluation support for those nodes.

JSON remains experimental. Passing one qualification does not imply the other passed and neither proves runtime enforcement.

## 8. Shared canonicalization owner and package graph

There is exactly one internal canonicalization component in the existing Gradle module: `dev.tramai.policy.internal.canonical`. It owns:

- decimal normalization and exact scalar canonical representations;
- stable ordering for IDs, sets and canonical constraint keys;
- canonical schema and policy content encoding;
- schema and policy digest calculation;
- construction/comparison of canonical result-constraint ordering keys.

Its internal primitives are not public API. The canonical component depends only on the foundational identity, schema, expression and policy-definition contracts. Validation, evaluation and serialization consume those primitives; none owns a second implementation. The evaluator maps a resolved constraint into the canonical owner's generic order key, then uses the canonical comparator; it does not duplicate scalar encoding or comparison rules.

To make the package graph genuinely acyclic, the coordinator-owned shared bootstrap must establish this ownership before the implementation tracks consume it:

| Package | Owns | Depends on |
|---|---|---|
| `dev.tramai.policy.identity` | Existing stable IDs, schema identity, scope/boundary references and evaluation target | No PAC package |
| `dev.tramai.policy.internal.collections` | Checked defensive-copy helpers | JDK only |
| `dev.tramai.policy.schema` | Host schema descriptors, scalar type/value bounds and the existing legal-operator catalog | `identity`, `internal.collections` |
| `dev.tramai.policy.expression` | Foundation expression nodes | `identity`, `schema`, `internal.collections` |
| `dev.tramai.policy.model` | Policy/rule definitions, declarative constraints and obligations | `identity`, `schema`, `expression`, `internal.collections` |
| `dev.tramai.policy.internal.canonical` | All canonicalization/digest/order primitives listed above | `identity`, `schema`, `expression`, `model` |
| `dev.tramai.policy.facts` | Immutable trusted snapshots and observations | `identity`, `schema`, `internal.collections`, `internal.canonical` |
| `dev.tramai.policy.internal.resource` | Structural, snapshot and deterministic preflight resource accounting | `identity`, `schema`, `expression`, `model`, `facts`, `internal.canonical` |
| `dev.tramai.policy.validation` | Diagnostics, validation result and validator-only creation of `ValidatedPolicy` | `identity`, `schema`, `expression`, `model`, `internal.canonical` |
| `dev.tramai.policy.dsl` | Kotlin authoring builders; emits unvalidated definitions | `identity`, `schema`, `expression`, `model` |
| `dev.tramai.policy.evaluation` | Targets' evaluation operation, resolved constraints/obligations and result variants | `identity`, `schema`, `expression`, `model`, `facts`, `validation`, `internal.canonical` |
| `dev.tramai.policy.serialization` | Strict codec boundary; decode returns unvalidated model | `identity`, `schema`, `expression`, `model`, `internal.canonical` |
| `tramai-policy/src/test/**` | Independent conformance, adversarial and integration verification | All production packages |

The bootstrap removes the current source-level cycles by placing IDs below model definitions, moving the legal `PolicyOperator` catalog to schema ownership, and moving defensive collection helpers out of `model`. These are package-ownership moves of existing concepts, not new conceptual public types. PAC-2A-R1 does not perform those source changes. The resulting dependency graph is acyclic; no new Gradle module or production dependency is introduced. Serialization never depends on validation or evaluation; validation never depends on evaluation; evaluation depends on the validator contract; and the canonical owner depends on none of them.

| Track | File ownership | Contract dependencies |
|---|---|---|
| PAC-2A coordinator | Shared contract/fixture docs and shared bootstrap files above | Owns shared semantics and canonicalization implementation; approves shared type changes |
| PAC-2B DSL | `dsl/**` and DSL tests | Identity/schema/expression/model contracts; no retained closures |
| PAC-2C Validator | `validation/**` and validator tests | Shared canonical primitives and complete definition/schema/capability contracts |
| PAC-2D Evaluator | `facts/**`, `evaluation/**` and focused tests | `ValidatedPolicy`, snapshot, cost and canonical order-key contracts |
| PAC-2E Codec | `serialization/**` and codec tests | Canonical owner API; strict decode produces unvalidated definitions |
| PAC-2F Independent verification | `src/test/**` conformance and adversarial fixtures | Frozen shared contract and independent expected results |

The shared bootstrap (acyclic foundation ownership and one canonicalizer) must be implemented and reviewed before independent tracks begin. After PAC-2A acceptance, PAC-2B–PAC-2E can then proceed concurrently in isolated worktrees against those frozen primitives; PAC-2F can develop independent fixture harnesses concurrently and integrate them after each output is reviewable. No track edits shared identifiers, schema descriptors, expression types, canonical primitives or result shapes without coordinator approval. No agents or implementation tracks start as part of this PAC-2A-R1 documentation task.

## 9. Verification and acceptance strategy

PAC-2A documentation is accepted when every semantic decision above has an independent expected-result case in the fixture document; the fixtures do not depend on the production evaluator or codec. At each implementation track, run focused tests and verify the corresponding fixture IDs. Before PAC-2 is complete, run module tests, `verifyPr` with the repository's exact change class/base properties, `verify060Architecture`, and `:tramai-policy:verifyTramaiPolicyDependencyIsolation`; exact-head CI must pass. Test evaluator qualification separately from runtime enforcement proof.

No PAC-2B–PAC-2F implementation, runtime enforcement claim, public API freeze, JSON compatibility promise, or 0.7 scope change follows from this contract alone.
