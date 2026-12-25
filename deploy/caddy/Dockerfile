# syntax=docker/dockerfile:1
# Caddy serving the React build and proxying /api and /ws. Build context: repo root.

FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM caddy:2-alpine
COPY deploy/caddy/Caddyfile /etc/caddy/Caddyfile
# Fail the image build on a broken Caddyfile instead of crash-looping in production.
RUN caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
COPY --from=web /web/dist /srv
