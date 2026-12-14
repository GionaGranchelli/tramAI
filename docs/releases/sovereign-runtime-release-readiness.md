# Sovereign Runtime Release Readiness

## Studio 3.0 post-merge status (PR #634)

Studio 3.0 was merged to `master` at `2c2be7f9b5a77417e5dd8e7b433b1f9affb7c435`.
That merge establishes the feature baseline; it does not by itself establish
external consumer installation or final public-release readiness.

This status was re-audited against current `origin/master` at
`c4479bce85b3fd34c7135c9ad3f9b0cb80c6c5e8`. The dashboard module remains
classified `internal` in `config/quality/module-catalog.yml` and is not
published as a Maven artifact. The owner decision for this campaign is to keep
it internal. External dashboard installation from published artifacts is
therefore **UNMET**; this record does not claim that public consumers can
install Studio 3.0. No public artifacts are published by this qualification
campaign.

The source-based release proof is
`examples:spring-sovereign-starter:e2eTest`;
`DashboardControlPlaneReleaseProofE2ETest` covers secured dashboard bootstrap,
governed workflow execution, persisted attempt observation, scoped timeline and
reconstruction reads, and authorization failures. It does not substitute for
the required published-style external consumer qualification: it uses project
dependencies, its governance query is a test stub, and it does not exercise the
browser's graph/waterfall views against staged release artifacts. Qualification
results and remaining consumer gaps must be recorded against the exact final
master commit before release approval.

### Consumer qualification coverage

| Required behavior | Existing evidence | Campaign result |
|---|---|---|
| Clean external installation | No staged dashboard artifact or public coordinate; the owner decision for this campaign is to keep `tramai-dashboard` internal | **UNMET** — external Studio installation requires a future distribution-boundary decision and published dashboard artifact |
| Start with the secured dashboard enabled | `DashboardControlPlaneReleaseProofE2ETest` starts the Spring dashboard under operator security and checks the bootstrap; uses project dependencies | **PARTIAL** — startup path exists, external install is unavailable |
| Upgrade the prior supported database schema | Release proof applies the current migration set to an embedded database; it does not start from a populated prior-release schema | **UNMET** — no 0.6.0-to-0.7.0 JDBC schema upgrade smoke |
| Execute a representative governed workflow | `KtconfReimbursementObservabilityIntegrationTest` runs the governed reimbursement workflow with attributed attempts | **PARTIAL** — source integration test, not staged consumer artifacts |
| Inspect Runs Explorer, graph, and waterfall | KTConf integration covers run discovery and the `/spans` projection; frontend graph/waterfall tests cover rendering semantics separately | **PARTIAL** — no external consumer or browser-to-staged-artifact run |
| Perform scoped forensic reconstruction | `DashboardControlPlaneReleaseProofE2ETest` reads reconstruction with the full governed scope and asserts withheld historical configuration provenance | **PARTIAL** — source project dependencies and a test governance read model |
| Reject unauthorized payload access | KTConf integration requests payload with a governance-only reader and expects `403` | **PARTIAL** — denial path exists; staged consumer qualification absent |
| Permit explicit authorized payload inspection | Controller tests exercise policy and scoped-store behavior, but the host integration test has no authorized payload role/policy path | **UNMET** — no end-to-end authorized host capture integration |
| Clear access after sign-out and capability downgrade | `authenticationInvalidation.spec.ts` mounts the app and asserts sensitive view state is cleared on both events | **PARTIAL** — frontend integration spec with stubbed HTTP, not an external app |
| Handle legacy unscoped observations safely | `RunExplorerAndSpanProjectionControllerTest` excludes legacy and foreign spans; JDBC attempt-store tests omit legacy rows from governed reads | **PARTIAL** — component and persistence tests, no external consumer run |

The current release-verification repository is generated from modules marked
publishable and intentionally excludes the internal dashboard. The existing
`sovereign-runtime-consumer-smoke` therefore proves resolution and startup for
the publishable sovereign-runtime closure only; it cannot establish that an
external application can install Studio 3.0. No result from that smoke should be
reported as dashboard consumer qualification.

### Campaign execution snapshot

The consumer smoke was rerun from this Track B worktree at the current
`c4479bce` master baseline. The KTConf integration and initial release-proof
attempt below were run from the original Track B worktree at `2c2be7f9`; the
successful release-proof rerun was executed on the combined A+B+C worktree at
`c92b77be`. Java-agent and temporary-directory options address local Mockito
attachment and `/tmp` inode constraints; the C test helper directs embedded
PostgreSQL Unix sockets to the configured Java temporary directory.

| Claim | Command and result |
|---|---|
| **VERIFIED** — current-master publishable consumer smoke passes | `JAVA_TOOL_OPTIONS='-javaagent:/home/gionag/.gradle/caches/modules-2/files-2.1/net.bytebuddy/byte-buddy-agent/1.15.11/a38b16385e867f59a641330f0362ebe742788ed8/byte-buddy-agent-1.15.11.jar -Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-track-b-tmp' ./gradlew verifySovereignRuntimeConsumerSmoke -PtramaiPublishReleaseUrl= --no-daemon --no-configuration-cache` — exit 0 on Track B worktree commit `25360c84` based on `c4479bce`; build successful in 36 seconds (184 actionable tasks: 159 executed, 21 from cache, 4 up-to-date). It staged and resolved the 21 publishable sovereign-runtime modules locally; remote publish false and tag false. The internal dashboard is absent from the staged set, so this does not meet external dashboard installation. |
| **VERIFIED** — KTConf runtime integration passes | `JAVA_TOOL_OPTIONS='-javaagent:/home/gionag/.gradle/caches/modules-2/files-2.1/net.bytebuddy/byte-buddy-agent/1.15.11/a38b16385e867f59a641330f0362ebe742788ed8/byte-buddy-agent-1.15.11.jar -Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-track-b-tmp' ./gradlew :examples:spring-sovereign-starter:test --tests '*KtconfReimbursementObservabilityIntegrationTest*' --no-daemon` — exit 0; this is a source-project integration test. |
| **OBSERVED** — initial release-proof attempt blocked before assertions | Track B ran `JAVA_TOOL_OPTIONS='-javaagent:/home/gionag/.gradle/caches/modules-2/files-2.1/net.bytebuddy/byte-buddy-agent/1.15.11/a38b16385e867f59a641330f0362ebe742788ed8/byte-buddy-agent-1.15.11.jar -Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-track-b-tmp' ./gradlew :examples:spring-sovereign-starter:e2eTest --tests '*DashboardControlPlaneReleaseProofE2ETest*' --no-daemon`; it exited 1 because PostgreSQL could not create `/tmp/.s.PGSQL.43393.lock` with `/tmp` out of inodes. This was subsequently addressed by Track C's committed test helper socket-directory setting. |
| **VERIFIED** — combined A+B+C release-proof E2E passes | `JAVA_HOME=/home/gionag/.cache/tramai-studio3-track-c/jdk21 PATH=/home/gionag/.cache/tramai-studio3-track-c/jdk21/bin:$PATH TMPDIR=/home/gionag/.cache/tramai-studio3-integration-tmp JAVA_TOOL_OPTIONS='-javaagent:/home/gionag/.gradle/caches/modules-2/files-2.1/net.bytebuddy/byte-buddy-agent/1.15.11/a38b16385e867f59a641330f0362ebe742788ed8/byte-buddy-agent-1.15.11.jar -Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-integration-tmp' ./gradlew :examples:spring-sovereign-starter:e2eTest --tests '*DashboardControlPlaneReleaseProofE2ETest*' --no-daemon` — exit 0 at combined commit `c92b77be`; 2 tests, 0 failures, 0 errors, 5.713 seconds. XML: `examples/spring-sovereign-starter/build/test-results/e2eTest/TEST-dev.tramai.examples.spring.DashboardControlPlaneReleaseProofE2ETest.xml`. This remains source-project proof, not staged external artifacts. |
| **UNRESOLVED** — full PR qualification | The earlier `2c2be7f9` Track B `verifyPr` attempt was interrupted after about 14 minutes (exit 130), with PostgreSQL socket, `/tmp` inode, and build-logic failures. On the current-master-based Track B head, `verifyPr` with JDK 25, `-PchangeClass=documentation`, exact base properties, and local Java-agent/temp overrides ran 39m24s and exited 1 (363 actionable tasks: 139 executed, 122 from cache, 102 up-to-date). It found a candidate-caused module-card contract defect: the dashboard card lacked the verifier's ten required headings and module-catalog classification link. Those are now restored; the focused `verifyModuleDocContract` passes. **OBSERVED** — a matched `:build-logic:test` comparison for the 21 failing suites on pristine `c4479bce`, using the same JDK 25/temp/javaagent environment and properties, found the same 191 failed test IDs and exception types as Track B (94 `UnexpectedBuildFailure`, 48 `IllegalStateException`, 49 `AssertionFailedError`). After generated paths were normalized, 180/191 top-level diagnostics matched; the remaining 11 were configuration-cache failures caused by Gradle's stated lack of TestKit Java-agent support, with differing generated report hashes. This comparison is limited to those suites and this JDK 25 invocation. A final full `verifyPr` under the repository's Corretto 21.0.5 build-logic JDK remains pending until Track C's full run completes. **VERIFIED** — exact Track B head `acb86939` ran `env JAVA_HOME=/home/gionag/.jdks/corretto-21.0.5 PATH=/home/gionag/.jdks/corretto-21.0.5/bin:$PATH TMPDIR=/home/gionag/.cache/tramai-studio3-track-b-tmp JAVA_TOOL_OPTIONS='-Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-track-b-tmp' ./gradlew verify060Architecture --no-daemon -PchangePolicyBase=c4479bce85b3fd34c7135c9ad3f9b0cb80c6c5e8`; passed in 21 seconds (218 actionable tasks: 64 executed, 3 from cache, 151 up-to-date). **VERIFIED** — exact Track B head `acb86939` ran `env JAVA_HOME=/usr/lib/jvm/java-25-openjdk PATH=/usr/lib/jvm/java-25-openjdk/bin:$PATH TMPDIR=/home/gionag/.cache/tramai-studio3-track-b-tmp JAVA_TOOL_OPTIONS='-Djava.io.tmpdir=/home/gionag/.cache/tramai-studio3-track-b-tmp' ./gradlew verifySovereignRuntimeReleaseCandidate --no-daemon -PchangePolicyBase=c4479bce85b3fd34c7135c9ad3f9b0cb80c6c5e8 -PtramaiVersion=0.7.0-SNAPSHOT -PtramaiPublishReleaseUrl=`; passed in 24 seconds (472 actionable tasks: 221 executed, 1 from cache, 250 up-to-date). It validated and resolved 21 publishable modules locally, skipped signing validation because no signing key was configured, and reported remote publish false and tag false. The internal dashboard is absent from the staged set. |

## Purpose

This document tracks readiness evidence for the declared Sovereign Runtime Release Candidate boundary on `master`.

It is NOT a formal release announcement and does NOT promise API stability. It exists so that reviewers, integrators, and the project itself have an honest, auditable snapshot of what is implemented, what is evolving, and what is intentionally not done.

For the declared RC boundary, see [Sovereign Runtime RC Boundary](sovereign-runtime-rc-boundary.md).

For a practical first-use guide, see [Sovereign Runtime Quickstart](../guides/sovereign-runtime-quickstart.md).

## Target Release Boundary

Candidate release: 0.4.0 was published as the Sovereign Runtime milestone. The post-sovereignty work on master targets 0.5.0.

## Included Capability Areas

| Area | Status | Representative Modules | Evidence |
|---|---|---|---|
| Policy enforcement | Implemented / evolving | tramai-security | Unit + integration tests |
| DLP / redaction | Implemented / evolving | tramai-security | Unit + integration tests |
| Sovereign routing | Implemented / evolving | tramai-sovereign | Unit tests |
| Approval gates | Implemented / evolving | tramai-security / tramai-sovereign | Unit + integration tests |
| Replay-safe resume | Implemented / evolving | `tramai-security`, `tramai-engine` | Unit + integration tests |
| Encrypted file persistence | Implemented / evolving | tramai-persistence-file | Unit + integration tests |
| Audit chain | Implemented / evolving | tramai-security | Unit tests |
| Audit outbox (persistence + dispatch) | Implemented / evolving | tramai-spring-boot-starter-sovereign-ops | Unit + integration tests |
| Background worker (recovery + dispatch) | Implemented / evolving | tramai-spring-boot-starter-sovereign-ops | Unit + integration tests |
| Worker observer SPI | Implemented | tramai-spring-boot-starter-sovereign-ops | Unit tests |
| OpenTelemetry worker metrics | Implemented | tramai-spring-boot-starter-sovereign-ops-observability | Unit tests |
| Optional read-only Actuator worker status endpoint and health component | Implemented / opt-in | tramai-spring-boot-starter-sovereign-ops-actuator | Unit + auto-config + health-tree integration tests |
| Micrometer worker metrics bridge | Implemented / opt-in | tramai-spring-boot-starter-sovereign-ops-micrometer | Unit tests |
| Worker observability runbook | Implemented | docs/operations/sovereign-ops-worker-observability-runbook.md | Documentation review |
| Evidence generation | Implemented / evolving | Release artifacts, examples | Smoke tests |
| Sovereign document intelligence example | Implemented | examples:sovereign-document-intelligence | Smoke test |

## Not Included in the Original 0.4.0 RC — Now Implemented on Master

These capabilities were not included in the original 0.4.0 Sovereign Runtime RC, but have been completed on the `master` branch targeting 0.5.0:

| Capability | Current Status |
|------------|---------------|
| JDBC/database-backed persistence (PostgreSQL-backed approval, audit, outbox stores) | ✅ Implemented on master |
| Transactional approval mutation + audit outbox boundary | ✅ Implemented on master |
| JDBC worker lease coordination (multi-node audit outbox worker coordination) | ✅ Implemented on master |
| Production deployment runbook (JDBC persistence stack) | ✅ Implemented on master |
| Regulated claim triage JDBC E2E proof | ✅ Implemented on master |
| Approved-resume lifecycle JDBC E2E proof | ✅ Implemented on master |

## Studio 3.0 on `master`

| Capability | Current Status |
|---|---|
| Secured dashboard bootstrap, sovereign control-plane integration, and Studio 3.0 browser application | ✅ Merged by PR #634 at `2c2be7f9`; external consumer installation remains unqualified because `tramai-dashboard` is internal and unpublished. See the post-merge consumer coverage matrix above. |

## Not Included — Explicitly Deferred

These capabilities remain intentionally deferred and are not claimed as complete, stable, or production-ready in 0.5.0:

- Stable 1.0 public API
- Maven Central release of sovereign runtime modules (not verified)
- Broad REST/Actuator operational control endpoints beyond the scoped sovereign approval, workflow-cancellation, and governance-inspection control plane
- Production monitoring runbook
- GA dashboard distribution (`tramai-dashboard` remains an internal, unpublished module; source-based HTTP bootstrap and frontend tests do not qualify an external published-artifact consumer)
- Key rotation
- Complete API reference documentation

No timelines are committed for these items.

## Release Validation Commands

### Canonical release-candidate verification

Run the full local sovereign runtime release-candidate validation chain:

```bash
./gradlew verifySovereignRuntimeReleaseCandidate --no-configuration-cache --rerun-tasks
```

This validates the full evidence chain — full subproject test suite, release readiness, local publication, signed bundle dry-run, consumer-resolution smoke, release artifact generation, release manifest verification, sovereign document intelligence evidence run, and evidence index generation. It does not publish remotely, create a tag, or claim Maven Central availability.

### Targeted validation commands

For debugging or rapid iteration, use individual commands:

```bash
# Full test suite (all modules, no cache; excludes @Tag("e2e") suites)
./gradlew test --rerun-tasks

# Sovereign starter E2E release proof (embedded PostgreSQL + MockMvc)
./gradlew :examples:spring-sovereign-starter:e2eTest --rerun-tasks

# Studio 3.0 dashboard module tests (Kotlin + Vue 3 Vitest suite)
./gradlew :tramai-dashboard:check --rerun-tasks

# Release metadata and artifact validation
./gradlew verifyReleaseReadiness

# Sovereign runtime local publishability
./gradlew verifySovereignRuntimePublication

# Sovereign runtime signed bundle dry-run (default — no signing)
./gradlew verifySovereignRuntimeSignedBundle

# Sovereign runtime signed bundle dry-run (with optional signing)
./gradlew verifySovereignRuntimeSignedBundle \
  -PsigningKey="$SIGNING_KEY" \
  -PsigningPassword="$SIGNING_PASSWORD"

# Sovereign runtime consumer-resolution smoke
./gradlew -p examples/sovereign-runtime-consumer-smoke test

# Sovereign ops module tests
./gradlew :tramai-spring-boot-starter-sovereign-ops:test --rerun-tasks

# Observability module tests
./gradlew :tramai-spring-boot-starter-sovereign-ops-observability:test --rerun-tasks

# Micrometer module tests
./gradlew :tramai-spring-boot-starter-sovereign-ops-micrometer:test --rerun-tasks

# Actuator module tests (worker status endpoint + health component)
./gradlew :tramai-spring-boot-starter-sovereign-ops-actuator:test --rerun-tasks

# Reference example smoke test
./gradlew :examples:sovereign-document-intelligence:run
```

Also runnable via the canonical verification chain: `./gradlew verifySovereignRuntimeReleaseCandidate --no-configuration-cache --rerun-tasks`.

## Release Risks

| Risk | Severity | Mitigation |
|------|----------|------------|
| APIs are still evolving | Medium | active-development banner on README and docs |
| Preview APIs may evolve | Medium | Documented as preview in API stability boundary; build guards prevent accidental promotion |
| JDBC implementations are internal | Medium | Documented as internal in API stability boundary; consumers should depend on SPIs only |
| No key rotation | Low | Documented as deferred; encrypted resume credential custody uses fixed key |
| Reviewer UI is not production-grade | Low | Disabled by default; documented as preview |
| Alert thresholds need tuning | Low | Alert examples carry WARNING headers stating thresholds must be tuned |
| External credentials not in deterministic gate | Low | External credential validation is out of scope for the sovereign offline verification harness |
| Evidence verifies structure not truth | Low | Documented as structural tamper-evidence only; no evidence-truth claims

## Merge-Readiness Checklist

- [x] Full test suite green
- [x] Sovereign example smoke run green
- [x] Status docs aligned with current master
- [x] README not overclaiming
- [x] New modules listed in module matrix
- [x] No production-ready or stable-1.0 claims
- [x] No Maven Central claim for sovereign runtime modules unless verified
- [x] CHANGELOG.md has Unreleased section

Checklist last verified: 2026-07-16 (PR #202 0.5.0 release preparation).

## Sovereign Runtime Release-Candidate CI Gate

The repository now includes a dedicated workflow for validating the sovereign runtime release boundary:

`.github/workflows/sovereign-runtime-release-candidate.yml`

**Name:** Sovereign Runtime Release Candidate

**Triggers:**

- `workflow_dispatch` — run manually without tagging or publishing
- `pull_request` targeting release-critical paths

**What it validates:**

- Canonical `verifySovereignRuntimeReleaseCandidate` task: full subproject test suite, release readiness metadata and artifacts, local sovereign runtime publication (POMs, sources, javadoc), signed bundle dry-run (bundle manifest + verification repo), consumer-resolution smoke test using the generated sovereign runtime verification repository, release artifact preparation and manifest verification, sovereign document intelligence evidence run, and evidence index generation
- Verified `dev.tramai` dependency closure policy:
  - only `build/sovereign-runtime-release-verification-repo` is allowed for TramAI dependencies
  - `mavenLocal` and `mavenCentral` are blocked for the verified closure
- Release artifact preparation and manifest verification
- Sovereign document intelligence evidence run

**What it does NOT do:**

- Publish to Maven Central or Sonatype
- Create a tag or GitHub release
- Bump the version
- Require signing keys
- Freeze APIs

**Artifacts uploaded:**

| Artifact | Contents |
|----------|----------|
| `sovereign-runtime-bundle-manifest` | Bundle manifest JSON |
| `sovereign-runtime-local-maven-repo` | Dedicated verification Maven repository used by the standalone consumer smoke test |
| `sovereign-release-artifacts` | Release artifact manifest + generated release artifacts |
| `sovereign-release-evidence-index` | Evidence index JSON + Markdown |

Run from the Actions tab: **Sovereign Runtime Release Candidate** → **Run workflow**.

## Sovereign Release Evidence Index

The release-candidate workflow also generates a release evidence index at `build/sovereign-runtime-release/`:

- `evidence-index.json` — machine-readable, ties together commit metadata, validation gates, artifact hashes
- `evidence-index.md` — human-readable summary with artifact and gate tables

The index includes SHA-256 hashes for files and deterministic tree hashes for directories.

The index does **not** contain secrets, credentials, signing keys, or absolute machine paths.

## Current Evidence Chain

The current sovereign runtime release-candidate chain is:

1. Run the canonical `verifySovereignRuntimeReleaseCandidate` task, which aggregates the full local verification chain.
2. Generate required release artifacts.
3. Publish the sovereign runtime modules into the dedicated local verification repository.
4. Run the standalone consumer smoke test.
5. Ensure the consumer resolves `dev.tramai` dependencies from the verification repository only.
6. Generate the evidence index from a typed model.
7. Serialize the evidence index with structured JSON generation.
8. Parse the written JSON back with `JsonSlurper`.
9. Validate the evidence schema, artifact list, check map, and `devTramaiResolutionPolicy`.
10. Generate the human-readable Markdown evidence index.

The evidence index records file SHA-256 hashes and deterministic directory tree hashes for the generated release evidence.

The observability documentation validation (`verifySovereignOpsObservabilityDocs`) ensures that the runbook, metric names, health indicator docs, and PromQL references do not silently drift from the implementation. The Actuator health-tree integration tests (`SovereignOpsWorkerHealthEndpointIntegrationTest`) prove that the health component is registered in the real Spring Boot `HealthContributorRegistry` with the expected component name `tramaiSovereignOpsWorker`.

## Verified Dependency Closure

The sovereign runtime release-candidate workflow now verifies that the standalone consumer smoke test resolves the TramAI sovereign runtime from the dedicated verification repository:

`build/sovereign-runtime-release-verification-repo`

The generated evidence index records this as `devTramaiResolutionPolicy`.

For `dev.tramai` dependencies, the policy explicitly validates:

- `allowedRepositories`: `["build/sovereign-runtime-release-verification-repo"]`
- `blockedRepositories`: `["mavenLocal", "mavenCentral"]`
- `coverage`: `"full-dev-tramai-dependency-closure"`

This means the release-candidate evidence does not merely prove that the consumer smoke test passed. It proves that the standalone consumer resolved the full `dev.tramai` dependency closure from the generated verification repository, not from the developer machine's Maven local cache or Maven Central.

This does not claim Maven Central publication. It only proves local release-candidate completeness.
