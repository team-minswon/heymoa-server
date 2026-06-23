# Docker Observability Deployment Design

## Context

Realillust server is an early-stage Spring Boot service. Deployment will start with a simple Ubuntu server workflow: clone or pull the repository, build the Spring application, build Docker images, and run Docker Compose.

The deployment is intentionally split into three Compose domains so each domain can move to a separate EC2 instance later:

- `docker/app`: Spring application and local Alloy collector.
- `docker/db/postgres`: PostgreSQL and PostgreSQL exporter.
- `docker/monitoring`: Prometheus, Loki, Tempo, and Grafana.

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
  subgraph AppEC2["App EC2 / docker/app/compose.yml"]
    Spring["spring container<br/>app.jar + otel javaagent"]
    Alloy["alloy container<br/>local collector"]
    DockerLogs["Docker stdout/stderr logs"]

    Spring -->|"console log"| DockerLogs
    DockerLogs -->|"read local docker logs"| Alloy
    Spring -->|"OTLP traces"| Alloy
  end

  subgraph DbEC2["DB EC2 / docker/db/postgres/compose.yml"]
    Postgres["postgres"]
    PostgresExporter["postgres_exporter"]

    PostgresExporter -->|"SQL metrics queries"| Postgres
  end

  subgraph MonitoringEC2["Monitoring EC2 / docker/monitoring/compose.yml"]
    Prometheus["prometheus"]
    Loki["loki"]
    Tempo["tempo"]
    Grafana["grafana"]
  end

  Spring -->|"JDBC"| Postgres
  Prometheus -->|"pull metrics<br/>/actuator/prometheus"| Spring
  Prometheus -->|"pull metrics<br/>:9187/metrics"| PostgresExporter
  Alloy -->|"push logs"| Loki
  Alloy -->|"export traces"| Tempo
  Grafana --> Prometheus
  Grafana --> Loki
  Grafana --> Tempo
```

## Compose Boundaries

### App Compose

`docker/app/compose.yml` will contain:

- `spring`: the Spring Boot server image.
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

`docker/db/postgres/compose.yml` remains the database deployment unit. It will contain:

- `postgres`: the PostgreSQL database.
- `postgres_exporter`: a Prometheus exporter for PostgreSQL metrics.

The app connects through `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD`.

The exporter connects to PostgreSQL with a read-only monitoring connection string and exposes metrics on port `9187`. Prometheus scrapes the exporter instead of querying PostgreSQL directly.

When PostgreSQL moves to a separate EC2, update the application database environment values and the Prometheus scrape target for `postgres_exporter`.

### Monitoring Compose

`docker/monitoring/compose.yml` will contain:

- `prometheus`
- `loki`
- `tempo`
- `grafana`

Alloy is intentionally not placed in the monitoring compose for the primary design. Alloy belongs beside the workloads it observes because Docker logs are local to the host.

### Network Model

Because app, database, and monitoring are separate compose projects, services must not assume that Docker service names from another compose file are automatically resolvable.

Initial single-host deployment should use one of these explicit connection models:

- Publish the required ports on `127.0.0.1` or the host private interface and configure cross-compose endpoints through environment variables.
- Or attach compose projects to a shared external Docker network when container-name DNS between projects is desired.

The preferred early-stage implementation is host/private-interface endpoints through environment variables. This keeps the same configuration shape when app, database, and monitoring move to separate EC2 instances.

Required cross-domain endpoints:

- Spring to PostgreSQL: `DB_URL`.
- Spring to Alloy: local app compose service name, because Spring and Alloy are in the same compose project.
- Alloy to Loki and Tempo: `LOKI_URL` and `TEMPO_OTLP_ENDPOINT`.
- Prometheus to Spring and PostgreSQL exporter: static scrape targets configured through Prometheus configuration or templated environment values.

## Metrics Design

Prometheus will use pull-based scraping.

Spring will expose metrics through:

- `spring-boot-starter-actuator`
- `micrometer-registry-prometheus`
- `/actuator/prometheus`

Prometheus will scrape Spring through a static target. In a single-host deployment the target can point at the app container or host address. After EC2 separation, the target should point at the Spring EC2 private DNS name or private IP.

Prometheus will also scrape PostgreSQL metrics through `postgres_exporter`. The exporter belongs in the DB compose because it observes the local PostgreSQL service and should move with the DB EC2 later.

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

Grafana will provision datasources from `docker/monitoring/grafana/provisioning/datasources/datasources.yml`:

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
| `spring` | 2 GB | 1.00 | Configure JVM max heap below the container limit, initially `-Xmx1536m`. |
| `alloy` | 512 MB | 0.25 | Local log and trace collection only. |
| `postgres` | 3 GB | 1.00 | Leave room for OS page cache; tune PostgreSQL memory separately. |
| `postgres_exporter` | 128 MB | 0.10 | Lightweight scrape endpoint. |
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
git pull
./gradlew bootJar
docker compose -f docker/app/compose.yml build
docker compose -f docker/app/compose.yml up -d
```

Database and monitoring are controlled separately:

```text
docker compose -f docker/db/postgres/compose.yml up -d
docker compose -f docker/monitoring/compose.yml up -d
```

The current `deploy.sh` should be replaced or adapted to run the app compose workflow instead of jar/nohup.

## Configuration

The `.env.example` file should be expanded with deployment variables for:

- Spring profile and server port.
- Database connection.
- OAuth and token secrets.
- OTel service name and exporter endpoint.
- Loki endpoint used by Alloy.
- Tempo endpoint used by Alloy.
- Prometheus scrape target if needed.
- PostgreSQL exporter `DATA_SOURCE_NAME` connection string.
- Grafana admin credentials for local early-stage use.
- JVM memory options such as `JAVA_OPTS=-Xms512m -Xmx1536m`.

Production secrets should live in uncommitted env files or host-level secret management and must not be committed.

Recommended env file layout:

- `.env.example`: committed sample with all supported keys and empty or safe placeholder values.
- `.env.prod`: uncommitted Spring application environment values.
- `.env.db`: uncommitted PostgreSQL and PostgreSQL exporter values.
- `.env.monitoring`: uncommitted Grafana, Loki, Tempo, Prometheus, and Alloy endpoint values.

Spring should receive app environment variables through `env_file` so adding a new Spring property usually requires only `application-*.yml` and the server env file to change, not `docker/app/compose.yml`.

```yaml
services:
  spring:
    env_file:
      - ../../.env.prod
    environment:
      SPRING_PROFILES_ACTIVE: prod
      JAVA_OPTS: ${JAVA_OPTS:-"-Xms512m -Xmx1536m"}
```

Use `environment` in compose only for values that are fixed by the compose service, need a compose-level default, or must be interpolated into compose fields. Do not list every Spring application property in `environment`.

Do not pass the full Spring `.env.prod` file to infrastructure services. PostgreSQL, PostgreSQL exporter, Alloy, Prometheus, Loki, Tempo, and Grafana should receive only the values they need through their own `env_file` or explicit `environment` entries.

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
- `docker compose -f docker/monitoring/compose.yml config`
- `docker compose -f docker/db/postgres/compose.yml config`
- `docker compose -f docker/app/compose.yml config`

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

- The exact public/private hostnames for Spring, PostgreSQL, Loki, and Tempo are environment-specific and will be configured through environment variables.
- The OTel Java Agent version will be pinned through a Docker build argument named `OTEL_JAVA_AGENT_VERSION`, with `2.18.1` as the initial default because it matches the previous known Dockerfile.
- The Java runtime image must match the repository's Java toolchain. The project currently uses Java 25, so the Docker image must use a Java 25 compatible runtime.
