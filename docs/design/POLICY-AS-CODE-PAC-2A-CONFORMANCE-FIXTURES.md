# PAC-2A Independent Expected-Result Fixtures

> These are semantic oracles, not policy artifact JSON and not evidence that an evaluator, validator or codec has been implemented. `Resolved`, `Indeterminate`, `Failed`, `Invalid` and the reason codes are contract vocabulary from [PAC-2A shared contracts](POLICY-AS-CODE-PAC-2A-SHARED-CONTRACTS.md).

## Fixture conventions

- Unless stated otherwise, target scope and boundary match the policy, the host schema is valid and exact, facts are correctly typed, authorized and fresh, and all limits are within bounds.
- `R(...)` means `Resolved(constraints, matchedRuleIds)`; constraints and IDs are shown in canonical sorted order.
- `I(code)` means `Indeterminate` with that fact/truth diagnostic and **no** constraints, resolved obligations or matched-rule set.
- `F(code)` means `Failed` with that evaluation diagnostic and **no** partial result.
- `V(code)` means validation `Invalid` and no `ValidatedPolicy`.
- `T`, `F`, and `U` in Boolean expressions mean true, false and indeterminate respectively. A rule is matched only when its final condition is true.
- Every test that claims a limit boundary includes one value exactly at the limit and one value one unit above it.

## Scalar semantics

| ID | Input | Expected result |
|---|---|---|
| SC01 | Decimal `EQ(1.0, 1.00)` | `T` by numeric comparison |
| SC02 | Decimal `NEQ(1.0, 1.00)` | `F` |
| SC03 | Decimal `IN(1.00, {1.0, 2.0})` | `T` |
| SC04 | Same policy as SC01 with either decimal spelling | Same canonical decimal bytes and same policy artifact digest; in-memory structural equality may differ |
| SC05 | Integer `1` compared to decimal `1.0` | `V(TYPE_MISMATCH)`; no implicit conversion |
| SC06 | String `"é"` (U+00E9) compared with `"e◌́"` (U+0065 U+0301) | Not equal; no Unicode normalization |
| SC07 | String `"A"` compared with `"a"` | Not equal; no case folding |
| SC08 | Equality or membership compares enum values from two distinct enum type IDs | `V(TYPE_MISMATCH)`; never equal across enum types |
| SC09 | Instants with equal epoch-second/nanosecond representations | Equal |
| SC10 | Duration compared with integer nanoseconds | `V(TYPE_MISMATCH)` |
| SC11 | String containing an unpaired UTF-16 surrogate | `I(INVALID_FACT_VALUE)` when supplied as fact; `V(INVALID_POLICY_LITERAL)` when in policy content |
| SC12 | Decimal `1000E-1024` with positive raw scale and trailing coefficient zeros | Raw bounds pass; normalize to coefficient `1`, scale `1021`, then encode/decode with the same digest |
| SC13 | Decimal zero supplied with raw scale `+1024` or `-1024` | Both normalize to coefficient `0`, scale `0`; policy-semantic equality and membership agree |
| SC14 | Decimal `100E+1024` whose raw scale is `-1024` but normalized scale is `-1026` | Reject for canonical normalized scale, despite passing raw precision/scale checks |

## Fact snapshot and validation

| ID | Input | Expected result |
|---|---|---|
| FV01 | Optional fact has fresh, authorized, non-future `Absent`; expression is `IsPresent(f)` | Condition `FALSE`; not indeterminate |
| FV02 | Optional fact has explicit trusted `Absent`; expression reads `f` | `I(OPTIONAL_VALUE_ABSENT)` |
| FV03 | Optional fact omitted from snapshot; expression reads `f` | `I(MISSING_FACT)`, not absence and not false |
| FV04 | Required fact omitted; expression reads `f` | `I(MISSING_REQUIRED_FACT)` |
| FV05 | Present fact contains value of wrong runtime type | `I(INVALID_FACT_VALUE)` |
| FV06 | Fact contains a caller-entered accepted-looking `FactSourceId`, but no trusted adapter established source provenance | `I(UNAUTHORIZED_PROVENANCE)` |
| FV07 | Authenticated source is not in the host descriptor's accepted sources | `I(UNAUTHORIZED_PROVENANCE)` |
| FV08 | Fact age equals declared maximum age | Fact is fresh |
| FV09 | Fact age is one nanosecond greater than maximum age | `I(STALE_FACT)` |
| FV10 | `observedAt > evaluationTime` | `I(INVALID_FACT_TIMESTAMP)` |
| FV11 | Policy schema ID matches but revision differs | `V(SCHEMA_IDENTITY_MISMATCH)` |
| FV12 | Schema ID/revision match but recomputed content digest differs | `V(SCHEMA_DIGEST_MISMATCH)` |
| FV13 | Fact/operator types disagree; expression occurs below a branch that would return false | `V(TYPE_MISMATCH)` before evaluation; short-circuit cannot hide it |
| FV14 | Registered obligation exists, but required capability is unsupported by target host profile | `V(UNSUPPORTED_CAPABILITY)` |
| FV15 | Required obligation argument cannot be resolved from its expression | `I(MISSING_REQUIRED_FACT)` or the corresponding fact-quality code; no unresolved obligation is returned |
| FV16 | No trusted schema resolves the exact policy schema ID/revision/digest | `V(SCHEMA_NOT_FOUND)` |
| FV17 | Diagnostic would otherwise include a secret-bearing literal/fact or parser exception text | Stable code/path only; no supplied value, serialized fragment, stack trace or arbitrary exception text |
| FV18 | Obligation parameter ID exists but supplied expression has a different exact scalar type | `V(OBLIGATION_PARAMETER_TYPE_MISMATCH)`; no implicit coercion |
| FV19 | A policy rule names a boundary unknown to the exact resolved schema | `V(UNKNOWN_BOUNDARY)` before evaluation |
| FV20 | Optional absence has authorized provenance and observation exactly at freshness maximum | `IsPresent(f) = FALSE`; absence is fresh |
| FV21 | Optional absence age is one nanosecond beyond freshness maximum | `I(STALE_FACT)` |
| FV22 | Optional absence provenance is not established by trusted adapter or not accepted by descriptor | `I(UNAUTHORIZED_PROVENANCE)`; claimed time is not trusted |
| FV23 | Authorized optional absence is future-dated by one nanosecond | `I(INVALID_FACT_TIMESTAMP)` |
| FV24 | Snapshot schema ID, revision or content digest differs from the identity bound to `ValidatedPolicy` | `F(SNAPSHOT_SCHEMA_MISMATCH)` before fact resolution |
| FV25 | Fresh, authorized absence is observed for a required fact and a rule reads its value | `I(MISSING_REQUIRED_FACT)`; the observation is valid absence, not malformed value |

## Boolean and rule evaluation

| ID | Input | Expected result |
|---|---|---|
| EV01 | `AND(U, F)` | `F` |
| EV02 | `OR(U, T)` | `T` |
| EV03 | `NOT(U)` | `U` |
| EV04 | `AND(F, expression-with-missing-fact)` | Condition is `F` under short-circuit; no missing-fact diagnostic is emitted for the unvisited operand. Static structure and cost were still checked first |
| EV05 | Same AST as EV04 but expression has an invalid type | `V(TYPE_MISMATCH)` before short-circuit |
| EV06 | Applicable rule and policy declaration order reversed, same facts | Identical canonical result; constraints and matched IDs sorted by stable IDs |
| EV07 | Two true rules: `r-b` denies, `r-a` requires minimization | `R([Deny, RequireMinimization(...)], [r-a, r-b])` in canonical constraint order |
| EV08 | True rule with no constraints | Its rule ID appears in `matchedRuleIds`; constraints remain empty and result is neutral |
| EV09 | False rule that would otherwise deny | `R([], [])`; no authorization implied |
| EV10 | Applicable rule A resolves a deny; rule B is indeterminate | `I(...)` and no partial deny/matched-rule result |
| EV11 | Snapshot would make an applicable rule indeterminate, but the complete applicable policy's preflight cost is over budget | `F(EVALUATION_LIMIT)` before rule evaluation; failure outranks indeterminate and no partial result is returned |
| EV12 | Target is known, but policy scope differs from target scope | `F(SCOPE_MISMATCH)` |
| EV13 | Target boundary is unknown to schema | `F(UNKNOWN_BOUNDARY)` |
| EV14 | Known target boundary has no applicable rules | `R([], [])`; neutral, never permission |
| EV15 | Rule belongs to another known boundary and references missing/invalid facts | Target evaluation unchanged; unrelated rule and its facts are not evaluated |
| EV16 | Applicable rules in different input orders; policy preflight cost exceeds the budget | Same `F(EVALUATION_LIMIT)` before evaluation; no partial constraints |
| EV17 | Explicit evaluation target differs from the target embedded in trusted fact snapshot | `F(TARGET_MISMATCH)` with no evaluation |
| EV18 | Exact target matches but snapshot schema identity differs from validated policy's identity | `F(SNAPSHOT_SCHEMA_MISMATCH)` before evaluation |

## Resolved constraints and determinism

| ID | Input | Expected result |
|---|---|---|
| OB01 | True `RequireMinimization` with all registered required arguments resolving to exact declared scalar types | Resolved constraint contains concrete immutable typed parameters and registered capability identity |
| OB02 | Required argument is absent optional value | `I(OPTIONAL_VALUE_ABSENT)`; no placeholder or partial obligation |
| OB03 | Declarative obligation names unregistered obligation/capability | `V(UNKNOWN_OBLIGATION)` or `V(UNSUPPORTED_CAPABILITY)`; never resolved |
| OB04 | Empty applicable rule set | Empty resolved constraint set is neutral; no `ALLOW` or authorization variant exists |
| OB05 | Same validated policy, schema semantics, target and trusted snapshot supplied twice | Byte/structural-identical resolved constraints, sorted matched IDs and diagnostics |

## Resource boundaries

For every limit below, the exact maximum is accepted if all other rules pass; the maximum plus one is rejected before evaluation. Over-limit policy definitions produce validation invalidity; over-limit runtime inputs/cost produce evaluation failure as specified.

| ID | Input | Expected result |
|---|---|---|
| RL01 | Policy or schema artifact 4,194,304 bytes / 4,194,305 bytes | At limit accepted; over limit rejected before parse/evaluation |
| RL02 | 256 / 257 rules | At limit accepted; over limit validation invalid |
| RL03 | Root depth 64 / 65 | At limit accepted; over limit validation invalid |
| RL04 | Structurally equivalent DAG-backed in-memory expression and expanded tree after encode/decode, each with 50,000 occurrences | Identical validation outcome and policy digest; representation does not affect acceptance |
| RL05 | Expanded expression occurrences 50,000 / 50,001, counting each shared-subtree path | At limit accepted; over limit validation invalid, even if a runtime branch would short-circuit |
| RL06 | Membership set of 1,024 / 1,025 literals | At limit accepted; over limit validation invalid |
| RL07 | Identifier of 128 / 129 UTF-8 bytes | At limit accepted; over limit invalid |
| RL08 | String scalar of 4,096 / 4,097 UTF-8 bytes | At limit accepted; over limit invalid before comparison |
| RL09 | Integer magnitude 4,096 / 4,097 bits | At limit accepted; over limit invalid before comparison |
| RL10 | Raw decimal precision 256 / 257 and raw absolute scale 1,024 / 1,025; separately, normalized decimal precision 256 / 257 and normalized absolute scale 1,024 / 1,025 | Each exact boundary is accepted when all other limits pass; each +1 is invalid. Normalization that crosses canonical bounds is rejected even when raw bounds pass |
| RL11 | Applicable expression and obligation argument trees whose exact preflight cost is 100,000 / 100,001 | 100,000 is within budget; 100,001 gives `F(EVALUATION_LIMIT)` before fact resolution or Boolean evaluation |
| RL12 | Cost-100,001 expression has an initially short-circuiting operand and missing facts in later branches | `F(EVALUATION_LIMIT)` before short-circuit; cost is independent of fact availability and traversal result |
| RL13 | Membership subject matches its first literal but all-member preflight cost is 100,001 | `F(EVALUATION_LIMIT)` before membership evaluation; every member comparison is charged |
| RL14 | A true applicable rule has mandatory obligation argument expressions taking total cost from 99,999 to 100,001; compare with same false condition | True case fails before evaluation at 100,001; false-rule obligation expressions are still included in preflight |
| RL15 | Applicable expression reads a missing fact; compare a short-circuited branch that would read the same missing fact, with identical schema bounds | Both have the same preflight cost; only the evaluated read produces `INDETERMINATE(MISSING_FACT)` |
| RL16 | Cost accumulation exceeds the bounded accumulator's maximum representable nonnegative value | `F(EVALUATION_LIMIT)`; checked addition fails before evaluation and never wraps |
| RL17 | Snapshot with 4,096 / 4,097 entries or total canonical size 1,048,576 / 1,048,577 bytes | At limit accepted; over limit rejected before resolution/evaluation |
| RL18 | Raw decimal `1E+1024` / `1E-1024`, including negative scale; normalized value remains within canonical bounds | Both exact raw scale boundaries accepted and encode/decode with unchanged semantics |
| RL19 | Decimal `100E+1024` normalizes to scale `-1026`, beyond canonical absolute scale; corresponding negative-scale and positive-scale trailing-zero cases | Reject whenever normalized scale crosses the canonical bound; trailing zeros that normalize inward remain accepted |
| RL20 | Decimal zero with raw scales `+1024` and `-1024`; decimal `1.0` versus `1.00` in equality and membership | Zero canonicalizes to coefficient `0`, scale `0`; equality and membership remain numerically equal |
| RL21 | Host bounds raw scale 1, canonical scale 2 | Reject invalid host bounds before accepting policy or fact values |
| RL22 | Host bounds raw scale 3, canonical scale 2; inputs `1.00`, `100`, `0.000`, `0.01`, and `1000` | First four normalize and revalidate under the same bounds; `1000` normalizes to scale -3 and is rejected |

## Codec contract fixtures (future PAC-2E)

| ID | Input | Expected result |
|---|---|---|
| CO01 | Same schema body with/without a supplied digest; digest computed from domain prefix plus body excluding only digest field | Same recomputed digest; a mismatched declared digest is rejected |
| CO02 | Same policy with decimal literal `1.0` versus `1.00` and all else identical | Same normalized decimal bytes and artifact digest |
| CO03 | Duplicate JSON object key, unknown field, unknown node discriminator, trailing token or malformed UTF-8 | Strict decode rejects input; no partial definition |
| CO04 | Artifact has valid content digest but no valid authorization signature/activation record | Content identity can verify; authorization/activation remains unestablished |
| CO05 | Foundation expression tree encode/decode | Semantic round-trip required for foundation qualification |
| CO06 | Advanced quantifier with scoped variable, temporal expression or typed obligation argument | Structural encode/decode feasibility only; no evaluator support is implied |
| CO07 | Unknown advanced node discriminator | Reject; do not retain opaque executable/plugin data |
| CO08 | Policy artifact digest field is included in candidate body during digest computation | Canonical digest calculation omits the digest field itself; content digest is non-self-referential |

