# Realillust 배포

운영 배포는 세 개의 Compose로 나눈다.

- `deploy/app/compose.yml`: API 서버, Alloy
- `deploy/db/postgres/compose.yml`: PostgreSQL, postgres-exporter
- `deploy/monitoring/compose.yml`: Prometheus, Loki, Tempo, Grafana

초기에는 한 서버에서 같은 Docker 네트워크를 사용하고, 나중에 EC2를 분리하면 각 엔드포인트만 바꾼다.

## 현재 구조

단일 EC2 안에서 nginx는 호스트에 직접 설치되어 있고, Spring/API와 관측 스택은 Docker로 실행한다.

```mermaid
flowchart LR
  user["사용자"]

  subgraph ec2["단일 EC2"]
    nginx["nginx\nhost process\n:80 / :443"]

    subgraph docker["Docker network: realillust"]
      subgraph app_compose["deploy/app/compose.yml"]
        api["api-server\nSpring Boot\napp :8080\nactuator :8081"]
        alloy["alloy\nOTLP receiver :4317\nDocker log reader"]
      end

      subgraph db_compose["deploy/db/postgres/compose.yml"]
        postgres["postgres\n:5432"]
        pgexporter["postgres-exporter\n:9187"]
      end

      subgraph monitoring_compose["deploy/monitoring/compose.yml"]
        prometheus["prometheus\n:9090"]
        loki["loki\n:3100"]
        tempo["tempo\nOTLP :4317\nHTTP :3200"]
        grafana["grafana\n:3000"]
      end
    end
  end

  user -->|"HTTPS request\napi.realillust.com:443"| nginx
  user -->|"HTTPS request\nmonitoring.realillust.com:443"| nginx

  nginx -->|"proxy\n127.0.0.1:8080"| api
  nginx -->|"proxy\n127.0.0.1:3000"| grafana

  api -->|"JDBC\npush/query\npostgres:5432"| postgres
  pgexporter -->|"pull DB stats\npostgres:5432"| postgres

  prometheus -->|"pull metrics\napi-server:8081/actuator/prometheus"| api
  prometheus -->|"pull metrics\npostgres-exporter:9187/metrics"| pgexporter

  api -->|"push traces\nOTLP gRPC alloy:4317"| alloy
  alloy -->|"push traces\nOTLP gRPC tempo:4317"| tempo

  alloy -->|"pull Docker stdout/stderr\n/var/run/docker.sock"| api
  alloy -->|"push logs\nHTTP loki:3100"| loki

  grafana -->|"query\nprometheus:9090"| prometheus
  grafana -->|"query\nloki:3100"| loki
  grafana -->|"query\ntempo:3200"| tempo
```

## 환경 변수

루트의 `.env.example`을 복사해서 `.env.prod`를 만들고 운영 값을 채운다.

```bash
cp .env.example .env.prod
```

DB 관련 값은 `DB_*`로 통일한다.

```env
DB_HOST=postgres
DB_PORT=5432
DB_NAME=realillust
DB_USERNAME=realillust
DB_PASSWORD=realillust
```

Spring datasource는 `src/main/resources/application-prod.yml`에서 위 값을 사용한다. PostgreSQL 컨테이너는 Compose에서 같은 값을 `POSTGRES_*`로 매핑한다.

## 최초 준비

외부 Docker 네트워크를 한 번 만든다.

```bash
docker network create realillust
```

각 Compose 파일이 이 네트워크를 공유하므로 먼저 생성되어 있어야 한다.

## 실행

DB 실행:

```bash
docker compose --env-file .env.prod -f deploy/db/postgres/compose.yml up -d
```

모니터링 실행:

```bash
docker compose --env-file .env.prod -f deploy/monitoring/compose.yml up -d
```

API 배포:

```bash
git pull --ff-only
./gradlew bootJar
docker compose --env-file .env.prod -f deploy/app/compose.yml build api-server
docker compose --env-file .env.prod -f deploy/app/compose.yml up -d api-server
docker compose --env-file .env.prod -f deploy/app/compose.yml ps
```

## 포트

호스트에는 nginx가 접근할 포트만 연다.

- API: `127.0.0.1:8080`
- Grafana: `127.0.0.1:3000`

API의 actuator는 `8081`에서 뜨고 Prometheus가 Docker 네트워크 내부에서만 접근한다. PostgreSQL, postgres-exporter, Prometheus, Loki, Tempo, Alloy도 Docker 네트워크 내부에서만 사용한다.
