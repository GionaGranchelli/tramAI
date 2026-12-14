# Dashboard dependency security assessment

Assessment of the dashboard npm lockfile on 2026-12-13. After remediation,
`npm audit --omit=dev --json` reports zero vulnerabilities in production
dependencies, and `npm audit --json` reports zero vulnerabilities across the
complete installed tree. The baseline lockfile audit reported seven vulnerable
entries in the production dependency tree (six high and one moderate); the
complete tree reported fourteen findings (six moderate, six high and two
critical).

## Dependency boundaries

The dashboard is packaged as static assets. Vue, Vue Router, Pinia, Dagre,
Vue Flow and Lucide are browser runtime dependencies. Vue's server renderer is
present transitively with Vue, but this application mounts with `createApp`
and does not perform server-side rendering. No SSR request path is present.

`@tailwindcss/vite`, `tailwindcss`, Vite, `@vitejs/plugin-vue`, TypeScript,
Vitest, vue-tsc, jsdom and their transitive packages are build or test tooling.
They are declared in `devDependencies`; the Tailwind Vite plugin is imported
only by `vite.config.ts`, and the Gradle dashboard task builds the assets before
packaging. This classification follows actual use rather than the desired
audit result.

## Baseline findings and remediation

| Advisory area | Baseline exposure and path | Remediation in the lockfile |
| --- | --- | --- |
| Vue server-renderer XSS (GHSA-g2v6-rqmx-r4w6) | `vue` → `@vue/server-renderer`; no server-rendering entry point is used | Vue and its renderer resolve to 3.5.47, beyond the affected range `<3.5.42` |
| Vite and esbuild development server issues (including GHSA-67mh-4wv8-2f99 and GHSA-587h-7wmj-h5pm) | Vite and esbuild are build tools, not browser runtime code. In the baseline, the runtime declaration of `@tailwindcss/vite` brought Vite and esbuild into the production dependency tree even though the plugin is used only from `vite.config.ts`; their development-server and editor advisories do not describe the packaged static application. | Vite resolves to 6.4.6, beyond the affected Vite 6 range ending at 6.4.3. Its esbuild dependency resolves to 0.25.12 and is development-only (`dev: true` in the lockfile), beyond the affected range `<=0.24.2`. Moving `@tailwindcss/vite` to `devDependencies` removes both from the production dependency tree. The vulnerable nested Vite copies from Vitest 2.x were removed by the Vitest upgrade. |
| PostCSS source-map path traversal (GHSA-fxqj-rqcc-2cmp, GHSA-r28c-9q8g-f849) | CSS compilation path through Vite and Vue compiler tooling | PostCSS resolves to 8.5.35, beyond both affected ranges |
| source-map-js indexed-map denial of service (GHSA-68fv-2mgg-jv7q) | Build/compiler tooling; no dashboard API response is parsed as a source map | source-map-js resolves to 1.3.0, beyond the affected range `<1.2.2` |
| nanoid negative/zero-size generator loops (GHSA-28wg-ghj8-5hjv, GHSA-2v37-7h3g-55p8) | Transitive PostCSS dependency; no direct dashboard invocation | nanoid resolves to 3.3.20, beyond both affected ranges |
| Vitest server/mocker and tinypool issues (including GHSA-5xrq-8626-4rwp and GHSA-85c8-ppgw-ccpr) | Test tooling only; not included in the dashboard artifact | Vitest resolves to 5.1.2 with current compatible Vitest packages; full-tree audit reports no findings |
| vue-tsc language-core/minimatch issues (GHSA-g3hv-75wg-m249, GHSA-c859-jr93-m5j4) | Type-check tooling only; not included in the dashboard artifact | vue-tsc resolves to 3.4.1 with patched transitive packages; full-tree audit reports no findings |

The lockfile is the resolution source of truth. The dashboard's Gradle Node
toolchain pins Node 22.12.0, which satisfies the upgraded Vitest runtime
requirement. `npm ci` must be used for reproducible clean installation.

## Ongoing updates

The repository had no Dependabot or Renovate configuration at assessment time.
`.github/dependabot.yml` now checks the dashboard npm project weekly. Automated
updates still require normal review and the dashboard's typecheck, complete
test suite, production bundle, and artifact packaging checks before merge.

No known applicable critical or high severity npm advisory remains in either
the production dependency tree or the complete dashboard dependency tree at
this assessment. No owner exception or review deadline is currently required.
