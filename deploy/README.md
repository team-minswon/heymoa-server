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
        alloy["alloy\nOTLP receiver :4317\nDocker log reader\nJSON log parser"]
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

  alloy -->|"pull Docker stdout/stderr JSON logs\n/var/run/docker.sock"| api
  alloy -->|"push parsed logs\nHTTP loki:3100"| loki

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

## Grafana 대시보드

Grafana는 datasource와 dashboard를 provisioning으로 관리한다.

- datasource: `deploy/monitoring/grafana/provisioning/datasources/datasources.yml`
- dashboard provider: `deploy/monitoring/grafana/provisioning/dashboards/dashboards.yml`
- dashboard JSON: `deploy/monitoring/grafana/dashboards/realillust`

기본 대시보드는 `Realillust` 폴더에 생성된다.

- `Realillust API Overview`: API 상태, 요청 처리량, 5xx 비율, 오류 처리량, 응답 시간 p95, JVM 메모리, CPU, JVM GC pause, JVM thread, HikariCP 연결/사용률, 로그 레벨별 건수, 최근 WARN/ERROR 로그
- `Realillust PostgreSQL Overview`: postgres-exporter 상태, PostgreSQL 상태, 연결 수, 최대 연결 사용률, DB 크기, 캐시 hit 비율, 트랜잭션 처리량, 튜플 처리량, deadlock 발생률, lock 수

API golden signals는 다음 패널로 본다.

- Traffic: 요청 처리량, HTTP 요청 처리량
- Latency: 응답 시간 p95, HTTP 응답 시간 p95
- Errors: 5xx 비율, HTTP 오류 처리량, 최근 WARN/ERROR 로그
- Saturation: CPU 사용률, JVM 메모리, JVM GC pause, JVM 스레드, HikariCP 사용률

DB는 연결 포화도, 캐시 hit, 트랜잭션/튜플 처리량, deadlock, lock 수를 중심으로 본다. 단, slow query는 현재 PostgreSQL exporter 기본 지표만으로는 직접 보기 어렵다.

현재 Tempo metrics-generator는 사용하지 않으므로 trace 기반 service graph나 span metrics 대시보드는 기본 대시보드에 넣지 않는다. trace는 Grafana의 Tempo Explore에서 본다.

응답 시간 p95는 Spring actuator의 `http_server_requests_seconds_bucket` 지표를 사용한다. 이 지표는 운영 profile에서 HTTP server request histogram을 켜야 나온다. WARN/ERROR 로그 패널은 해당 시간 구간에 WARN/ERROR 로그가 없으면 비어 보일 수 있다.

대시보드나 Grafana provisioning을 바꾼 경우에는 monitoring compose를 다시 올린다.

```bash
docker compose --env-file .env.prod -f deploy/monitoring/compose.yml up -d grafana
```

## 로그

운영 로그는 파일로 남기지 않고 API 컨테이너의 stdout/stderr로 JSON 한 줄씩 출력한다. Docker가 이 로그를 `json-file`로 보관하고, Alloy가 Docker socket으로 읽어서 Loki로 push한다. 현재 방식은 OTel Logs를 OTLP로 직접 보내는 방식이 아니다.

- Spring Logback: JSON stdout 로그 생성
- Docker: 컨테이너 stdout/stderr 보관
- Alloy: Docker 로그를 읽고 `level`, `trace_id`, `span_id`, `requestId`를 파싱
- Loki: Alloy가 push한 로그 저장
- Grafana: Loki 조회

`trace_id`, `span_id`, `requestId`는 Loki label로 올리지 않고 structured metadata로 둔다. 요청마다 값이 달라지는 필드를 label로 만들면 Loki label 수가 과하게 늘어난다.

```mermaid
flowchart LR
  spring["Spring Boot\nLogback JSON ConsoleAppender"]
  docker["Docker\njson-file log driver"]
  alloy["Alloy\nloki.source.docker\nstage.docker + stage.json"]
  loki["Loki\n:3100"]
  grafana["Grafana\nLogs UI"]

  spring -->|"stdout/stderr\nJSON log line"| docker
  alloy -->|"read/pull\n/var/run/docker.sock"| docker
  alloy -->|"push\n/loki/api/v1/push"| loki
  grafana -->|"query"| loki
```

로그와 trace는 전송 경로가 다르다.

- Trace: Spring OTel Java Agent -> Alloy OTLP receiver -> Tempo
- Log: Spring Logback JSON stdout -> Docker log -> Alloy Docker reader -> Loki

`OTEL_LOGS_EXPORTER`는 `none`으로 둔다. 로그를 OTel Java Agent가 직접 OTLP로 보내는 구조가 아니기 때문이다.

운영에서 확인할 때는 다음 순서로 본다.

```bash
docker logs --tail 20 realillust-api-server
docker logs --tail 50 realillust-alloy
docker compose --env-file .env.prod -f deploy/app/compose.yml ps
```

Grafana Loki에서는 `{service_name="realillust-server"}` 또는 `{service_name="realillust-server", level="WARN"}`처럼 조회한다.

## 변경 검토 요청

다른 모델이나 사람에게 다시 검토를 맡길 때는 아래 파일을 함께 보여준다.

- `deploy/app/compose.yml`
- `deploy/app/alloy/config.alloy`
- `deploy/monitoring/compose.yml`
- `deploy/monitoring/loki/loki.yml`
- `src/main/resources/logback/logback-prod.xml`
- `src/main/resources/application-prod.yml`
- `deploy/README.md`

검토 요청 예시:

```text
Spring Boot + Docker Compose + Grafana Alloy/Loki/Tempo/Prometheus 운영 설정을 검토해줘.

현재 의도:
- Trace는 OTel Java Agent가 Alloy OTLP receiver로 push하고, Alloy가 Tempo로 전달한다.
- Metrics는 Prometheus가 Spring actuator와 postgres-exporter를 pull한다.
- Logs는 OTel Logs가 아니라 Spring Logback JSON stdout -> Docker json-file -> Alloy loki.source.docker -> Loki 방식이다.
- trace_id, span_id, requestId는 Loki label이 아니라 structured metadata로 처리한다.
- 단일 EC2에서 시작하지만 나중에 EC2를 분리할 수 있어야 한다.

중점 검토:
- 로그 수집 경로가 실무적으로 적절한지
- Loki label cardinality 문제가 없는지
- Alloy 설정 문법과 파이프라인이 맞는지
- Spring JSON 로그와 Docker log driver 조합이 적절한지
- 단일 EC2 운영에서 보안/포트 노출/리소스 제한 문제가 없는지
- 나중에 EC2 분리 시 바꿔야 할 지점이 명확한지

바로 수정안을 적용하지 말고, 심각도별 문제점과 근거, 권장 수정안을 분리해서 알려줘.
```
