#!/bin/bash
# usage: rehearse.sh <before|after> <hostport>
T=$1; PORT=$2; N=h1001-$T
docker rm -f $N >/dev/null 2>&1
S=$(date +%s)
docker run -d --name $N --network n1001 -p $PORT:8080 \
  -e SPRING_PROFILES_ACTIVE=local \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://p1001:5432/heymoa -e REDIS_HOST=v1001 \
  -e AWS_SQS_LISTENER_ENABLED=false -e AWS_ACCESS_KEY_ID=x -e AWS_SECRET_ACCESS_KEY=x -e AWS_REGION=ap-northeast-2 \
  -e OTEL_SDK_DISABLED=true heymoa-server:app1001-$T >/dev/null
for i in $(seq 1 90); do
  H=$(curl -s -m 2 localhost:$PORT/actuator/health); case "$H" in *UP*) break;; esac; sleep 2
done
E=$(( $(date +%s) - S ))
echo "[$T] health=$H startup~${E}s"
python3 $(git rev-parse --show-toplevel)/docs/issues/APP-996-root-project-as-assembly-module/ws-check.py $PORT; echo "[$T] ws-check rc=$?"
docker logs $N 2>&1 | grep -cE 'ERROR|Exception' | sed "s/^/[$T] error-lines=/"
docker rm -f $N >/dev/null
