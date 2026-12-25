# syntax=docker/dockerfile:1
# Caddy serving the React build and proxying /api and /ws. Build context: repo root.

# Static files are architecture-independent, so build them on the native CPU.
FROM --platform=$BUILDPLATFORM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# Locally this image runs as the Caddy service. In production Caddy runs the official
# image and rolling_deploy.sh copies /srv/current out of this image as a new release.
FROM caddy:2.11-alpine
COPY deploy/caddy/Caddyfile /etc/caddy/Caddyfile
# Fail the image build on a broken Caddyfile instead of crash-looping in production.
RUN caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
COPY --from=web /web/dist /srv/current
