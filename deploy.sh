#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${ENV_FILE:-${ROOT_DIR}/.env.prod}"
COMPOSE_FILE="${ROOT_DIR}/docker/app/compose.yml"

if [ ! -f "$ENV_FILE" ]; then
  echo "Env file not found: $ENV_FILE"
  exit 1
fi

cd "$ROOT_DIR"

echo "Pulling latest repository changes"
git pull --ff-only

echo "Building Spring Boot jar"
./gradlew bootJar

echo "Building Spring Docker image"
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" build spring

echo "Starting Spring service only; DB and monitoring compose files are not touched"
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" up -d spring

echo "App deployment complete"
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" ps
