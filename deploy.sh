#!/usr/bin/env bash
set -e

JAR_NAME="realillust-0.0.1-SNAPSHOT.jar"
JAR_PATH="./$JAR_NAME"
ENV_FILE="./.env.prod"
LOG_FILE="./nohup.out"
JAVA_OPTS="-Xms512m -Xmx512m"

if [ ! -f "$JAR_PATH" ]; then
  echo "Jar file not found: $JAR_PATH"
  exit 1
fi

if [ ! -f "$ENV_FILE" ]; then
  echo "Env file not found: $ENV_FILE"
  exit 1
fi

PID=$(pgrep -f "java .*${JAR_NAME}" || true)

if [ -n "$PID" ]; then
  echo "Stopping running process: $PID"
  kill -15 $PID
  sleep 5
fi

PID=$(pgrep -f "java .*${JAR_NAME}" || true)

if [ -n "$PID" ]; then
  echo "Force stopping process: $PID"
  kill -9 $PID
fi

echo "Starting $JAR_NAME with prod profile"

set -a
. "$ENV_FILE"
set +a

nohup java $JAVA_OPTS \
  -Dspring.profiles.active=prod \
  -jar "$JAR_PATH" \
  > "$LOG_FILE" 2>&1 &

echo "Started. pid=$!"
echo "Log: tail -f $LOG_FILE"
