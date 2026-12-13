# PAC-3 Qualification Blockers

> **Status:** **CLOSED.** These mandatory blockers were recorded at PAC-2 merge (head `d84d36b6`,
> reviewed `6da28dfe`) and closed by PAC-3 standalone qualification, accepted by the owner on
> 2026-12-13. PR #640 was squash-merged at master `28b95774`, the qualified standalone
> Policy-as-Code development baseline. The closure evidence is recorded in the
> [PAC-3 Qualification Report](./POLICY-AS-CODE-PAC-3-QUALIFICATION-REPORT.md). The findings below
> are preserved as the acceptance record; PAC-4 runtime integration, production readiness, stable
> artifact compatibility and policy-module publication remain unauthorized.

## Blocker 1: Short-circuit diagnostic semantics are qualified only at the oracle level

The PAC-2 evaluator implements strong-Kleene dominance: `evaluateAnd`/`evaluateOr` evaluate every
operand into its own diagnostic sink and apply dominance afterwards, so a dominated operand's
unresolved dependency never makes a decided conjunction/disjunction indeterminate (see
`PolicyConditionEvaluator.evaluateAnd`/`evaluateOr`).

**What is qualified:** the R3/R4 acceptance oracles (S03a–d) prove the *public evaluator* returns
`Resolved` with the correct matched-rule/constraint payload when a dominating literal (`False`/`True`)
appears after an unknown operand.

**What is NOT qualified (mandatory PAC-3 blocker):**

1. **Nested short-circuit propagation.** The current fix discards dominated diagnostics only one
   level deep. There is no executable proof that a dominating operand *inside* a nested `And`/`Or`/
   `Not` subtree correctly suppresses or propagates diagnostics to the root result, nor that a
   dominated operand's diagnostics are not silently resurrected by an ancestor.
2. **Diagnostic completeness under dominance.** When no operand decides (all `Indeterminate`), the
   evaluator merges all operand sinks. There is no independent proof that the merged diagnostic set
   is complete, correctly attributed (rule/path), and free of duplicates or dropped entries across
   arbitrary nesting depth.
3. **Real end-to-end workload.** The qualification is oracle-driven with synthetic facts. No real
   governance workload (release projection, obligation minimization, trust-zone classification) has
   exercised the short-circuit path through the actual provider-input adapter.

**Closure requirement:** executable independent acceptance tests that (a) construct nested
`And`/`Or`/`Not` trees with dominating and dominated unknown operands at depth ≥ 2, (b) assert the
exact root result variant, matched-rule set, constraint payload and complete diagnostic set, and
(c) run at least one real end-to-end governance workload through the short-circuit path.

## Blocker 2: Nested canonical ordering is qualified only for U+E000/U+10000 identifiers

The PAC-2 evaluator reuses the canonical UTF-8 ordering authority (`compareByUtf8`/`compareUtf8`)
for rule order, matched-rule order, constraint-signature order, obligation order and parameter order
(see `TrustedPolicyEvaluator`). The R4 oracle S12 proves this for a pair of identifiers that order
differently under UTF-8 bytes (`EE 80 80`) than under JVM UTF-16 string comparison (U+E000 vs
U+10000).

**What is qualified:** the S12 oracle proves the *public evaluator* returns constraints and
matched-rule IDs in canonical UTF-8 order regardless of declaration order, for that specific
identifier pair.

**What is NOT qualified (mandatory PAC-3 blocker):**

1. **Nested constraint/obligation ordering.** S12 permutes two rules each carrying one obligation.
   There is no executable proof that ordering is canonical when a single `RequireMinimization`
   carries multiple obligations whose identifiers trigger the UTF-8/JVM divergence, nor when
   constraints nest (minimization inside minimization, deny alongside multiple minimizations).
2. **Ordering stability across encode/decode.** The codec round-trips the canonical representation,
   but there is no executable proof that a policy encoded, decoded and re-evaluated preserves the
   canonical ordering of nested constraints and obligations.
3. **Real end-to-end workload.** No real governance workload with multiple minimization obligations
   has exercised the canonical ordering path through the actual provider-input adapter.

**Closure requirement:** executable independent acceptance tests that (a) construct policies with
multiple nested constraints and obligations using identifier pairs that diverge under UTF-8 vs JVM
ordering, (b) assert the exact canonical ordering of the resolved constraint set and matched-rule
set, (c) round-trip through the codec and re-assert ordering stability, and (d) run at least one
real end-to-end governance workload with multiple obligations.

## Authorization boundaries (unchanged)

- **PAC-4 runtime integration:** NOT authorized.
- **Production readiness:** NOT authorized.
- **Stable artifact compatibility:** NOT authorized.
- **Policy-module publication / BOM inclusion:** NOT authorized.
- **Owner-controlled merge authorization:** preserved. No autonomous merge.

These blockers do not reopen settled PAC-2 architectural decisions. They record the gap between
oracle-level qualification and the executable independent acceptance evidence required for PAC-3
standalone certification.