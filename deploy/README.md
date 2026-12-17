# Local staging

The production images on one machine (system design section 13): PostgreSQL, the backend, and Caddy serving the built web application with the reverse proxy and the security headers. Fictitious data only. The AI provider is the **stub** (`docs/05-ai-student-engine.md` section 1), never Gemini: the free tier cannot carry a load test (ADR 0014).

There is no VPS or final domain yet. The same `app.Dockerfile`, `web.Dockerfile` and `Caddyfile` are meant for the server of ADR 0011; the tunnel, Access and TLS are added there.

## Start

Requirements: Docker, a JDK (for the key generator).

```bash
# Secrets, once per machine. deploy/staging.env is ignored by git (*.env).
(java backend/tools/GenerateKeys.java; echo "BUGHUNT_STAGING_DB_PASSWORD=$(openssl rand -hex 24)") > deploy/staging.env

docker compose -f deploy/compose.yaml --env-file deploy/staging.env up -d --build
```

| Host | Address | Serves |
| --- | --- | --- |
| Learner | http://localhost:8088 | `index.html`, `/v1`; `/admin.html` and `/v1/admin` answer 404 |
| Administration | http://admin.localhost:8088 | `admin.html`, `/v1`; `/v1/admin` answers 401 without a Cloudflare Access token |

Options, set in the shell before `up`: `BUGHUNT_LLM_STUB_LATENCY` (default `PT0.8S`, the wait of each stub answer) and `BUGHUNT_WORKER_CONCURRENCY` (default 4, as in `application.yml`).

## Checks

Run the tools with `--no-deps`: otherwise Compose recreates the backend with default settings first.

```bash
C="docker compose -f deploy/compose.yaml --env-file deploy/staging.env"

# Load test, 100 learners (loadtest/README.md). LEARNERS=2 for a smoke run.
$C run --rm --no-deps k6

# Passive scan of each host, then active scan of the API from the contract (security/README.md).
$C run --rm --no-deps zap
$C run --rm --no-deps -e ZAP_TARGET=admin.web zap
$C run --rm --no-deps zap-api

# The demo path in a browser on 3G, and no published source map (method/demo-script.md).
cd web && npx playwright test -c playwright.staging.config.ts
```

Reports land in `loadtest/out/` and `security/out/`, both ignored by git.

## Stop

```bash
docker compose -f deploy/compose.yaml --env-file deploy/staging.env down      # keeps the database volume
docker compose -f deploy/compose.yaml --env-file deploy/staging.env down -v   # deletes it
```
