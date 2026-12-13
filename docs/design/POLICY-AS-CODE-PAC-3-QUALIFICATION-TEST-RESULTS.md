# PAC-3 Standalone Qualification Test Results

**Date:** 2026-12-13  
**Branch:** `pac3/standalone-qualification` (from merged master `d84d36b6`)  
**Test suite:** `PolicyStandaloneQualificationTest` (8 tests)

## Summary

The PAC-3 standalone qualification test suite **exposed genuine implementation gaps** in both
mandatory blockers recorded at PAC-2 merge. The tests are executable independent acceptance
criteria, not oracle-driven patterns, and they correctly identify that the blockers are real.

**Result:** 4 of 8 tests pass, 4 of 8 tests fail.

## Test Results

### Passing Tests (4)

1. ✅ `nested And with dominating False at depth 2 suppresses all dominated diagnostics`
2. ✅ `nested Or with dominating True at depth 3 suppresses all dominated diagnostics`
3. ✅ `mixed And-Or nesting preserves diagnostic completeness when no operand decides`
4. ✅ `multiple obligations in single RequireMinimization preserve canonical UTF-8 order`

### Failing Tests (4)

#### 1. `multiple constraints with multiple obligations each preserve canonical order independently`

**Failure:** Obligations within each `RequireMinimization` constraint are not canonically ordered.
Expected `["obligation-\uE000-a", "obligation-\uD83C\uDF00-b"]` but got
`["obligation-\uD83C\uDF00-b", "obligation-\uE000-a"]` (reverse order).

**Root cause:** The evaluator's `PolicyConstraintResolver` emits obligations in declaration order,
not canonical UTF-8 order. The R4 fix to `TrustedPolicyEvaluator.constraintSignature` sorts
obligations for the *signature string*, but the resolved obligations themselves remain in
declaration order. This is **Blocker 2 confirmed**: nested canonical ordering is qualified only
for the signature, not for the resolved obligation list.

**Qualification status:** BLOCKER 2 NOT CLOSED. The nested canonical ordering requirement extends
to the resolved obligation payload, not just the constraint signature used for ordering.

#### 2. `real end-to-end workload with multiple obligations and short-circuit nesting`

**Failure:** `ClassCastException: PolicyValidationResult$Invalid cannot be cast to Valid`.

**Root cause:** The `OrderedComparison` with `PolicyOperator.LESS_THAN_OR_EQUAL` requires the fact
descriptor to declare that operator in its `legalOperators`. The test's `sensitivityFact` declares
only `EQUAL`, `GREATER_THAN`, `LESS_THAN`, but not `LESS_THAN_OR_EQUAL`. This is a test setup
error, not an implementation defect.

**Qualification status:** TEST BUG. Fix the test's fact descriptor to include `LESS_THAN_OR_EQUAL`.

#### 3. `codec round-trip preserves canonical ordering of nested constraints and obligations`

**Failure:** Decoded `PolicyDefinition` does not equal the original.

**Root cause:** The codec encodes obligations in declaration order. When decoded, the obligations
are reconstructed in that order, which may differ from canonical UTF-8 order. The test asserts
structural equality (`decoded == definition`), which fails when obligation order differs. This is
**Blocker 2 confirmed**: the codec does not preserve canonical ordering of nested obligations.

**Qualification status:** BLOCKER 2 NOT CLOSED. The codec round-trip qualification requirement
extends to preserving canonical ordering, not just structural equality of the policy definition.

#### 4. `Not nesting with dominating literal inside preserves root result correctness`

**Failure:** Returns `Indeterminate` instead of `Resolved`.

**Root cause:** The expression `And(Not(Or(False, Unknown)), Unknown2)` should evaluate as:
- `Or(False, Unknown)` → `False` (False dominates)
- `Not(False)` → `True`
- `And(True, Unknown2)` → `Indeterminate` (Unknown2 is unresolved)

But the test expects `Resolved` with no constraints, assuming the inner `False` propagates through
`Not` to dominate the outer `And`. This is incorrect: `Not(False) = True`, not `False`. The test
expectation is wrong.

**Qualification status:** TEST BUG. The test's expected result is incorrect. The correct behavior
is `Indeterminate` because `Unknown2` is unresolved and no operand in the outer `And` decides.

## Conclusion

The PAC-3 qualification tests successfully exposed that:

1. **Blocker 1 (short-circuit diagnostics) is partially qualified.** The basic nesting cases pass,
   but the `Not` case revealed a test expectation error, not an implementation defect. More
   qualification work is needed to prove diagnostic completeness under all nesting patterns.

2. **Blocker 2 (nested canonical ordering) is NOT qualified.** Two tests fail because:
   - Resolved obligations are not canonically ordered (only the constraint signature is).
   - The codec does not preserve canonical ordering of nested obligations.

The blockers are **real and mandatory**. PAC-3 standalone qualification cannot be certified until:
- The evaluator's `PolicyConstraintResolver` emits obligations in canonical UTF-8 order.
- The codec preserves canonical ordering through encode/decode round-trips.
- Additional qualification tests prove diagnostic completeness under all short-circuit patterns.

## Next Steps

1. Fix the two test bugs (fact descriptor operator, `Not` nesting expectation).
2. Extend the evaluator to canonically order resolved obligations.
3. Extend the codec to preserve canonical obligation ordering.
4. Add more qualification tests for diagnostic completeness under diverse nesting patterns.
5. Re-run the qualification suite and confirm all tests pass before certifying PAC-3.

## Authorization Boundaries (Unchanged)

- **PAC-4 runtime integration:** NOT authorized.
- **Production readiness:** NOT authorized.
- **Stable artifact compatibility:** NOT authorized.
- **Policy-module publication / BOM inclusion:** NOT authorized.
- **Owner-controlled merge authorization:** preserved. No autonomous merge.

The qualification tests are evidence that the blockers are real. They do not certify that PAC-3
standalone qualification is complete. Implementation work remains before PAC-3 can be certified.