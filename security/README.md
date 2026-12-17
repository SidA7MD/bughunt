# Dynamic security scan

Phase 7 asks for a dynamic scan on staging (`docs/07-security.md`, API8). It runs with OWASP ZAP against the local staging stack (`deploy/README.md`): the production images, Caddy and its headers, the backend with the stub AI provider.

| Scan | Command (service in `deploy/compose.yaml`) | Gate |
| --- | --- | --- |
| Passive, learner host | `zap` | Any warning not ignored in `zap-baseline.conf` fails |
| Passive, administration host | `zap` with `ZAP_TARGET=admin.web` | Same |
| Active, API from `api/openapi.yaml`, as a signed-in learner | `zap-api` | Any warning not ruled out in `zap-api.conf` fails |

The API scan signs a fresh fictitious learner in (`sign_in.py`), sends its token on every request, runs one thread paced under the per-account limit of 120 requests a minute, and never calls logout or account deletion, which would end its own session (`zap-api.prop`). Reports go to `out/`, ignored by git.

## Ignored alerts

| Rule | Why |
| --- | --- |
| 10049 Storable content | Hashed `/assets` are immutable on purpose; the HTML entries are `no-cache` |
| 10109 Modern web application | Informational: the app is a single-page application |
| 100001 Unexpected content type, outside `/v1` | The web application answers every path with its HTML entry |

## Results

### Passive scans, both hosts

0 failures, 0 warnings, 66 rules passed on each host, after the fixes below.

### Active API scan

Not run to completion yet. A first run called logout and account deletion, which revoked its own token; `zap-api.prop` now excludes both. The rerun is still to do, and its result goes here.

### Fixes made because of the scans

| Finding | Fix | Test |
| --- | --- | --- |
| Source maps published: every bundle ended with `sourceMappingURL` and Caddy served the `.map` files, so the source of a private repository was public | `sourcemap: 'hidden'` in `web/vite.config.ts`; Caddy answers 404 to `*.map` | `web/e2e-staging/demo.spec.ts`, "publishes no source map", failed before the fix |
| Insufficient site isolation against Spectre (no `Cross-Origin-Embedder-Policy`) | `Cross-Origin-Embedder-Policy: require-corp` in `deploy/Caddyfile`; the demo path still runs with no console error | ZAP rule 90004 passes |
| `/v1` without a trailing slash answered the web application's HTML | Caddy sends `/v1` and `/v1/*` to the backend, which answers 404 `application/problem+json` | ZAP rule 100001 passes on `/v1` |
| ZAP 2.16.1 out of date | Image pinned to 2.17.1 by digest | ZAP rule 10116 passes |
