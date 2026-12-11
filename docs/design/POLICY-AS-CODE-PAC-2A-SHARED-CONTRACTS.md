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

For canonical bytes only, normalize decimals by removing trailing coefficient zeros; encode every numeric zero as coefficient `0`, scale `0`. Thus scale-only differences preserve policy meaning and produce the same canonical policy digest when all other content is identical. This canonical normalization does not mutate model values or redefine Kotlin/JVM structural equality. Artifact digests identify canonical content; they are not signatures or activation authorization.

## 3. Trusted fact snapshot

Evaluation receives an immutable snapshot containing:

- the exact evaluation target (opaque scope and one boundary), so the snapshot cannot be reused for a different target;
- exactly one trusted evaluation time supplied by the host;
- zero or more fact entries keyed by schema `FactId`;
- for a present entry: a typed scalar value, verified provenance source identity and observation timestamp;
- for an optional fact whose authoritative source established absence: an explicit `Absent` state.

The contract value is `TrustedFactSnapshot(target, evaluationTime, entries)`. It is a target-specific projection: the trusted host adapter supplies only facts relevant to that target. The evaluator requires the snapshot target to equal the explicit evaluation target and ignores entries not referenced by applicable rules. Snapshot construction rejects unknown fact IDs and facts whose descriptors do not support the snapshot boundary. Its production construction path belongs to trusted host adapters; a public constructor accepting arbitrary caller-supplied source labels without separately established provenance would violate this contract. The exact Kotlin boundary and test-only construction mechanism remain for PAC-2D/PAC-2F.

An omitted map entry means **no snapshot material was supplied**. It does not assert absence, including for an optional descriptor. `Absent` is permitted only for a schema-declared optional fact and only when its trusted source established absence. An `Absent` state carrying a value, provenance timestamp or value payload is invalid.

The host PIP/adapter creates the trusted snapshot after establishing the source and authenticating the fact through the source's trusted channel. A caller-provided `FactSourceId` string is only a claim and never proves trust. The policy evaluator may check a verified source identity against the host-owned descriptor's accepted sources; it cannot authenticate an application, a model assertion or a source label. Model output cannot be upgraded to authoritative provenance by copying an accepted ID.

This is a trust boundary with the host, not a claim that the JVM library can protect against malicious code in the same process. The host must keep snapshot construction and source authentication behind trusted application boundaries; it must not expose an adapter that treats user-supplied labels as verified evidence.

The snapshot and all nested values are immutable defensive copies. Evaluation does not read a clock, mutate facts or consult external systems. `evaluationTime` is the sole time reference. A fact is fresh at the exact freshness boundary (`age <= maximumAge`); an observation later than `evaluationTime` is an invalid fact timestamp. Freshness uses the descriptor's host-owned rule.

Fact resolution distinguishes these outcomes; they are never collapsed into `false`, zero or empty values:

| Input condition | Evaluation meaning |
|---|---|
| Explicit, trusted absence for an optional fact | `OPTIONAL_VALUE_ABSENT`; presence check is `FALSE`, value read is `INDETERMINATE` |
| No entry supplied for a required fact | `MISSING_REQUIRED_FACT` (`INDETERMINATE` when read) |
| No entry supplied for an optional fact | `MISSING_FACT` (`INDETERMINATE`); omission is not proof of absence |
| Supplied value does not exactly match schema type or scalar bounds | `INVALID_FACT_VALUE` (`INDETERMINATE` when read) |
| Source was not authenticated by the trusted adapter or is not accepted by descriptor | `UNAUTHORIZED_PROVENANCE` (`INDETERMINATE` when read) |
| Observation exceeds freshness maximum | `STALE_FACT` (`INDETERMINATE` when read) |
| Observation is after explicit evaluation time | `INVALID_FACT_TIMESTAMP` (`INDETERMINATE` when read) |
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

The following are proposed hard maxima for every authoring route, decoded artifact and evaluator input. An implementation may impose lower host-profile limits, never higher per-policy limits. Validate all limits before evaluation; evaluation charges worst-case declared work before short-circuit.

| Resource | Hard maximum | Bound rationale / counting rule |
|---|---:|---|
| Canonical policy or schema artifact | 1,048,576 UTF-8 bytes each (1 MiB) | Bounds parser, memory and digest input; reject raw bytes before parsing and canonical output beyond cap |
| Fact snapshot | 4,096 entries and 1,048,576 canonical UTF-8 bytes total | Bounds snapshot copy/resolution work; count IDs, provenance, timestamps, state tags and encoded values |
| Rules per policy | 256 | Caps rule dispatch and diagnostics while allowing many independently scoped boundaries |
| Expression depth | 64 | Root is depth 1; caps recursive implementations and makes iterative implementations straightforward |
| Distinct expression nodes | 10,000 | Count distinct node identities in the in-memory graph / nodes in a decoded tree |
| Expanded expression occurrences | 50,000 | Count every incoming reference/path occurrence, including shared subtrees; abort counting once exceeded |
| Evaluator cost | 100,000 deterministic cost units | Charge all applicable expression occurrences and worst-case membership comparisons before evaluation; no short-circuit discount |
| Membership literals | 1,024 per `IN` node | Count exact typed literals before semantic duplicate validation; duplicates are validation errors |
| Identifier | 128 UTF-8 bytes | Applies to every stable ID, boundary, scope component, enum ID and parameter ID |
| String scalar | 4,096 UTF-8 bytes | Applies to policy literals and supplied fact values; validate before string equality/order |
| Integer magnitude | 4,096 bits | `abs(value).bitLength <= 4096`, with zero bit length 0 |
| Decimal | Precision 256 digits; absolute scale 1,024 | Check before compare or canonical normalization; zero normalization follows §2 |

The cost schedule is deterministic and conservative. Every visited occurrence costs 1 unit. A scalar comparison adds `ceil(comparisonWork / 32)` units, where comparison work is: Boolean/enum/instant/duration `1`; integer `max(abs(left).bitLength, abs(right).bitLength)`; decimal `max(precision(left), precision(right)) + abs(scale(left) - scale(right))`; string `max(UTF8Bytes(left), UTF8Bytes(right))`. `IN` is budgeted as if every member were compared, including the sum of each literal comparison's scalar cost. Boolean short-circuit does not reduce the precharged budget. Overflow while computing the budget is an evaluation-limit failure. The 100,000-unit ceiling allows simple policies near the 50,000 expanded-occurrence ceiling while bounding repeated large-scalar comparisons; it is a deterministic work bound, not a latency guarantee.

The same parser-independent limit checker must be applied to Kotlin DSL-built, programmatically built and decoded definitions. No alternate authoring path receives a larger budget. Values violating type/size bounds are invalid supplied facts at runtime; oversized policy literals are validation failures. Future advanced expression catalogs must define additional work charges before their nodes are supported.

## 7. Codec boundary and digest rules

PAC-2E's codec boundary is `PolicyDefinition` encode/decode plus canonical-byte/digest operations. Decoding never validates or authorizes a policy; callers must pass the decoded definition through the same validator. Codec implementation and JSON compatibility are not part of PAC-2A.

The contract operations are `encode(definition) -> bytes`, `decode(bytes) -> PolicyDefinition`, and `canonicalBytes(valid definition or schema) -> bytes`. Invalid decoded structures are rejected; successful decode does not imply semantic validation. The exact Kotlin signature remains for PAC-2E.

Strict decode must reject malformed UTF-8, BOM, duplicate object keys, unknown fields, unknown node/type discriminators, executable JVM class names, trailing tokens, malformed exact numbers, invalid enum encodings and over-limit input. It must not coerce values or silently ignore fields. Decoded trees undergo the same structural/type/resource validation as DSL-built definitions.

Canonical representation has stable node discriminators and field ordering, deterministic UTF-8 escaping, exact integer encoding, normalized decimal coefficient/scale per §2, exact temporal seconds/nanoseconds, explicit schema ID/revision/digest and stable rule/constraint ordering. Set-like fields encode in canonical sorted order. Canonicalization preserves semantics; it may not reorder non-commutative `AND`/`OR` operands if source order is part of evaluation order.

Integers use canonical base-10 signed integer form (zero is `0`, no leading zeros). A decimal encodes normalized signed integer coefficient and signed scale as separate exact fields; zero is coefficient `0`, scale `0`. No JSON binary floating-point representation is permitted. Instants encode signed epoch seconds and nanoseconds `0..999,999,999`; durations encode the exact normalized seconds/nanoseconds pair. String values use valid UTF-8 with no Unicode normalization.

Schema content digest is:

```text
SHA-256(UTF8("tramai-policy-schema-v1\0") || canonicalSchemaBodyWithoutContentDigest)
```

The canonical body includes schema ID, schema revision, all trusted fact/type/provenance/freshness/operator/boundary descriptors, enum definitions and obligation/capability parameter descriptors. It omits only the `contentDigest` field itself, preventing self-referential hashing. The declared identity is accepted only when ID, revision and recomputed digest all match the resolved trusted schema.

Policy artifact content digest uses a separate domain prefix (`tramai-policy-artifact-v1\0`) and canonical policy bytes; it is a content identifier. A digital signature, signer identity, authorization, activation state and trust decision are separate host-owned records and are never inferred from that digest.

Codec qualification has two separate claims:

1. **Foundation round-trip:** every PAC-2 foundation policy/schema/expression/constraint shape round-trips losslessly, yields deterministic canonical bytes and rejects malformed/unknown/oversized input. This requires production support for that foundation catalog.
2. **Advanced structural feasibility:** representative quantifiers with scoped variables, temporal expression trees and typed obligation arguments are structurally encodable/decodable without claiming validation/evaluation support for those nodes.

JSON remains experimental. Passing one qualification does not imply the other passed and neither proves runtime enforcement.

## 8. Package ownership and parallel plan

The existing module and dependency boundary remain unchanged. The new packages consume shared PAC-1 types; they do not introduce module edges:

| Track | Package/file ownership | Depends on | Contract guard |
|---|---|---|---|
| PAC-2A coordinator | `docs/design/POLICY-AS-CODE-PAC-2A-*`; existing `model`, `schema`, `expression` shared API decisions | PAC-1 | Owns semantic/API decisions; approves any shared type change |
| PAC-2B DSL | `dev.tramai.policy.dsl/**` and DSL tests | `model`, `schema`, `expression`; produces definitions for caller-selected validation | Builder lambdas build trees only; no retained executable closures |
| PAC-2C Validator | `dev.tramai.policy.validation/**`, including unforgeable `ValidatedPolicy` creation and diagnostics | `model`, `schema`, `expression`; host schema/capability input | Full traversal, exact schema binding, deterministic safe diagnostics |
| PAC-2D Evaluator | `dev.tramai.policy.facts/**`, `dev.tramai.policy.evaluation/**` | validated policy from 2C, schema, expression, trusted target-specific snapshot | Fixed target, 3VL, order, cost preflight, no partial result |
| PAC-2E Codec | `dev.tramai.policy.serialization/**` | model/schema/expression and digest contract; decoded result is unvalidated definition | Strict decode, canonical digest, no arbitrary class loading |
| PAC-2F Independent verification | `tramai-policy/src/test/**` and conformance fixtures only | Frozen 2A contracts and independently implemented expectations | No production source ownership; discriminating behavior tests |

The intended source dependencies are `facts -> model/schema`; `validation -> model/schema/expression`; `evaluation -> validation/facts/model/schema/expression`; `dsl -> model/expression/schema`; and `serialization -> model/schema/expression`. Testing may consume every production package. Do not introduce reverse dependencies from model/schema/expression into DSL, validation, evaluation or serialization. Shared PAC-1 package contracts remain coordinator-owned. The implementation must avoid adding a cycle among new PAC-2 packages.

After PAC-2A is accepted and PAC-2B–PAC-2E are separately authorized, those four tracks can start concurrently in isolated worktrees. PAC-2D implements against the contracted `ValidatedPolicy` and fact snapshot boundary; compile-time integration waits for PAC-2C's types, but does not wait to implement or test its evaluator behavior. PAC-2F can prepare independent fixture-driven tests concurrently and integrates them after PAC-2B–PAC-2E have reviewable outputs. No track edits shared identifiers, schema descriptors, expression types or result shapes without coordinator approval. No agents or implementation tracks start as part of this PAC-2A deliverable.

## 9. Verification and acceptance strategy

PAC-2A documentation is accepted when every semantic decision above has an independent expected-result case in the fixture document; the fixtures do not depend on the production evaluator or codec. At each implementation track, run focused tests and verify the corresponding fixture IDs. Before PAC-2 is complete, run module tests, `verifyPr` with the repository's exact change class/base properties, `verify060Architecture`, and `:tramai-policy:verifyTramaiPolicyDependencyIsolation`; exact-head CI must pass. Test evaluator qualification separately from runtime enforcement proof.

No PAC-2B–PAC-2F implementation, runtime enforcement claim, public API freeze, JSON compatibility promise, or 0.7 scope change follows from this contract alone.
