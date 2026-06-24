# Docker Observability Deployment Design

## Context

Realillust server is an early-stage Spring Boot service. Deployment will start with a simple Ubuntu server workflow: clone or pull the repository, build the Spring application, build Docker images, and run Docker Compose.

The deployment is intentionally split into three Compose domains so each domain can move to a separate EC2 instance later:

- `deploy/app`: Spring application and local Alloy collector.
- `deploy/db/postgres`: PostgreSQL and PostgreSQL exporter.
- `deploy/monitoring`: Prometheus, Loki, Tempo, and Grafana.

The existing repository already has the compose directories and a skeleton monitoring stack. Several monitoring configuration files are empty and need concrete configuration.

## Goals

- Run Spring through Docker instead of the current jar/nohup deployment script.
- Keep app, database, and monitoring deployment units separated.
- Use OpenTelemetry Java Agent for automatic trace instrumentation.
- Use Prometheus pull-based metrics collection through Spring Actuator.
- Use Grafana Alloy as a local collector on the Spring EC2.
- Use PostgreSQL exporter so Prometheus can collect database metrics.
- Send logs to Loki through Alloy, not through a Logback Loki appender.
- Send traces to Tempo through Alloy.
- Provision Grafana datasources for Prometheus, Loki, and Tempo.
- Remove production file logging from Spring and use console logs as the source for Docker/Alloy/Loki.

## Non-Goals

- No Kubernetes setup.
- No CI/CD pipeline yet.
- No direct application dependency on OpenTelemetry SDK or OpenTelemetry Spring Boot starter for initial tracing.
- No direct Logback appender that pushes to Loki.
- No Pushgateway for the Spring API server.
- No multi-node service discovery beyond static targets and environment variables.

## Architecture

```mermaid
flowchart TB
  subgraph AppEC2["App EC2 / deploy/app/compose.yml"]
    ApiServer["api-server container<br/>app.jar + otel javaagent"]
    Alloy["alloy container<br/>local collector"]
    DockerLogs["Docker stdout/stderr logs"]

    ApiServer -->|"console log"| DockerLogs
    DockerLogs -->|"read local docker logs"| Alloy
    ApiServer -->|"OTLP traces"| Alloy
  end

  subgraph DbEC2["DB EC2 / deploy/db/postgres/compose.yml"]
    Postgres["postgres"]
    PostgresExporter["postgres-exporter"]

    PostgresExporter -->|"SQL metrics queries"| Postgres
  end

  subgraph MonitoringEC2["Monitoring EC2 / deploy/monitoring/compose.yml"]
    Prometheus["prometheus"]
    Loki["loki"]
    Tempo["tempo"]
    Grafana["grafana"]
  end

  ApiServer -->|"JDBC"| Postgres
  Prometheus -->|"pull metrics<br/>/actuator/prometheus"| ApiServer
  Prometheus -->|"pull metrics<br/>:9187/metrics"| PostgresExporter
  Alloy -->|"push logs"| Loki
  Alloy -->|"export traces"| Tempo
  Grafana --> Prometheus
  Grafana --> Loki
  Grafana --> Tempo
```

## Compose Boundaries

### App Compose

`deploy/app/compose.yml` will contain:

- `api-server`: the Spring Boot server image.
- `alloy`: a local Grafana Alloy collector.

The Spring container will:

- Run the built Spring Boot jar.
- Include `opentelemetry-javaagent.jar`.
- Enable the `prod` Spring profile.
- Export traces to Alloy over OTLP.
- Expose the application port and Actuator metrics endpoint.
- Write logs to stdout/stderr only.

The Alloy container will:

- Run on the same EC2 host as Spring.
- Receive OTLP traces from Spring.
- Read local Docker container logs for the Spring container.
- Push logs to Loki.
- Export traces to Tempo.

### Database Compose

`deploy/db/postgres/compose.yml` remains the database deployment unit. It will contain:

- `postgres`: the PostgreSQL database.
- `postgres-exporter`: a Prometheus exporter for PostgreSQL metrics.

Production database configuration uses one shared `DB_*` environment model. `application-prod.yml` explicitly declares the datasource with `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, and `DB_PASSWORD`. The PostgreSQL compose maps those same values to the official `POSTGRES_*` variables required by the image.

The exporter connects to PostgreSQL with a monitoring connection string and exposes metrics on port `9187` inside the shared Docker network. Prometheus scrapes the exporter instead of querying PostgreSQL directly.

When PostgreSQL moves to a separate EC2, update the application database endpoint and the Prometheus scrape target for `postgres-exporter`.

### Monitoring Compose

`deploy/monitoring/compose.yml` will contain:

- `prometheus`
- `loki`
- `tempo`
- `grafana`

Alloy is intentionally not placed in the monitoring compose for the primary design. Alloy belongs beside the workloads it observes because Docker logs are local to the host.

### Network Model

Because app, database, and monitoring are separate compose projects, services must not assume that Docker service names from another compose file are automatically resolvable unless the projects are attached to the same external Docker network.

Initial single-host deployment uses one external Docker network:

- Network name: `realillust`.
- Each compose file declares `realillust` as an external network.
- Create `realillust` with `docker network create realillust` before running compose files directly.
- Internal services communicate by Docker service name across compose projects.
- Only nginx-facing services publish host ports: the API server on `127.0.0.1:8080` and Grafana on `127.0.0.1:3000`.

This is the preferred early-stage implementation because it avoids publishing PostgreSQL, Prometheus, Loki, Tempo, Alloy, and PostgreSQL exporter ports on the host. When app, database, and monitoring move to separate EC2 instances, remove the shared Docker network and update the relevant endpoints to private DNS names or private IP addresses.

Required cross-domain endpoints:

- Spring to PostgreSQL: `jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}` with credentials from `DB_USERNAME` and `DB_PASSWORD`.
- Spring to Alloy: `http://alloy:4317`.
- Alloy to Loki and Tempo: `LOKI_URL=http://loki:3100/loki/api/v1/push` and `TEMPO_OTLP_ENDPOINT=tempo:4317`.
- Prometheus to Spring and PostgreSQL exporter: `SPRING_METRICS_TARGET=api-server:8080` and `POSTGRES_EXPORTER_TARGET=postgres-exporter:9187`.

## Metrics Design

Prometheus will use pull-based scraping.

Spring will expose metrics through:

- `spring-boot-starter-actuator`
- `micrometer-registry-prometheus`
- `/actuator/prometheus`

Prometheus will scrape Spring through a static target. In the initial single-host deployment the target points at `api-server:8080` on the shared Docker network. After EC2 separation, the target should point at the Spring EC2 private DNS name or private IP.

Prometheus will also scrape PostgreSQL metrics through `postgres-exporter`. The exporter belongs in the DB compose because it observes the local PostgreSQL service and should move with the DB EC2 later.

Pushgateway is not used for the Spring API server. Pushgateway is intended for short-lived jobs that may exit before Prometheus can scrape them. A long-running Spring API server is a natural Prometheus scrape target.

## Trace Design

Tracing will use OpenTelemetry Java Agent.

The Spring Docker image will include the agent jar and start the app with either:

```text
-javaagent:/otelagent/opentelemetry-javaagent.jar
```

or the equivalent `JAVA_TOOL_OPTIONS`.

Spring will export OTLP traces to the local Alloy container. Alloy will forward those traces to Tempo.

The initial design does not add OpenTelemetry SDK or OpenTelemetry Spring Boot starter dependencies to the application. The Java Agent provides automatic instrumentation for the initial scope. If manual spans are needed later, add OTel API/starter dependencies in a separate change.

## Log Design

Production logging will use console output as the source of truth.

Spring Logback prod configuration will:

- Keep the console appender.
- Keep the log pattern with OTel Java Agent MDC keys `trace_id` and `span_id`, plus `requestId`.
- Remove production file appenders for `application.log` and `error.log`.
- Avoid a Loki Logback appender.

Docker captures Spring stdout/stderr as container logs. Alloy reads those local container logs and pushes them to Loki.

This keeps the Spring app independent from Loki and avoids app-level coupling to the log storage backend.

## Grafana Design

Grafana will provision datasources from `deploy/monitoring/grafana/provisioning/datasources/datasources.yml`:

- Prometheus
- Loki
- Tempo

Tempo should be configured so Grafana can navigate from traces to related logs where labels and trace IDs permit it.

## Resource Budget

The initial deployment target is a single Ubuntu server with:

- 12 GB RAM
- 2 vCPU
- 100 GB volume

Compose files should define conservative resource limits so observability storage cannot starve the Spring application or PostgreSQL. These limits are initial guardrails and should be adjusted after observing real traffic.

Initial container resource targets:

| Service | Memory limit | CPU limit | Notes |
| --- | ---: | ---: | --- |
| `api-server` | 2 GB | 1.00 | Configure JVM max heap below the container limit, initially `-Xmx1536m`. |
| `alloy` | 512 MB | 0.25 | Local log and trace collection only. |
| `postgres` | 3 GB | 1.00 | Leave room for OS page cache; tune PostgreSQL memory separately. |
| `postgres-exporter` | 128 MB | 0.10 | Lightweight scrape endpoint. |
| `prometheus` | 2 GB | 0.50 | Keep retention bounded. |
| `loki` | 1.5 GB | 0.50 | Keep log retention and volume limits bounded. |
| `tempo` | 1 GB | 0.35 | Local block storage only for early-stage tracing. |
| `grafana` | 512 MB | 0.25 | UI and datasource querying. |

The total configured memory limit is intentionally below 12 GB so the host OS, Docker daemon, filesystem cache, and short-lived build processes have headroom. CPU limits can sum above 2 vCPU because they are throttling ceilings, but latency-sensitive services should stay conservative until real load is measured.

Implementation should use Docker Compose options that are enforced by local Docker Compose, such as `mem_limit` and `cpus`. Avoid relying only on Swarm-oriented `deploy.resources` unless local `docker compose config` and runtime inspection confirm the limits are applied.

Initial storage policy:

- Reserve most of the 100 GB volume for PostgreSQL and Docker image layers.
- Prometheus retention should start at `15d` and `10GB`.
- Loki retention should start at `7d` and use filesystem storage with compactor retention enabled.
- Tempo retention should start at `24h` to `72h`, depending on trace volume.
- Docker log files should use the `json-file` driver with `max-size` and `max-file` options for the Spring container so local logs cannot fill the disk before Alloy ships them.
- Production Spring file logs are disabled, so application log retention is controlled by Docker log rotation and Loki retention.

## Deployment Flow

The initial Ubuntu deployment flow is:

```text
docker network inspect realillust >/dev/null 2>&1 || docker network create realillust
git pull --ff-only
./gradlew bootJar
docker compose --env-file .env.prod -f deploy/app/compose.yml build api-server
docker compose --env-file .env.prod -f deploy/app/compose.yml up -d api-server
docker compose --env-file .env.prod -f deploy/app/compose.yml ps
```

Database and monitoring are controlled separately:

```text
docker compose --env-file .env.prod -f deploy/db/postgres/compose.yml up -d
docker compose --env-file .env.prod -f deploy/monitoring/compose.yml up -d
```



## Configuration

The `.env.example` file should be expanded with deployment variables for:

- Database connection.
- OAuth and token secrets.
- Loki endpoint used by Alloy.
- Tempo endpoint used by Alloy.
- Prometheus scrape target if needed.
- Grafana admin credentials for local early-stage use.

Production secrets should live in uncommitted env files or host-level secret management and must not be committed.

Recommended env file layout:

- `.env.example`: committed sample with all supported keys and empty or safe placeholder values.
- `.env.prod`: the single uncommitted production env file used by app, db, and monitoring compose files.

Compose files should be run with `--env-file .env.prod`. Services should receive only the variables they actually need through explicit `environment` entries, so infrastructure containers do not inherit unrelated Spring secrets.

Keep stable local deployment details directly in compose instead of `.env.prod`: loopback bind addresses, container ports, Spring profile, Spring server port, OTel exporter settings from Spring to local Alloy, JVM memory options, and the pinned OTel Java Agent version.

## Error Handling and Operations

- Spring container health should use Actuator health when possible.
- PostgreSQL already has a healthcheck and should keep it.
- PostgreSQL exporter should depend on PostgreSQL health and restart unless stopped.
- Monitoring containers should use persistent Docker volumes.
- Alloy should be restartable independently from Spring.
- Resource limits should be applied consistently in compose files for every long-running service.
- Docker log rotation should be configured for Spring and any noisy infrastructure containers.
- If Loki or Tempo is temporarily unavailable, Spring should continue serving traffic because it only talks to local Alloy.
- Prometheus scrape failures should be visible in Prometheus targets and Grafana.

## Testing and Verification

Implementation should be verified with:

- `./gradlew test`
- `./gradlew bootJar`
- `docker compose -f deploy/monitoring/compose.yml config`
- `docker compose -f deploy/db/postgres/compose.yml config`
- `docker compose -f deploy/app/compose.yml config`

If Docker is available locally, also verify:

- Monitoring stack starts.
- App stack starts.
- `/actuator/health` returns healthy.
- `/actuator/prometheus` returns Prometheus text format.
- Prometheus target for Spring is up.
- Prometheus target for PostgreSQL exporter is up.
- Grafana datasources are provisioned.
- A Spring request creates logs in Loki.
- A Spring request creates traces in Tempo.

## Implementation Decisions

- The monitoring endpoint hostnames that cross compose or future EC2 boundaries are environment-specific and remain in `.env.prod`.
- The OTel Java Agent version is pinned directly in `deploy/app/compose.yml`.
- The Java runtime image must match the repository's Java toolchain. The project currently uses Java 25, so the Docker image must use a Java 25 compatible runtime.
