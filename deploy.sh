#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_ENV_FILE="${APP_ENV_FILE:-${ROOT_DIR}/.env.prod}"
MONITORING_ENV_FILE="${MONITORING_ENV_FILE:-${ROOT_DIR}/.env.monitoring}"
COMPOSE_FILE="${ROOT_DIR}/docker/app/compose.yml"

if [ ! -f "$APP_ENV_FILE" ]; then
  echo "App env file not found: $APP_ENV_FILE"
  exit 1
fi

if [ ! -f "$MONITORING_ENV_FILE" ]; then
  echo "Monitoring env file not found: $MONITORING_ENV_FILE"
  exit 1
fi

cd "$ROOT_DIR"

echo "Pulling latest repository changes"
git pull --ff-only

echo "Building Spring Boot jar"
./gradlew bootJar

echo "Building Spring Docker image"
docker compose --env-file "$APP_ENV_FILE" --env-file "$MONITORING_ENV_FILE" -f "$COMPOSE_FILE" build spring

echo "Starting app compose"
docker compose --env-file "$APP_ENV_FILE" --env-file "$MONITORING_ENV_FILE" -f "$COMPOSE_FILE" up -d

echo "App deployment complete"
docker compose --env-file "$APP_ENV_FILE" --env-file "$MONITORING_ENV_FILE" -f "$COMPOSE_FILE" ps
