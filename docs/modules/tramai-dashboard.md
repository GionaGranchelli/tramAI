# Module: `tramai-dashboard`

> **One-liner:** Internal Studio 3.0 browser dashboard and Spring MVC adapter for sovereign operations.

> **Classification / layer / maturity / publishability / release:** see [`config/quality/module-catalog.yml`](../../config/quality/module-catalog.yml) and the [module matrix](../../docs/reference/module-matrix.md)

## Purpose and distribution

`tramai-dashboard` packages the Studio 3.0 browser application and the small
Spring MVC adapter that serves it. The browser UI is a replaceable client of the
secured sovereign operations REST endpoints; it does not own workflow,
governance, authorization, or persistence behavior.

This module is **internal and is not published as a Maven artifact**. There is
no supported external coordinate or BOM entry for it. A host building from the
TramAI source repository can add it as a Gradle project dependency. Installing
Studio from published-style artifacts is not currently supported until the
project changes that distribution boundary. See the [consumer wiring guide](../guides/ktconf-observability-wiring.md)
for the verified source-integration setup and its release limitations.

The dashboard stays optional: applications that do not include this module can
continue to use the headless control-plane APIs directly.

## Architecture

### Responsibility

Packages the Studio 3.0 browser application and serves it as an optional view over the secured sovereign operations REST endpoints. It does not own workflow execution, governance, authorization, or persistence.

### Public entry points

This module is **internal and not published for external consumption**; it has no published consumer API or supported Maven coordinate. `DashboardAutoConfiguration`, the MVC resource handler, and the runtime bootstrap endpoint are repository-facing implementation surfaces. The supported external contracts are the published headless APIs and REST adapters.

### Internal extension points

- Spring MVC resource-handler and bootstrap configuration.
- Vue frontend built from the committed npm lockfile and packaged with the module.

### Significant dependencies

- Spring Boot web adapter and frontend build tooling. Authoritative dependency and publishability data are in [module-catalog.yml](../../config/quality/module-catalog.yml).
- The dashboard calls the sovereign operations HTTP API; it does not depend on persistence stores.

### Lifecycle ownership

- Spring owns adapter and resource-handler lifecycle. The host owns security, operator identity and capability mapping, observation stores, disclosure policy, and payload retention.

### Thread-safety and concurrency

- Spring singleton components serve concurrent HTTP requests. Authorization is enforced by server-side security filters; the frontend auth indicator is only a UI hint.

### Failure semantics

- HTTP and control-plane failures remain server responses; unavailable or incomplete evidence is reported according to the REST contracts. The dashboard does not infer authorization or causality from timestamps.

### Contract tests / TCKs

- Dashboard adapter, frontend, and sovereign control-plane behavior are covered by module tests and the release proof. Published-artifact consumer installation remains unqualified while this module is internal.

### Do not

- Do not add engine, provider, governance, authorization, or persistence logic here.
- Do not imply the module is externally installable or that production payload capture is automatic.

### Related architecture

- [ARCHITECTURE.md](../../ARCHITECTURE.md) — operations-observability layer.
- [consumer wiring guide](../guides/ktconf-observability-wiring.md) and [payload disclosure guide](../guides/dashboard-payload-disclosure.md).

## Activation and configuration

When present on a Spring Boot application's classpath, static resources are
served at `/dashboard/**` and the runtime bootstrap is available at
`/tramai-settings.js`. `/dashboard` redirects to `/dashboard/`. Set
`tramai.dashboard.enabled=false` to disable the UI. The UI bootstrap's auth
indicator follows `tramai.dashboard.auth.required` when explicitly set;
otherwise it reflects whether sovereign operator security is enabled. This
indicator is a UI hint only. The server-side security filter remains the
authorization boundary.

For governed endpoints, configure the secured REST control plane and map
trusted operator roles to the required capabilities. Governance, Runs Explorer
and trace reads require `inspect-governance`; payload reads require the
separate `inspect-payload` capability and a host-provided disclosure policy.
See the [consumer wiring guide](../guides/ktconf-observability-wiring.md) and
[payload disclosure guide](../guides/dashboard-payload-disclosure.md).

## Packaging and development

The Gradle module builds its Vue frontend using the committed npm lockfile,
then packages `src/main/frontend/dist` under
`META-INF/tramai-dashboard/`. Production deployments do not need Node.js. The
frontend uses Node 22.12.0 and npm 10.9.2 for builds.

From a repository checkout:

```bash
./gradlew :tramai-dashboard:check
./gradlew :tramai-dashboard:jar
```

`check` runs frontend type checking and the Vitest suite. `jar` builds and
packages the production frontend. Use the secured REST adapter and the
dashboard from the same compatible TramAI revision.

## Runtime boundaries

- The dashboard calls HTTP APIs; it does not read persistence stores or infer
  authorization decisions.
- Workflow graphs and waterfalls show recorded containment, predecessor,
  branch, retry, resume, and invocation links only when the evidence carries
  those relationships. Timestamps alone do not establish causality.
- Runs Explorer uses bounded pages (maximum 100 entries, offset at most
  10,000). The file-backed catalog scans at most 10,000 entries per query and
  reports unavailable when that capacity is exceeded. Use an indexed catalog
  for larger installations.
- Attempt and trace observation requires the corresponding observer/store
  wiring. JDBC-backed workflow trace evidence requires the documented V11,
  V12, and V13 migrations. Governed reads require complete run-scope
  attribution; legacy unscoped observations are not included in scoped views.
- Forensic reconstruction reports the limits of available observations. It
  does not replay execution, establish causality from timestamps, authenticate
  historical configuration, or substitute current configuration.
- Payload inspection is opt-in. Installing the dashboard does not capture
  production payloads. The host owns the capture integration, scoped storage,
  disclosure policy, access-control mapping, retention, and durable storage.

## Public API and consumer migration

The dashboard has no published JVM consumer API. Host integrations should
depend on the published headless contracts and REST adapters, and should
review [`config/quality/api-migrations.yml`](../../config/quality/api-migrations.yml)
for release-specific source and binary compatibility requirements. In
particular, Kotlin exhaustive `when` expressions over
`HistoricalConfigurationReference` must handle `Unavailable`, and exhaustive
`when` expressions over `ReconstructionLimitation` must handle
both `HISTORICAL_CONFIGURATION_UNVERIFIED` and
`HISTORICAL_CONFIGURATION_SCOPE_UNAVAILABLE`. The first says a supplied
configuration reference has no authenticated provenance. The second says the
source withheld a reference because it was not scoped to the governed identity.
Neither condition is equivalent to a completed lookup that found no recorded
configuration (`NotRecorded`).
