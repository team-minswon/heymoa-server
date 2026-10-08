#!/usr/bin/env bash
# 로컬 롤백 리허설(qa.md Q9): 같은 DB 로 이전 이미지 → 최종 이미지 → 이전 → 최종 순으로 번갈아 기동하고 각 단계를 기록한다.
# 사용: rehearse.sh up | run | down      (이미지: heymoa-server:app956-before / app956-after)
#   up    네트워크·PostgreSQL 18.4·Valkey 9.1 컨테이너를 띄운다(테스트가 쓰는 이미지 버전)
#   run   네 단계를 돌며 출력한다. 실제 비밀 값은 없다 — local 프로파일의 개발용 기본값(heymoa/heymoa)과 더미 AWS 값만 쓴다
#   down  컨테이너·네트워크를 지운다(볼륨은 만들지 않는다 — 이름 있는 볼륨 없이 PG 데이터는 컨테이너와 함께 사라진다)
set -u
NET=n956; PG=r956-pg; VK=r956-valkey; PORT=18956
case "${1:-}" in
up)
  docker network create $NET >/dev/null
  # 익명 볼륨이 남지 않게 --rm + tmpfs 로 데이터를 둔다
  docker run -d --rm --name $PG --network $NET --tmpfs /var/lib/postgresql -e POSTGRES_DB=heymoa -e POSTGRES_USER=heymoa -e POSTGRES_PASSWORD=heymoa postgres:18.4 >/dev/null
  docker run -d --rm --name $VK --network $NET valkey/valkey:9.1 >/dev/null
  for i in $(seq 1 30); do docker exec $PG pg_isready -U heymoa -d heymoa >/dev/null 2>&1 && break; sleep 1; done
  docker exec $PG pg_isready -U heymoa -d heymoa; echo "postgres: $(docker exec $PG postgres --version)"; echo "valkey: $(docker exec $VK valkey-server --version)" ;;
run)
  HERE="$(cd "$(dirname "$0")" && pwd)"
  WS="$HERE/../APP-996-root-project-as-assembly-module/ws-check.py"
  psql() { docker exec $PG psql -U heymoa -d heymoa -Atc "$1"; }
  n=0
  for tag in before after before after; do
    n=$((n+1)); N=r956-app; S=$(date +%s)
    echo "=== 단계 $n: $tag ($(date +%T))"
    docker rm -f $N >/dev/null 2>&1
    docker run -d --name $N --network $NET -p $PORT:8080 \
      -e SPRING_PROFILES_ACTIVE=local -e SPRING_DATASOURCE_URL=jdbc:postgresql://$PG:5432/heymoa -e REDIS_HOST=$VK \
      -e AWS_SQS_LISTENER_ENABLED=false -e AWS_ACCESS_KEY_ID=dummy -e AWS_SECRET_ACCESS_KEY=dummy -e AWS_REGION=ap-northeast-2 \
      -e OTEL_SDK_DISABLED=true heymoa-server:app956-$tag >/dev/null
    H=""
    for i in $(seq 1 90); do H=$(curl -s -m 2 localhost:$PORT/actuator/health); case "$H" in *UP*) break;; esac; sleep 2; done
    echo "health(호스트→포트 $PORT, 기동 후 ~$(( $(date +%s)-S ))s): ${H:-없음}"
    echo "태스크 정의의 healthCheck 와 같은 명령(컨테이너 안 curl -fsS): $(docker exec $N curl -fsS localhost:8080/actuator/health)"
    python3 "$WS" $PORT; echo "ws-check rc=$?"
    L=$(docker logs $N 2>&1)
    echo "--- 시작 줄"
    echo "$L" | grep -E 'Starting .*Application|profile is active|Tomcat started on port|Started .* in ' | sed -E 's/^[0-9T:.Z-]+ +//' | cut -c1-200
    echo "--- Flyway"
    echo "$L" | grep -iE 'flyway|Migrating|Successfully applied|up to date|Current version' | sed -E 's/^[0-9T:.Z-]+ +//' | cut -c1-200
    echo "--- ERROR/WARN-시작-예외: ERROR=$(echo "$L" | grep -c ' ERROR ') Exception줄=$(echo "$L" | grep -c 'Exception')"
    echo "$L" | grep ' ERROR ' | head -3 | cut -c1-220
    echo "--- flyway_schema_history: 적용 $(psql 'select count(*) from flyway_schema_history where success') / 실패 $(psql 'select count(*) from flyway_schema_history where not success') / 마지막 $(psql 'select version from flyway_schema_history order by installed_rank desc limit 1') / (버전,체크섬) 목록 md5 $(psql 'select version||chr(58)||coalesce(checksum::text,chr(48)) from flyway_schema_history order by installed_rank' | md5)"
    docker rm -f $N >/dev/null
  done ;;
down)
  docker rm -f r956-app $PG $VK >/dev/null 2>&1; docker network rm $NET >/dev/null 2>&1; echo "정리됨" ;;
*) echo "사용: $0 up|run|down"; exit 2 ;;
esac
