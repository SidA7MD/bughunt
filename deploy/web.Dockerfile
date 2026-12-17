# Web image: the built learner and administration entries, served by Caddy with the reverse proxy to the backend
# (system design section 13). Built from the repository root: the API client is generated from api/openapi.yaml.
FROM node:24.11.1-bookworm-slim@sha256:48abc13a19400ca3985071e287bd405a1d99306770eb81d61202fb6b65cf0b57 AS build
WORKDIR /src
COPY api/openapi.yaml api/openapi.yaml
COPY web/package.json web/package-lock.json web/
RUN cd web && npm ci --ignore-scripts
COPY web/ web/
RUN cd web && npm run build

FROM caddy:2.10.2@sha256:c3d7ee5d2b11f9dc54f947f68a734c84e9c9666c92c88a7f30b9cba5da182adb
COPY deploy/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/web/dist /srv
