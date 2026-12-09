# Checkpoint 0.7-XR1 — External Runtime Authority Proof

**Status:** ✅ Complete (Bounded — DECLARED Provenance)  
**Placement:** after 0.7.3 decision semantics; before 0.7.4 evidence/projection contracts are frozen  
**Reference runtime:** Spring AI  
**Change class:** architecture/release proof

## Executive decision

Prove that TramAI can authoritatively govern a declared execution boundary initiated by a **non-TramAI-authored JVM AI workload** without requiring the workload to be rewritten as a TramAI workflow and without introducing a second policy model.

This is a narrow architecture proof. It is not a productionized framework-adapter programme.

## Required flow

```text
Spring AI workload
        ↓
tool/action intent
        ↓
TramAI workload + configuration + run correlation
        ↓
authoritative TramAI governance evaluator
        ↓
ALLOW / DENY / REQUIRE_APPROVAL
        ↓
execute / reject / governed suspension
        ↓
correlated outcome + evidence
```

The exact Spring AI integration mechanism is implementation-specific and may remain experimental.

## Core invariants

```text
external runtime != governance authority
governed workload != TramAI-authored workflow
DENY => no execution at the declared boundary
REQUIRE_APPROVAL => no execution before authoritative approval
adapter failure in authoritative mode => no silent fail-open
observed != enforced
projection/query state cannot authorize execution
```

## Required proof

1. **ALLOW** — an allowed action executes exactly through the declared governed boundary and the outcome correlates to the TramAI decision.
2. **DENY** — a denied action does not execute.
3. **REQUIRE_APPROVAL** — the action cannot execute before approval; after valid approval the continuation preserves workload/run/decision identity (`GovernedContinuableToolCallback` + `ApprovalContinuationBoundaryTest`, verified in `examples/spring-ai-authority-boundary/`).
4. **Identity continuity** — workload, configuration/version, run, policy/decision and correlation identity survive the external-runtime boundary.
5. **Failure semantics** — loss/unavailability of the governance call does not silently become permission where the integration declares authoritative enforcement.
6. **No second policy model** — Spring-specific code translates execution intent but does not recreate TramAI authorization or approval semantics.
7. **Evidence provenance** — emitted evidence identifies the external runtime/integration and represents only the enforcement strength TramAI can prove.
8. **No projection bypass** — the adapter cannot authorize by writing directly to control-plane read models, evidence stores or UI state.

## Enforcement-strength requirement

The reference proof must be **authoritative at the specific declared boundary**: TramAI's denial must be able to prevent that operation.

0.7 may introduce an internal/preview representation capable of distinguishing concepts equivalent to:

```text
AUTHORITATIVE
INSTRUMENTED
OBSERVED
IMPORTED
```

Exact names and public API stability are deferred to the 0.7.4 evidence/projection work.

The integration must never imply that governing one Spring AI boundary proves every possible execution path in the host application is governed.

## Non-goals

- production-quality Spring Boot starter or five-minute adoption flow;
- broad Spring AI feature coverage;
- Koog, LangChain4j, Embabel, ADK or other adapter implementation;
- stable public adapter SPI;
- automatic framework discovery;
- policy simulation/decision preview;
- governance contract-testing SDK;
- Dashboard-specific policy behavior;
- MCP/A2A productization.

Those belong to later roadmap work unless a narrow seam is required to complete this proof safely.

## Exit

XR1 is complete when a non-TramAI-authored Spring AI workload demonstrates the same authoritative TramAI governance meaning used by native execution, and the findings are sufficient for 0.7.4 to finalize evidence authority/provenance without assuming TramAI owns the agent runtime.

If the proof requires a second policy model or reveals that core workload/decision semantics are inherently TramAI-workflow-specific, stop and report the architectural mismatch before 0.7.4 contracts are frozen.

## Criterion-by-Criterion Closure (Criteria 1–8)

| # | Criterion | Status | Evidence (`examples/spring-ai-authority-boundary/`) |
| --- | --- | --- | --- |
| 1 | **ALLOW** | ✅ Closed | `GovernedToolCallback` & `GovernedContinuableToolCallback` delegate exactly once on `PolicyDecision.Allow`; verified by `GovernanceBoundaryTest`, `FrameworkDispatchTest`, and `ApprovalContinuationBoundaryTest` (`A2`). |
| 2 | **DENY** | ✅ Closed | `PolicyDecision.Deny` returns structured `BoundaryRefusal` (`REFUSED_DENY`) with zero delegate invocations; verified by `GovernanceBoundaryTest`, `FrameworkDispatchTest`, and `ApprovalContinuationBoundaryTest` (`A3`, `F4`). |
| 3 | **REQUIRE_APPROVAL** | ✅ Closed | `PolicyDecision.RequireApproval` suspends before side effect (`SUSPENDED_REQUIRE_APPROVAL`, raw token omitted); `continueAfterApproval` re-evaluates resume policy, validates/consumes one-time token, claims continuation atomically, and executes at most once (`ApprovalContinuationBoundaryTest` `A1`–`A5`, `F1`–`F4`). |
| 4 | **Identity continuity** | ✅ Closed | `BoundaryContext` carries `GovernedRunIdentity`, `policyVersion`, and `correlationId` into `PolicyContext`, `ApprovalChallenge` binding (`deploymentDigest` length-prefixed UTF-8), `ApprovalContinuation` (`correlationId` verified on resume), and `AuditEvent` (`GovernedIdentityCarriageTest`, `ApprovalContinuationBoundaryTest` `A6`, `F1`, `F3`). |
| 5 | **Failure semantics** | ✅ Closed | Unavailable `PolicyEngine`, `ApprovalGateCoordinator`, `ApprovalContinuationStore`, or `AuditEngine` fails closed (`REFUSED_GOVERNANCE_UNAVAILABLE`, zero delegate invocations); post-effect completion/audit failures record `APPROVAL_UNCERTAIN_OUTCOME` and block retry (`AdversarialDiscriminatorTest`, `ApprovalContinuationBoundaryTest` `A7`, `F4`). |
| 6 | **No second policy model** | ✅ Closed | All decisions come exclusively from `PolicyEngine.evaluate` (`BEFORE_TOOL_EXECUTION` / `BEFORE_WORKFLOW_RESUME`) and `ApprovalGateCoordinator` / `ApprovalContinuationStore`; zero new public API in `tramai-*` modules. |
| 7 | **Evidence provenance** | ✅ Closed (Bounded — `DECLARED`) | `BoundaryEvidenceRecorder` emits `tool.permission` events with `boundary.id = spring-ai-tool-callback`; `ToolPermissionRuntimeEvidenceExporter` resolves `boundary.enforcementStrength = DECLARED` and `boundary.origin = declared`; approval lifecycle emits `APPROVAL_SUSPENDED` / `APPROVAL_RESUMED` / `APPROVAL_COMPLETED`, linked to `BEFORE_TOOL_EXECUTION` (`REQUIRE_APPROVAL`) in `AuditEvent` via `toolCallIdDigest` (`EvidenceIntegrityTest`, `ToolPermissionEvidenceAttributionTest`, `ApprovalContinuationBoundaryTest` `A6`, `A8`, `ApprovalContinuationHardeningTest` `F3 A8`). |
| 8 | **No projection bypass** | ✅ Closed | Adapter writes no control-plane read models, projection state, or UI state; authorization is exclusively via `PolicyEngine.evaluate` and `ApprovalGateCoordinator`. |

## Provenance Disposition (`DECLARED`)

- **Disposition:** `DECLARED` (bounded to the declared `spring-ai-tool-callback` boundary).
- **Why `DECLARED` rather than native `AUTHORITATIVE`:** The external Spring AI host application is not owned or attested by TramAI; `GovernedToolCallback` and `GovernedContinuableToolCallback` report `EnforcementStrength.AUTHORITATIVE` to callers on the declared callback path, while `ToolPermissionRuntimeEvidenceExporter` resolves the exported runtime-evidence provenance from the boundary registration as `boundary.enforcementStrength = DECLARED` and `boundary.origin = declared`. This preserves honest provenance for 0.7.4 without claiming attestation over ungoverned host-application execution paths.
- **Decision-to-approval linkage boundary:** On the hash-chained `AuditEvent` stream (`AuditEngine`), `BEFORE_TOOL_EXECUTION` (`REQUIRE_APPROVAL`) carries `toolCallIdDigest` matching `APPROVAL_SUSPENDED` (and companion-level monotonic `toolCallId` generation prevents collisions across coordinator instances sharing a `runId`). In exported `tool.permission` `RuntimeEvidenceRecord`s, `ToolPermissionRuntimeEvidenceExporter` (`tramai-security`) filters `metadata` to `TOOL_PERMISSION_ALLOWED_METADATA_KEYS` (`toolName`, `enforcementPoint`, `riskLevel`, `classification`, `classificationSource`) plus attribution and provenance, so `toolCallIdDigest` / `approvalId` cannot appear on exported `tool.permission` `RuntimeEvidenceRecord`s without a `tramai-security` schema/API change.
