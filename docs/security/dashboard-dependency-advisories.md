# Dashboard dependency advisory assessment

Assessment of `npm audit --omit=dev --json` on 2026-12-12 against the Studio
3.0 lockfile: seven affected package entries (six high, one moderate; no
critical). `--omit=dev` does not mean every returned package runs in the
production application: the production dependency `@tailwindcss/vite` brings
Vite and its build-time dependencies into that tree.

| Package entry | Assessment for the current deployment | Operational boundary |
| --- | --- | --- |
| `vue`, `@vue/server-renderer` ([GHSA-g2v6-rqmx-r4w6](https://github.com/advisories/GHSA-g2v6-rqmx-r4w6)) | The affected renderer is used by a frontend test; the dashboard entry point uses `createApp`, not server-side rendering. No SSR request path is established by this application. The vulnerable package remains installed. | Do not use the installed renderer to render untrusted attribute names; upgrade Vue and the renderer together before introducing SSR. |
| `vite` ([advisories](https://github.com/advisories?query=affects%3Avite)) | Vite is used to compile static assets; the normal Spring dashboard serves the generated files, not a Vite server. Vite development-server, middleware and Windows editor advisories remain relevant when running development tooling. | Keep development/preview servers local and trusted, and do not expose editor integration to untrusted requests. |
| `esbuild` ([GHSA-67mh-4wv8-2f99](https://github.com/advisories/GHSA-67mh-4wv8-2f99)) | The advisory concerns its development server. The configured production build invokes Vite build, not `esbuild.serve`. | Do not expose the development server to untrusted web pages; update the Vite/esbuild toolchain before using it in a less trusted environment. |
| `postcss` ([GHSA-fxqj-rqcc-2cmp](https://github.com/advisories/GHSA-fxqj-rqcc-2cmp), [GHSA-r28c-9q8g-f849](https://github.com/advisories/GHSA-r28c-9q8g-f849)) | Used when compiling CSS. The dashboard does not accept CSS from operators at runtime; malicious build input can still trigger source-map file reads. | Build only trusted source and dependencies in an isolated CI environment without unnecessary secrets. |
| `source-map-js` ([GHSA-68fv-2mgg-jv7q](https://github.com/advisories/GHSA-68fv-2mgg-jv7q)) | Used by build/compiler tooling. An attacker-controlled indexed source map can cause a build-time denial of service; a normal dashboard API response is not a source map input to this tooling. | Restrict build inputs to trusted source and dependencies and bound CI job time. |
| `nanoid` ([GHSA-28wg-ghj8-5hjv](https://github.com/advisories/GHSA-28wg-ghj8-5hjv), [GHSA-2v37-7h3g-55p8](https://github.com/advisories/GHSA-2v37-7h3g-55p8)) | The observed production dependency path is through PostCSS; its call uses a fixed positive length. The dashboard has no direct nanoid invocation. Other custom integrations are outside this assessment. | Do not pass untrusted or nonpositive generator sizes; upgrade the build dependency when compatible fixes are available. |

These are usage-based assessments, not proof that future configurations or
third-party integrations are safe. The installed dependency versions still
match published advisories. Upgrade the affected Vue and build-tool dependency
chains as a separate maintenance change, validate the resulting production
bundle and rerun the audit. The build enables source maps only with the
`tramai.dev` property; treat development artifacts and servers as trusted-only.
