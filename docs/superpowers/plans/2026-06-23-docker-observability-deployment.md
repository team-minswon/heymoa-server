# Docker Observability Deployment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> Current implementation note: this original implementation plan has been superseded for cross-compose networking and deployment layout. The live deployment files now live under `deploy/`, use the external Docker network `realillust`, service-name endpoints such as `postgres:5432`, `loki:3100`, `tempo:4317`, `api-server:8080`, and `postgres-exporter:9187`, and only publish nginx-facing host ports for the API server (`127.0.0.1:8080`) and Grafana (`127.0.0.1:3000`). `deploy.sh` has been removed; use `deploy/README.md` and explicit `docker compose` commands as the source of truth.

**Goal:** Build a Docker Compose based deployment with Spring + local Alloy, PostgreSQL + postgres_exporter, and a Grafana observability stack.

**Architecture:** The app compose runs the Spring container beside a local Alloy collector. Prometheus pulls metrics from Spring Actuator and postgres_exporter, while Alloy pushes Spring Docker logs to Loki and forwards OTLP traces to Tempo. Database and monitoring remain separate compose projects so they can move to separate EC2 instances later.

**Tech Stack:** Kotlin, Spring Boot 4.1.0, Gradle, Docker Compose, OpenTelemetry Java Agent, Grafana Alloy, Prometheus, Loki, Tempo, Grafana, PostgreSQL, postgres_exporter.

---

## File Structure

- Modify `build.gradle.kts`: add Spring Actuator and Micrometer Prometheus registry.
- Modify `src/main/resources/application-prod.yml`: expose prod Actuator health and Prometheus endpoints.
- Modify `src/main/resources/logback/logback-prod.xml`: keep console logging and remove file appenders.
- Modify `.env.example`: document app, DB, monitoring, OTel, and resource environment variables.
- Create `deploy/app/Dockerfile`: package the built Spring jar with the OpenTelemetry Java Agent.
- Replace `deploy/app/compose.yml`: define `api-server` and `alloy` services with resource limits and log rotation.
- Create `deploy/app/alloy/config.alloy`: collect Spring Docker logs and receive OTLP traces.
- Modify `deploy/db/postgres/compose.yml`: add resource limits and `postgres_exporter`.
- Replace `deploy/monitoring/prometheus/prometheus.yml`: scrape Spring and postgres_exporter.
- Replace `deploy/monitoring/loki/loki.yml`: configure single-node filesystem Loki with retention.
- Replace `deploy/monitoring/tempo/tempo.yml`: configure single-node Tempo with OTLP receivers.
- Replace `deploy/monitoring/grafana/provisioning/datasources/datasources.yml`: provision Prometheus, Loki, and Tempo.
- Modify `deploy/monitoring/compose.yml`: add resource limits, retention flags, env handling, and health-oriented startup.
- Create `deploy/README.md`: document network creation and explicit DB, monitoring, and API server operations.

---

### Task 1: Add Spring Metrics Dependencies And Prod Actuator Exposure

**Files:**
- Modify: `build.gradle.kts`
- Modify: `src/main/resources/application-prod.yml`

- [ ] **Step 1: Add actuator and Prometheus registry dependencies**

In `build.gradle.kts`, add the Actuator dependency beside the existing Spring starters and add the Prometheus registry near runtime dependencies:

```kotlin
dependencies {
    // spring
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // db
    runtimeOnly("com.h2database:h2")
    implementation("org.springframework.boot:spring-boot-h2console")
    runtimeOnly("org.postgresql:postgresql")

    // metrics
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
```

- [ ] **Step 2: Expose only health and Prometheus in prod**

Append this block to `src/main/resources/application-prod.yml`:

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,prometheus
  endpoint:
    health:
      probes:
        enabled: true
      show-details: never
```

- [ ] **Step 3: Verify Gradle dependency resolution**

Run:

```bash
rtk ./gradlew dependencies --configuration runtimeClasspath
```

Expected: command exits 0 and output includes `spring-boot-starter-actuator` and `micrometer-registry-prometheus`.

- [ ] **Step 4: Commit**

```bash
rtk git add build.gradle.kts src/main/resources/application-prod.yml
rtk git commit -m "feat: expose spring prometheus metrics"
```

---

### Task 2: Switch Prod Logback To Console-Only Logging

**Files:**
- Modify: `src/main/resources/logback/logback-prod.xml`

- [ ] **Step 1: Replace prod Logback config**

Replace the full contents of `src/main/resources/logback/logback-prod.xml` with:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<included>
  <conversionRule conversionWord="wex" class="org.springframework.boot.logging.logback.WhitespaceThrowableProxyConverter"/>

  <property name="PROD_LOG_PATTERN"
            value="[%d{yyyy-MM-dd HH:mm:ss.SSS}] [%thread] %-5level %logger{36} [trace_id=%X{trace_id:-} span_id=%X{span_id:-} requestId=%X{requestId:-}] - %msg%n%wex"/>

  <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
    <encoder>
      <pattern>${PROD_LOG_PATTERN}</pattern>
    </encoder>
  </appender>

  <root level="INFO">
    <appender-ref ref="CONSOLE"/>
  </root>
</included>
```

- [ ] **Step 2: Verify file appenders were removed**

Run:

```bash
rtk rg -n "APPLICATION_FILE|ERROR_FILE|RollingFileAppender|LOG_PATH|LOG_ARCHIVE_PATH" src/main/resources/logback/logback-prod.xml
```

Expected: command exits 1 because no file appender configuration remains.

- [ ] **Step 3: Commit**

```bash
rtk git add src/main/resources/logback/logback-prod.xml
rtk git commit -m "chore: use console logging in prod"
```

---

### Task 3: Expand Environment Variable Documentation

**Files:**
- Modify: `.env.example`

- [ ] **Step 1: Replace `.env.example` with role-grouped keys**

Replace `.env.example` with:

```env
APP_WEB_BASE_URL=https://realillust.com
APP_API_BASE_URL=https://api.realillust.com

OAUTH2_GOOGLE_CLIENT_ID=
OAUTH2_GOOGLE_CLIENT_SECRET=

ACCESS_TOKEN_SECRET=
REFRESH_TOKEN_HASH_SECRET=

IMAGE_ANALYSIS_WORKER_BASE_URL=http://localhost:8000

# Database
TZ=Asia/Seoul
DB_HOST=postgres
DB_PORT=5432
DB_NAME=realillust
DB_USERNAME=realillust
DB_PASSWORD=realillust

# Alloy outbound endpoints from app EC2 to monitoring EC2
LOKI_URL=http://host.docker.internal:3100/loki/api/v1/push
TEMPO_OTLP_ENDPOINT=host.docker.internal:4317

# Prometheus scrape targets
SPRING_METRICS_TARGET=host.docker.internal:8080
POSTGRES_EXPORTER_TARGET=host.docker.internal:9187

# Grafana
GF_SECURITY_ADMIN_USER=admin
GF_SECURITY_ADMIN_PASSWORD=admin
```

- [ ] **Step 2: Verify secret files remain ignored**

Run:

```bash
rtk git check-ignore .env.prod
```

Expected: command exits 0 and prints `.env.prod`.

- [ ] **Step 3: Commit**

```bash
rtk git add .env.example
rtk git commit -m "docs: expand deployment env example"
```

---

### Task 4: Add Spring Docker Image With OpenTelemetry Java Agent

**Files:**
- Create: `deploy/app/Dockerfile`

- [ ] **Step 1: Create Dockerfile**

Create `deploy/app/Dockerfile`:

```dockerfile
FROM eclipse-temurin:25-jdk AS agent-stage

ARG OTEL_JAVA_AGENT_VERSION

WORKDIR /otelagent

ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_JAVA_AGENT_VERSION}/opentelemetry-javaagent.jar ./opentelemetry-javaagent.jar

FROM eclipse-temurin:25-jdk AS app-stage

WORKDIR /app

ARG JAR_FILE=build/libs/realillust-server-0.0.1-SNAPSHOT.jar

COPY ${JAR_FILE} app.jar
COPY --from=agent-stage /otelagent /otelagent

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -javaagent:/otelagent/opentelemetry-javaagent.jar -jar /app/app.jar"]
```

- [ ] **Step 2: Build the Spring jar**

Run:

```bash
rtk ./gradlew bootJar
```

Expected: command exits 0 and creates `build/libs/realillust-server-0.0.1-SNAPSHOT.jar`.

- [ ] **Step 3: Build the Docker image**

Run:

```bash
rtk docker build -f deploy/app/Dockerfile -t realillust-server:local .
```

Expected: command exits 0 and creates local image `realillust-server:local`.

- [ ] **Step 4: Commit**

```bash
rtk git add deploy/app/Dockerfile
rtk git commit -m "feat: add spring docker image"
```

---

### Task 5: Create App Compose With Spring And Local Alloy

**Files:**
- Replace: `deploy/app/compose.yml`
- Create: `deploy/app/alloy/config.alloy`

- [ ] **Step 1: Create Alloy config directory**

Run:

```bash
mkdir -p deploy/app/alloy
```

Expected: directory exists.

- [ ] **Step 2: Create Alloy config**

Create `deploy/app/alloy/config.alloy`:

```alloy
discovery.docker "containers" {
  host = "unix:///var/run/docker.sock"
}

discovery.relabel "spring_logs" {
  targets = discovery.docker.containers.targets

  rule {
    source_labels = ["__meta_docker_container_name"]
    regex         = "/realillust-api-server"
    action        = "keep"
  }

  rule {
    source_labels = ["__meta_docker_container_name"]
    target_label  = "container"
  }

  rule {
    target_label = "service_name"
    replacement  = "realillust-server"
  }
}

loki.source.docker "spring" {
  host       = "unix:///var/run/docker.sock"
  targets    = discovery.relabel.spring_logs.output
  forward_to = [loki.process.spring.receiver]
}

loki.process "spring" {
  stage.docker {}

  forward_to = [loki.write.default.receiver]
}

loki.write "default" {
  endpoint {
    url = sys.env("LOKI_URL")
  }
}

otelcol.receiver.otlp "default" {
  grpc {
    endpoint = "0.0.0.0:4317"
  }

  http {
    endpoint = "0.0.0.0:4318"
  }

  output {
    traces = [otelcol.processor.batch.default.input]
  }
}

otelcol.processor.batch "default" {
  output {
    traces = [otelcol.exporter.otlp.tempo.input]
  }
}

otelcol.exporter.otlp "tempo" {
  client {
    endpoint = sys.env("TEMPO_OTLP_ENDPOINT")
    tls {
      insecure = true
    }
  }
}
```

- [ ] **Step 3: Replace app compose**

Replace `deploy/app/compose.yml` with:

```yaml
services:
  spring:
    container_name: realillust-api-server
    build:
      context: ../..
      dockerfile: deploy/app/Dockerfile
      args:
        OTEL_JAVA_AGENT_VERSION: 2.29.0
    image: realillust-server:local
    restart: unless-stopped
    environment:
      SPRING_PROFILES_ACTIVE: prod
      SERVER_PORT: 8080
      OTEL_SERVICE_NAME: realillust-server
      OTEL_EXPORTER_OTLP_ENDPOINT: http://alloy:4317
      OTEL_EXPORTER_OTLP_PROTOCOL: grpc
      OTEL_TRACES_EXPORTER: otlp
      OTEL_METRICS_EXPORTER: none
      OTEL_LOGS_EXPORTER: none
      JAVA_OPTS: -Xms512m -Xmx1536m
      DB_HOST: ${DB_HOST}
      DB_PORT: ${DB_PORT}
      DB_NAME: ${DB_NAME}
      DB_USERNAME: ${DB_USERNAME}
      DB_PASSWORD: ${DB_PASSWORD}
    ports:
      - "127.0.0.1:8080:8080"
    extra_hosts:
      - "host.docker.internal:host-gateway"
    depends_on:
      - alloy
    mem_limit: 2g
    cpus: 1.0
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

  alloy:
    container_name: realillust-alloy
    image: grafana/alloy:v1.11.0
    restart: unless-stopped
    command:
      - run
      - /etc/alloy/config.alloy
      - --server.http.listen-addr=0.0.0.0:12345
    ports:
      - "127.0.0.1:12345:12345"
      - "127.0.0.1:4317:4317"
      - "127.0.0.1:4318:4318"
    extra_hosts:
      - "host.docker.internal:host-gateway"
    volumes:
      - ./alloy/config.alloy:/etc/alloy/config.alloy:ro
      - /var/run/docker.sock:/var/run/docker.sock:ro
    mem_limit: 512m
    cpus: 0.25
    logging:
      driver: json-file
      options:
        max-size: "10m"
        max-file: "3"
```

- [ ] **Step 4: Validate app compose syntax**

Run:

```bash
rtk docker compose --env-file .env.example -f deploy/app/compose.yml config
```

Expected: command exits 0 and output contains services `api-server` and `alloy`.

- [ ] **Step 5: Commit**

```bash
rtk git add deploy/app/compose.yml deploy/app/alloy/config.alloy
rtk git commit -m "feat: add app compose with alloy"
```

---

### Task 6: Add PostgreSQL Exporter And DB Resource Limits

**Files:**
- Modify: `deploy/db/postgres/compose.yml`

- [ ] **Step 1: Replace DB compose**

Replace `deploy/db/postgres/compose.yml` with:

```yaml
services:
  postgres:
    container_name: realillust-postgres
    image: postgres:18.4
    restart: unless-stopped
    ports:
      - "127.0.0.1:5432:5432"
    volumes:
      - postgres_data:/var/lib/postgresql
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U \"$${POSTGRES_USER}\" -d \"$${POSTGRES_DB}\" -h localhost"]
      interval: 5s
      timeout: 5s
      retries: 10
    mem_limit: 3g
    cpus: 1.0
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

  postgres_exporter:
    container_name: realillust-postgres-exporter
    image: quay.io/prometheuscommunity/postgres-exporter:v0.17.1
    restart: unless-stopped
    environment:
      DATA_SOURCE_NAME: "postgresql://${DB_USERNAME}:${DB_PASSWORD}@${DB_HOST}:${DB_PORT}/${DB_NAME}?sslmode=disable"
    ports:
      - "127.0.0.1:9187:9187"
    depends_on:
      postgres:
        condition: service_healthy
    mem_limit: 128m
    cpus: 0.1
    logging:
      driver: json-file
      options:
        max-size: "10m"
        max-file: "3"

volumes:
  postgres_data:
```

- [ ] **Step 2: Validate DB compose syntax**

Run:

```bash
rtk docker compose --env-file .env.example -f deploy/db/postgres/compose.yml config
```

Expected: command exits 0 and output contains services `postgres` and `postgres_exporter`.

- [ ] **Step 3: Commit**

```bash
rtk git add deploy/db/postgres/compose.yml
rtk git commit -m "feat: add postgres exporter compose service"
```

---

### Task 7: Configure Monitoring Stack

**Files:**
- Modify: `deploy/monitoring/compose.yml`
- Replace: `deploy/monitoring/prometheus/prometheus.yml`
- Replace: `deploy/monitoring/loki/loki.yml`
- Replace: `deploy/monitoring/tempo/tempo.yml`
- Replace: `deploy/monitoring/grafana/provisioning/datasources/datasources.yml`

- [ ] **Step 1: Replace Prometheus config**

Replace `deploy/monitoring/prometheus/prometheus.yml` with:

```yaml
global:
  scrape_interval: 15s
  evaluation_interval: 15s

scrape_configs:
  - job_name: prometheus
    static_configs:
      - targets:
          - localhost:9090

  - job_name: realillust-api-server
    metrics_path: /actuator/prometheus
    static_configs:
      - targets:
          - host.docker.internal:8080

  - job_name: realillust-postgres
    static_configs:
      - targets:
          - host.docker.internal:9187
```

- [ ] **Step 2: Replace Loki config**

Replace `deploy/monitoring/loki/loki.yml` with:

```yaml
auth_enabled: false

server:
  http_listen_port: 3100
  grpc_listen_port: 9096

common:
  path_prefix: /loki
  replication_factor: 1
  ring:
    instance_addr: 127.0.0.1
    kvstore:
      store: inmemory

schema_config:
  configs:
    - from: 2024-01-01
      store: tsdb
      object_store: filesystem
      schema: v13
      index:
        prefix: index_
        period: 24h

storage_config:
  filesystem:
    directory: /loki/chunks

limits_config:
  retention_period: 168h
  allow_structured_metadata: true

compactor:
  working_directory: /loki/compactor
  retention_enabled: true
  delete_request_store: filesystem

ruler:
  storage:
    type: local
    local:
      directory: /loki/rules
```

- [ ] **Step 3: Replace Tempo config**

Replace `deploy/monitoring/tempo/tempo.yml` with:

```yaml
server:
  http_listen_port: 3200

distributor:
  receivers:
    otlp:
      protocols:
        grpc:
          endpoint: 0.0.0.0:4317
        http:
          endpoint: 0.0.0.0:4318

ingester:
  trace_idle_period: 10s
  max_block_duration: 5m

compactor:
  compaction:
    block_retention: 48h

storage:
  trace:
    backend: local
    local:
      path: /var/tempo/traces
    wal:
      path: /var/tempo/wal
```

- [ ] **Step 4: Replace Grafana datasource provisioning**

Replace `deploy/monitoring/grafana/provisioning/datasources/datasources.yml` with:

```yaml
apiVersion: 1

datasources:
  - name: Prometheus
    uid: prometheus
    type: prometheus
    access: proxy
    url: http://prometheus:9090
    isDefault: true
    editable: true

  - name: Loki
    uid: loki
    type: loki
    access: proxy
    url: http://loki:3100
    editable: true

  - name: Tempo
    uid: tempo
    type: tempo
    access: proxy
    url: http://tempo:3200
    editable: true
    jsonData:
      tracesToLogsV2:
        datasourceUid: loki
        spanStartTimeShift: "-5m"
        spanEndTimeShift: "5m"
        tags:
          - key: service_name
            value: service_name
      serviceMap:
        datasourceUid: prometheus
```

- [ ] **Step 5: Replace monitoring compose**

Replace `deploy/monitoring/compose.yml` with:

```yaml
services:
  prometheus:
    container_name: realillust-prometheus
    image: prom/prometheus:v3.12.0
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
    ports:
      - "127.0.0.1:9090:9090"
    volumes:
      - ./prometheus/prometheus.yml:/etc/prometheus/prometheus.yml:ro
      - prometheus-data:/prometheus
    command:
      - "--config.file=/etc/prometheus/prometheus.yml"
      - "--storage.tsdb.path=/prometheus"
      - "--storage.tsdb.retention.time=15d"
      - "--storage.tsdb.retention.size=10GB"
      - "--web.enable-lifecycle"
    networks:
      - observability
    mem_limit: 2g
    cpus: 0.5
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

  loki:
    container_name: realillust-loki
    image: grafana/loki:3.7
    restart: unless-stopped
    ports:
      - "127.0.0.1:3100:3100"
    volumes:
      - ./loki/loki.yml:/etc/loki/loki.yml:ro
      - loki-data:/loki
    command:
      - "-config.file=/etc/loki/loki.yml"
    networks:
      - observability
    mem_limit: 1536m
    cpus: 0.5
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

  tempo:
    container_name: realillust-tempo
    image: grafana/tempo:2.10.7
    restart: unless-stopped
    ports:
      - "127.0.0.1:3200:3200"
      - "127.0.0.1:4317:4317"
      - "127.0.0.1:4318:4318"
    volumes:
      - ./tempo/tempo.yml:/etc/tempo/tempo.yml:ro
      - tempo-data:/var/tempo
    command:
      - "-config.file=/etc/tempo/tempo.yml"
    networks:
      - observability
    mem_limit: 1g
    cpus: 0.35
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

  grafana:
    container_name: realillust-grafana
    image: grafana/grafana:13.0
    restart: unless-stopped
    depends_on:
      - prometheus
      - loki
      - tempo
    ports:
      - "127.0.0.1:3000:3000"
    volumes:
      - grafana-data:/var/lib/grafana
      - ./grafana/provisioning:/etc/grafana/provisioning:ro
    networks:
      - observability
    mem_limit: 512m
    cpus: 0.25
    logging:
      driver: json-file
      options:
        max-size: "20m"
        max-file: "5"

networks:
  observability:
    driver: bridge

volumes:
  prometheus-data:
  loki-data:
  tempo-data:
  grafana-data:
```

- [ ] **Step 6: Validate monitoring compose syntax**

Run:

```bash
rtk docker compose --env-file .env.example -f deploy/monitoring/compose.yml config
```

Expected: command exits 0 and output contains services `prometheus`, `loki`, `tempo`, and `grafana`.

- [ ] **Step 7: Commit**

```bash
rtk git add deploy/monitoring/compose.yml deploy/monitoring/prometheus/prometheus.yml deploy/monitoring/loki/loki.yml deploy/monitoring/tempo/tempo.yml deploy/monitoring/grafana/provisioning/datasources/datasources.yml
rtk git commit -m "feat: configure monitoring stack"
```

---

### Task 8: Document Explicit Docker Compose Operations

**Files:**
- Create: `deploy/README.md`

- [ ] **Step 1: Document deployment operations**

Create `deploy/README.md` with the production Docker deployment commands:

- Create `.env.prod` from `.env.example`.
- Create the shared external Docker network with `docker network create realillust`.
- Start DB and monitoring with their compose files.
- Deploy the API server explicitly with `git pull --ff-only`, `./gradlew bootJar`, `docker compose build api-server`, and `docker compose up -d api-server`.

- [ ] **Step 2: Commit**

```bash
rtk git add deploy/README.md
rtk git commit -m "docs: document docker deployment operations"
```

---

### Task 9: Full Verification Pass

**Files:**
- Read: all modified files from previous tasks.

- [ ] **Step 1: Run tests**

Run:

```bash
rtk ./gradlew test
```

Expected: command exits 0.

- [ ] **Step 2: Build jar**

Run:

```bash
rtk ./gradlew bootJar
```

Expected: command exits 0 and `build/libs/realillust-server-0.0.1-SNAPSHOT.jar` exists.

- [ ] **Step 3: Validate all compose files**

Run:

```bash
rtk docker compose --env-file .env.example -f deploy/db/postgres/compose.yml config
rtk docker compose --env-file .env.example -f deploy/monitoring/compose.yml config
rtk docker compose --env-file .env.example -f deploy/app/compose.yml config
```

Expected: all commands exit 0.

- [ ] **Step 4: Build app image**

Run:

```bash
rtk docker compose --env-file .env.example -f deploy/app/compose.yml build api-server
```

Expected: command exits 0.

- [ ] **Step 5: Check git status**

Run:

```bash
rtk git status --short
```

Expected: no uncommitted changes.

---

### Task 10: Optional Local Smoke Test

**Files:**
- Runtime only.

- [ ] **Step 1: Create the local env file from the sample**

Run:

```bash
cp .env.example .env.prod
```

Expected: `.env.prod` exists and remains ignored by git.

- [ ] **Step 2: Start DB and monitoring**

Run:

```bash
rtk docker compose --env-file .env.prod -f deploy/db/postgres/compose.yml up -d
rtk docker compose --env-file .env.prod -f deploy/monitoring/compose.yml up -d
```

Expected: database and monitoring containers are running.

- [ ] **Step 3: Start app**

Run:

```bash
rtk ./gradlew bootJar
rtk docker compose --env-file .env.prod -f deploy/app/compose.yml up -d --build
```

Expected: `realillust-api-server` and `realillust-alloy` are running.

- [ ] **Step 4: Verify Spring health and metrics**

Run:

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/actuator/prometheus | head
```

Expected: health endpoint returns JSON with status information; Prometheus endpoint returns text metrics.

- [ ] **Step 5: Verify Prometheus targets manually**

Open `http://127.0.0.1:9090/targets`.

Expected: `realillust-api-server` and `realillust-postgres` targets are up.

- [ ] **Step 6: Verify Grafana datasources manually**

Open `http://127.0.0.1:3000`, sign in with `admin` / `admin` from `.env.example`, and inspect datasources.

Expected: Prometheus, Loki, and Tempo datasources are present.

- [ ] **Step 7: Stop local smoke test containers**

Run:

```bash
rtk docker compose --env-file .env.prod -f deploy/app/compose.yml down
rtk docker compose --env-file .env.prod -f deploy/monitoring/compose.yml down
rtk docker compose --env-file .env.prod -f deploy/db/postgres/compose.yml down
```

Expected: containers stop; named volumes remain.
