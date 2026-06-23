# Logback Profile Configuration Design

## Context

The server is a Spring Boot/Kotlin application with `local` and `prod` Spring profiles already split through `application-local.yml` and `application-prod.yml`. There is currently no custom `logback-spring.xml` and no explicit `logging.*` level configuration in the resource files.

The current JPA settings use `spring.jpa.show-sql: true` plus Hibernate SQL formatting and highlighting in `application.yml`. That prints SQL outside the normal Logback logger flow and is a poor fit for production log routing, file appenders, MDC fields, and future log collection.

The deployment path is:

- Now: run the jar directly on EC2.
- Later: move to Docker or AWS Fargate.
- Future observability target: Loki, Grafana, Alloy, Tempo, and Prometheus.

## Goals

- Add a profile-aware Logback design that works for direct EC2 jar execution now.
- Keep the design easy to migrate to container stdout logging later.
- Avoid noisy production logs and avoid exposing SQL bind values in production by default.
- Prepare log lines for future request, trace, and span correlation.
- Keep local development logs readable and useful without making them permanently verbose.

## Non-Goals

- Do not add Loki, Grafana, Alloy, Tempo, Prometheus, Actuator, or Micrometer Tracing in this change.
- Do not introduce JSON logging yet.
- Do not split every log level into separate production files.
- Do not enable production SQL bind parameter logging by default.

## Recommended Approach

Create one `logback-spring.xml` and use Spring profiles inside it:

- `local`: console-only, colored, human-readable logs.
- `prod`: console plus rolling files for EC2 jar execution.

Keep logger levels in `application-*.yml` where possible, especially SQL logger levels. Logback should primarily own appenders, patterns, MDC fields, filters, and rolling policies. YAML profile files should own environment-specific verbosity because those values are easier to override at runtime.

## Local Logging

Local logging should stay console-only. It should use Spring Boot color conversion and a readable pattern.

The application package should default to `DEBUG` locally:

```yaml
logging:
  level:
    com.realillust: DEBUG
```

Hibernate SQL logging should be controlled through logger levels instead of `spring.jpa.show-sql`. Local can enable SQL when useful:

```yaml
logging:
  level:
    org.hibernate.SQL: DEBUG
    org.hibernate.orm.jdbc.bind: TRACE
```

`org.hibernate.orm.jdbc.bind: TRACE` should be treated as a local-only debugging setting because it can expose sensitive values and creates high log volume.

Local can keep Hibernate formatting and highlighting:

```yaml
spring:
  jpa:
    show-sql: false
    properties:
      hibernate:
        format_sql: true
        highlight_sql: true
```

Avoid permanently enabling broad framework debug logs such as all of `org.springframework`, transaction interceptors, HikariCP, and JDBC internals. Those should be enabled temporarily through runtime overrides when diagnosing a specific problem.

## Production Logging

Production should support direct EC2 jar execution now while preserving a future path to container stdout collection.

Production appenders:

- `CONSOLE`: always enabled.
- `APPLICATION_FILE`: rolling file that includes `INFO` and above.
- `ERROR_FILE`: rolling file that includes only `ERROR`.

Production file paths:

- Current logs: `./logs/current`
- Archived logs: `./logs/archive`
- Main log: `./logs/current/application.log`
- Error log: `./logs/current/error.log`

Production should not create separate `info.log`, `warn.log`, and `error.log` files. A single application log keeps request flow in one place. A separate error log is useful for quick incident inspection on EC2. Warning-only views can be handled later through Loki/Grafana queries.

Rolling policy defaults:

- Max file size: `100MB`
- Max history: `30`
- Total size cap: `2GB`
- Archive pattern: date plus index with gzip compression

These values should be expressed as Logback properties with environment-variable defaults so they can be tuned without changing the artifact.

Production log level defaults:

```yaml
logging:
  level:
    root: INFO
    com.realillust: INFO
    org.hibernate.SQL: INFO
    org.hibernate.orm.jdbc.bind: INFO
```

Production Hibernate settings:

```yaml
spring:
  jpa:
    show-sql: false
    properties:
      hibernate:
        format_sql: false
        highlight_sql: false
```

## Log Pattern

Use a text pattern for now, not JSON. Include future correlation fields even before tracing is added.

Required fields:

- Timestamp
- Thread
- Level
- Logger name
- Message
- Exception stack trace
- `traceId` from MDC if present
- `spanId` from MDC if present
- `requestId` from MDC if present

When MDC values are absent, the fields can render as empty placeholders. This keeps the pattern stable now and makes later Tempo integration less disruptive.

## Future Observability Path

When the application moves to Docker or Fargate, the production posture should shift toward stdout-first logging:

- Keep `CONSOLE` as the main appender.
- Disable or remove file appenders for container deployments.
- Let Alloy collect stdout logs and ship them to Loki.
- Add Micrometer Tracing or an equivalent tracing bridge later so `traceId` and `spanId` are populated in MDC.
- Use Tempo for trace storage and Grafana for log-trace correlation.
- Use Prometheus for metrics through a separate Actuator/Micrometer configuration, not through Logback.

JSON logging may become worthwhile when the collection pipeline is in place. It is intentionally deferred because the current EC2 jar phase benefits from simpler text logs and fewer dependencies.

## Testing and Verification

Configuration verification should cover:

- The application starts with the `local` profile.
- The application starts with the `prod` profile.
- `spring.jpa.show-sql` is disabled in common/prod configuration.
- Local SQL output is controlled through logger levels.
- Production creates `application.log` and `error.log` when run as a jar or through the boot task with the prod profile.
- ERROR logs are written to both `application.log` and `error.log`.
- Non-error logs are not written to `error.log`.

## Open Decisions

None. The design intentionally starts with text logs, EC2-compatible rolling files, and a low-friction migration path to Loki/Alloy stdout collection.
