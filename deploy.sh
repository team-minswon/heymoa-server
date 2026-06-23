#!/usr/bin/env bash
set -euo pipefail

APP_NAME="${APP_NAME:-realillust}"
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR_NAME="${JAR_NAME:-realillust-0.0.1-SNAPSHOT.jar}"
JAR_PATH="${JAR_PATH:-$APP_DIR/$JAR_NAME}"
ENV_FILE="${ENV_FILE:-$APP_DIR/.env.prod}"
PID_FILE="${PID_FILE:-$APP_DIR/$APP_NAME.pid}"
NOHUP_LOG="${NOHUP_LOG:-$APP_DIR/nohup.out}"
JAVA_OPTS="${JAVA_OPTS:--Xms512m -Xmx512m}"
SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-prod}"

load_env_file() {
  local file="$1"

  if [[ ! -f "$file" ]]; then
    echo "env file not found: $file"
    return 0
  fi

  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"

    [[ -z "$line" || "$line" == \#* ]] && continue
    [[ "$line" == export\ * ]] && line="${line#export }"
    [[ "$line" != *=* ]] && continue

    local key="${line%%=*}"
    local value="${line#*=}"

    if [[ "$value" == \"*\" && "$value" == *\" ]]; then
      value="${value:1:${#value}-2}"
    elif [[ "$value" == \'*\' && "$value" == *\' ]]; then
      value="${value:1:${#value}-2}"
    fi

    export "$key=$value"
  done < "$file"
}

stop_app() {
  if [[ ! -f "$PID_FILE" ]]; then
    echo "No pid file. Skipping stop."
    return 0
  fi

  local pid
  pid="$(cat "$PID_FILE")"

  if [[ -z "$pid" || ! "$pid" =~ ^[0-9]+$ ]]; then
    echo "Invalid pid file. Removing: $PID_FILE"
    rm -f "$PID_FILE"
    return 0
  fi

  if ! kill -0 "$pid" 2>/dev/null; then
    echo "Process is not running. Removing stale pid file: $pid"
    rm -f "$PID_FILE"
    return 0
  fi

  echo "Stopping $APP_NAME. pid=$pid"
  kill -TERM "$pid"

  for _ in {1..20}; do
    if ! kill -0 "$pid" 2>/dev/null; then
      rm -f "$PID_FILE"
      echo "Stopped $APP_NAME."
      return 0
    fi
    sleep 1
  done

  echo "Process did not stop in time. Killing. pid=$pid"
  kill -KILL "$pid"
  rm -f "$PID_FILE"
}

start_app() {
  local java_opts=()
  read -r -a java_opts <<< "$JAVA_OPTS"

  echo "Starting $APP_NAME"
  echo "Jar: $JAR_PATH"
  echo "Profile: $SPRING_PROFILES_ACTIVE"
  echo "Env: $ENV_FILE"

  nohup java "${java_opts[@]}" \
    -Dspring.profiles.active="$SPRING_PROFILES_ACTIVE" \
    -jar "$JAR_PATH" \
    > "$NOHUP_LOG" 2>&1 &

  local pid="$!"
  echo "$pid" > "$PID_FILE"

  sleep 5

  if ! kill -0 "$pid" 2>/dev/null; then
    echo "Failed to start $APP_NAME. See log: $NOHUP_LOG"
    rm -f "$PID_FILE"
    exit 1
  fi

  echo "Started $APP_NAME. pid=$pid"
  echo "Bootstrap log: tail -f $NOHUP_LOG"
}

main() {
  echo "Deploying $APP_NAME at $(date '+%Y-%m-%d %H:%M:%S')"

  if [[ ! -f "$JAR_PATH" ]]; then
    echo "Jar file not found: $JAR_PATH"
    exit 1
  fi

  load_env_file "$ENV_FILE"

  stop_app
  start_app
}

main "$@"
